package de.olidoh.modplayer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import coil.compose.AsyncImage
import de.olidoh.modplayer.container
import de.olidoh.modplayer.data.AppDatabase
import de.olidoh.modplayer.data.PlaylistType
import de.olidoh.modplayer.onedrive.Cover
import de.olidoh.modplayer.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PlayerScreen(onClose: () -> Unit) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val state by c.player.state.collectAsStateWithLifecycle()
    val liked by c.repo.likedIds.collectAsStateWithLifecycle(emptySet())
    val playlists by c.repo.playlists.collectAsStateWithLifecycle(emptyList())
    // Woher die Musik gerade kommt: Playlist-Name, Bibliothek oder Radio
    val sourceName = when {
        state.isRadio -> "Radio"
        state.sourceId == null -> null
        state.sourceId == 0L -> "Bibliothek"
        else -> playlists.firstOrNull { it.playlist.id == state.sourceId }?.playlist?.name
    }
    val header: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.KeyboardArrowDown, "Schließen") }
            if (sourceName != null) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (state.isRadio) "Läuft gerade" else "Läuft aus",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        sourceName, style = MaterialTheme.typography.titleSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                // Gleich breit wie der Schließen-Knopf, damit der Name mittig steht
                Spacer(Modifier.width(48.dp))
            }
        }
    }

    var position by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var playlistDialog by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            position = c.player.positionMs()
            delay(500)
        }
    }

    // Wischen: nach links = nächster Titel, nach rechts = vorheriger
    var dragX by remember { mutableFloatStateOf(0f) }
    val threshold = with(LocalDensity.current) { 90.dp.toPx() }

    val artwork: @Composable (Modifier) -> Unit = { modifier ->
        Box(
            modifier
                .graphicsLayer {
                    translationX = dragX * 0.6f
                    alpha = 1f - (kotlin.math.abs(dragX) / (threshold * 4)).coerceAtMost(0.5f)
                }
                .clip(RoundedCornerShape(24.dp))
                .background(tileColor(state.subtitle.ifBlank { state.title })),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (state.isRadio) Icons.Filled.Radio else Icons.Filled.MusicNote, null,
                tint = Color.White, modifier = Modifier.size(120.dp),
            )
            if (state.trackId != null) {
                AsyncImage(Cover(state.trackId!!, state.parentId.orEmpty()), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                state.artworkUri?.let {
                    AsyncImage(it, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(0.7f))
                }
            }
        }
    }

    val details: @Composable ColumnScope.() -> Unit = {
        Text(
            state.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Text(
            state.subtitle, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        state.error?.let {
            Text("Fehler: $it", color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.height(24.dp))

        if (state.isRadio) {
            AssistChip(onClick = {}, label = { Text(if (state.isBuffering) "Verbinde …" else "Live") },
                leadingIcon = { Icon(Icons.Filled.Sensors, null) })
        } else {
            val duration = state.durationMs.coerceAtLeast(1)
            Slider(
                value = dragging ?: (position.toFloat() / duration).coerceIn(0f, 1f),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { c.player.seekTo((it * duration).toLong()) }
                    dragging = null
                },
            )
            Row(Modifier.fillMaxWidth()) {
                Text(formatDuration(position), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.weight(1f))
                Text(formatDuration(state.durationMs), style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.isRadio) {
                // Zufall: eingeschaltet dunkelrot gefüllt, der aktuelle Titel läuft weiter
                if (state.shuffle) {
                    FilledIconButton(
                        onClick = { c.player.toggleShuffle() },
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = BrandRed, contentColor = androidx.compose.ui.graphics.Color.White),
                    ) { Icon(Icons.Filled.Shuffle, "Zufall an") }
                } else {
                    IconButton(onClick = { c.player.toggleShuffle() }) {
                        Icon(Icons.Filled.Shuffle, "Zufall aus", tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                    }
                }
                IconButton(onClick = { c.player.previous() }) { Icon(Icons.Filled.SkipPrevious, "Zurück", Modifier.size(36.dp)) }
            }
            FilledIconButton(onClick = { c.player.playPause() }, modifier = Modifier.size(72.dp)) {
                Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Wiedergabe", Modifier.size(40.dp))
            }
            if (!state.isRadio) {
                IconButton(onClick = { c.player.next() }, enabled = state.hasNext) {
                    Icon(Icons.Filled.SkipNext, "Weiter", Modifier.size(36.dp))
                }
                IconButton(onClick = { c.player.cycleRepeat() }) {
                    Icon(
                        if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, "Wiederholen",
                        tint = if (state.repeatMode != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                IconButton(onClick = { c.player.stop(); onClose() }) { Icon(Icons.Filled.Stop, "Stopp", Modifier.size(36.dp)) }
            }
        }
        Spacer(Modifier.height(8.dp))
        VolumeRow()
        Spacer(Modifier.height(8.dp))
        state.trackId?.let { id ->
            val isLiked = id in liked
            val inPlaylists by remember(id) { c.repo.playlistIdsFor(id) }.collectAsStateWithLifecycle(emptySet())
            val allPlaylists by c.repo.playlists.collectAsStateWithLifecycle(emptyList())
            // Automatische Listen („Mag ich“, „Mag ich Deluxe“) nicht als eigene Playlist mitzählen
            val inTop = AppDatabase.TOP_ID in inPlaylists
            val userNames = allPlaylists
                .filter { it.playlist.id in inPlaylists && it.playlist.type == PlaylistType.USER }
                .map { it.playlist.name }
            val userCount = userNames.size
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { scope.launch { c.repo.setLiked(id, !isLiked) } }) {
                    Icon(if (isLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (isLiked) "Mag ich ✓" else "Mag ich")
                }
                FilledTonalButton(onClick = { playlistDialog = true }) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (userCount > 0) "In $userCount Playlist" + (if (userCount > 1) "s" else "") else "Playlist")
                }
            }
            if (inTop || userNames.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                if (inTop) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Whatshot, null, tint = DeluxeOrange, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("In Mag ich Deluxe", style = MaterialTheme.typography.labelLarge, color = DeluxeOrange)
                    }
                }
                if (userNames.isNotEmpty()) {
                    Text(
                        (if (userCount == 1) "Playlist: " else "Playlists: ") + userNames.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (playlistDialog) PlaylistMembershipDialog(id, state.title, onDismiss = { playlistDialog = false })
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .pointerInput(state.isRadio) {
                if (state.isRadio) return@pointerInput
                detectHorizontalDragGestures(
                    onDragEnd = {
                        when {
                            dragX <= -threshold -> c.player.next()
                            dragX >= threshold -> c.player.previous()
                        }
                        dragX = 0f
                    },
                    onDragCancel = { dragX = 0f },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        dragX += amount
                    },
                )
            },
    ) {
        val w = maxWidth
        val h = maxHeight
        if (w > h) {
            // Querformat (Tablet, gedrehtes Handy): Cover links, Infos und Steuerung rechts
            Row(Modifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.fillMaxHeight().widthIn(max = w * 0.5f)) {
                    header(Modifier.fillMaxWidth())
                    Box(Modifier.weight(1f).padding(8.dp), contentAlignment = Alignment.Center) {
                        artwork(Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true))
                    }
                }
                Spacer(Modifier.width(24.dp))
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    details()
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                header(Modifier.fillMaxWidth())
                Spacer(Modifier.weight(0.5f))
                // Cover höchstens 45 % der Höhe, damit die Steuerung immer Platz hat
                artwork(Modifier.widthIn(max = h * 0.45f).fillMaxWidth(0.8f).aspectRatio(1f))
                Spacer(Modifier.height(32.dp))
                details()
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Farbe von „Mag ich Deluxe“ wie auf der Startseite */
private val DeluxeOrange = Color(0xFFC75B12)

/** Fein abgestufte App-Lautstärke, zusätzlich zur Lautstärke des Handys. */
@Composable
fun VolumeRow(modifier: Modifier = Modifier) {
    val c = LocalContext.current.container
    val saved by c.settings.volume.collectAsStateWithLifecycle()
    var value by remember(saved) { mutableFloatStateOf(saved.toFloat()) }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { value = (value - 5).coerceAtLeast(0f); c.player.setVolume(value.toInt()) }) {
            Icon(Icons.Filled.VolumeDown, "Leiser")
        }
        Slider(
            value = value,
            onValueChange = { value = it; c.player.setVolume(it.toInt()) },
            valueRange = 0f..100f,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { value = (value + 5).coerceAtMost(100f); c.player.setVolume(value.toInt()) }) {
            Icon(Icons.Filled.VolumeUp, "Lauter")
        }
        Text("${value.toInt()} %", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(44.dp))
    }
}
