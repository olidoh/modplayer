@file:OptIn(ExperimentalMaterial3Api::class)

package de.olidoh.modplayer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.olidoh.modplayer.container
import de.olidoh.modplayer.data.AppDatabase
import de.olidoh.modplayer.data.Track
import de.olidoh.modplayer.ui.*
import kotlinx.coroutines.launch

@Composable
fun PlaylistScreen(id: Long, onBack: () -> Unit) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val info by remember(id) { c.repo.playlist(id) }.collectAsStateWithLifecycle(null)
    val rawTracks by remember(id) { c.repo.playlistTracks(id) }.collectAsStateWithLifecycle(emptyList())
    val sortValue by c.settings.playlistSort.collectAsStateWithLifecycle()
    val sort = if (id == AppDatabase.TOP_ID) TrackSort.DEFAULT else TrackSort.of(sortValue)
    val isLikedList = id == AppDatabase.LIKED_ID
    // „Mag ich“ speichert neue Titel oben, andere Playlists unten
    val tracks = remember(rawTracks, sort) {
        rawTracks.sortTracks(sort) { if (isLikedList) rawTracks else rawTracks.asReversed() }
    }
    val liked by c.repo.likedIds.collectAsStateWithLifecycle(emptySet())
    val player by c.player.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val playlist = info?.playlist
    val isLiked = id == AppDatabase.LIKED_ID
    val isTop = id == AppDatabase.TOP_ID

    /** Entfernt einen Titel sofort und bietet „Rückgängig“ an. */
    fun remove(track: Track) {
        scope.launch {
            val removed = c.repo.removeFromPlaylist(id, track.id)
            val result = snackbar.showSnackbar(
                message = if (isLiked) "„${track.title}“ aus „Mag ich“ entfernt" else "„${track.title}“ entfernt",
                actionLabel = "Rückgängig",
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed && removed != null) c.repo.restoreEntry(removed)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            ModTopBar(
                title = { Text(playlist?.name ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
                actions = {
                    if (!isTop) SortButton(sort, "Reihenfolge der Playlist") { c.settings.setPlaylistSort(it.ordinal) }
                    if (playlist != null && playlist.type == de.olidoh.modplayer.data.PlaylistType.USER) {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Mehr") }
                            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Umbenennen") }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                                    onClick = { menu = false; rename = true })
                                DropdownMenuItem(text = { Text("Playlist löschen") }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                    onClick = { menu = false; confirmDelete = true })
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { c.player.playTracks(tracks, source = id) }, enabled = tracks.isNotEmpty()) {
                            Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Abspielen")
                        }
                        ShuffleToggle(tracks, enabled = tracks.isNotEmpty(), source = id)
                        RepeatButton(player.repeatMode) { c.player.cycleRepeat() }
                    }
                    Spacer(Modifier.height(8.dp))
                    info?.let { i ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.DownloadForOffline, null)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Offline verfügbar")
                                Text(
                                    if (i.playlist.offline) "${i.downloadedCount} von ${i.trackCount} Titeln heruntergeladen"
                                    else "Titel auf dem Gerät speichern",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = i.playlist.offline,
                                onCheckedChange = { on -> scope.launch { c.repo.setOffline(id, on) } },
                            )
                        }
                        if (i.playlist.offline && i.trackCount > 0 && i.downloadedCount < i.trackCount) {
                            LinearProgressIndicator(
                                progress = { i.downloadedCount.toFloat() / i.trackCount },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            )
                        }
                    }
                    if (tracks.isNotEmpty()) {
                        Text(
                            if (isTop) "Automatisch: deine meistgehörten Titel der letzten 30 Tage"
                            else "Zum Entfernen nach links wischen" + if (isLiked) " oder das Herz antippen" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
            if (tracks.isEmpty()) {
                item {
                    EmptyHint(
                        if (isTop) "Hier erscheinen automatisch die Titel, die du in den letzten 30 Tagen am häufigsten gehört hast."
                        else if (isLiked) "Tippe bei einem Titel auf das Herz, dann landet er hier."
                        else "Noch leer. Füge Titel über das Menü ⋮ in der Bibliothek hinzu."
                    )
                }
            }
            itemsIndexed(tracks, key = { _, t -> t.id }) { index, t ->
                val dismiss = rememberSwipeToDismissBoxState(
                    confirmValueChange = { value ->
                        if (value == SwipeToDismissBoxValue.EndToStart) {
                            remove(t); true
                        } else false
                    }
                )
                SwipeToDismissBox(
                    state = dismiss,
                    enableDismissFromStartToEnd = false,
                    enableDismissFromEndToStart = !isTop,
                    backgroundContent = {
                        Box(
                            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 24.dp),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Icon(Icons.Filled.Delete, "Entfernen", tint = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    },
                ) {
                    Surface {
                        TrackRow(
                            track = t,
                            liked = t.id in liked,
                            playing = player.trackId == t.id,
                            onClick = { c.player.playTracks(tracks, index, source = id) },
                            onToggleLike = {
                                if (isLiked) remove(t)
                                else scope.launch { c.repo.setLiked(t.id, t.id !in liked) }
                            },
                            extraMenu = { close ->
                                if (!isTop) {
                                    DropdownMenuItem(
                                        text = { Text(if (isLiked) "Aus „Mag ich“ entfernen" else "Aus Playlist entfernen") },
                                        leadingIcon = { Icon(Icons.Filled.RemoveCircleOutline, null) },
                                        onClick = { close(); remove(t) },
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (rename && playlist != null) {
        NameDialog("Playlist umbenennen", playlist.name, onDismiss = { rename = false }) { name ->
            scope.launch { c.repo.renamePlaylist(id, name) }
            rename = false
        }
    }
    if (confirmDelete && playlist != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Playlist löschen?") },
            text = { Text("„${playlist.name}“ wird gelöscht. Die Musik auf OneDrive bleibt erhalten.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { c.repo.deletePlaylist(id) }
                    onBack()
                }) { Text("Löschen") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Abbrechen") } },
        )
    }
}

/** Wiederholen: 1× aktueller Titel, 2× ganze Liste, 3× aus. */
@Composable
fun RepeatButton(repeatMode: Int, allowAll: Boolean = true, onClick: () -> Unit) {
    // Ohne „alle wiederholen“ zählt dieser Zustand hier als aus
    val mode = if (!allowAll && repeatMode == androidx.media3.common.Player.REPEAT_MODE_ALL) androidx.media3.common.Player.REPEAT_MODE_OFF else repeatMode
    val (icon, label) = when (mode) {
        androidx.media3.common.Player.REPEAT_MODE_ONE -> Icons.Filled.RepeatOne to "Titel wiederholen"
        androidx.media3.common.Player.REPEAT_MODE_ALL -> Icons.Filled.Repeat to "Playlist wiederholen"
        else -> Icons.Filled.Repeat to "Wiederholen aus"
    }
    if (mode == androidx.media3.common.Player.REPEAT_MODE_OFF) {
        FilledTonalIconButton(onClick = onClick) { Icon(icon, label) }
    } else {
        FilledIconButton(onClick = onClick) { Icon(icon, label) }
    }
}
