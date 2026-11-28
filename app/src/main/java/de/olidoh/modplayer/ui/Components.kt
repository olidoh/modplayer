@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package de.olidoh.modplayer.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import de.olidoh.modplayer.container
import de.olidoh.modplayer.data.AppDatabase
import de.olidoh.modplayer.data.PlaylistType
import de.olidoh.modplayer.data.Track
import de.olidoh.modplayer.onedrive.Cover
import de.olidoh.modplayer.playback.PlayerUiState
import kotlinx.coroutines.launch

/** Kleines Cover mit Symbol als Ersatz, solange (oder falls) kein Bild da ist. */
@Composable
fun CoverImage(
    itemId: String?,
    parentId: String?,
    modifier: Modifier = Modifier,
    fallback: ImageVector = Icons.Filled.MusicNote,
    corner: Int = 8,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(corner.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(fallback, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (itemId != null) {
            AsyncImage(
                model = Cover(itemId, parentId.orEmpty()),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Quadratische Kachel für Playlists und Radiosender. */
@Composable
fun Tile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    imageUrl: String? = null,
    active: Boolean = false,
    badge: ImageVector? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(color),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(56.dp))
            if (!imageUrl.isNullOrBlank()) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize(0.7f)
                        .clip(RoundedCornerShape(12.dp)),
                )
            }
            if (active) {
                Icon(
                    Icons.Filled.GraphicEq, contentDescription = "Läuft",
                    tint = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(22.dp),
                )
            }
            if (badge != null) {
                Icon(
                    badge, contentDescription = null, tint = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(20.dp),
                )
            }
        }
        Text(
            title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp, end = 4.dp),
        )
        Text(
            subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
fun AddTile(title: String, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(48.dp))
        }
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
    }
}

/** Eine Zeile für einen Titel mit Herz („Mag ich“) und Menü. */
@Composable
fun TrackRow(
    track: Track,
    liked: Boolean,
    playing: Boolean,
    onClick: () -> Unit,
    onToggleLike: () -> Unit,
    extraMenu: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    var addDialog by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { CoverImage(track.id, track.parentId, Modifier.size(48.dp)) },
        headlineContent = {
            Text(
                track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (playing) FontWeight.Bold else null,
                color = if (playing) MaterialTheme.colorScheme.primary else Color.Unspecified,
            )
        },
        supportingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.localPath != null) {
                    Icon(Icons.Filled.DownloadDone, contentDescription = "Offline", modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text("${track.artist} · ${track.album}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onToggleLike) {
                    Icon(
                        if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = if (liked) "Aus „Mag ich“ entfernen" else "Zu „Mag ich“ hinzufügen",
                        tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Mehr") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Zu Playlist hinzufügen") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                            onClick = { menu = false; addDialog = true },
                        )
                        extraMenu?.invoke(this) { menu = false }
                    }
                }
            }
        },
    )
    if (addDialog) PlaylistMembershipDialog(track.id, track.title, onDismiss = { addDialog = false })
}

@Composable
fun AddToPlaylistDialog(trackIds: List<String>, onDismiss: () -> Unit) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val playlists by c.repo.playlists.collectAsStateWithLifecycle(emptyList())
    var newName by remember { mutableStateOf<String?>(null) }

    if (newName != null) {
        NameDialog(
            title = "Neue Playlist",
            initial = "",
            onDismiss = { newName = null },
            onConfirm = { name ->
                scope.launch {
                    val id = c.repo.createPlaylist(name)
                    c.repo.addToPlaylist(id, trackIds)
                }
                newName = null
                onDismiss()
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Zu Playlist hinzufügen") },
        text = {
            LazyColumn {
                item {
                    ListItem(
                        modifier = Modifier.clickable { newName = "" },
                        leadingContent = { Icon(Icons.Filled.Add, null) },
                        headlineContent = { Text("Neue Playlist …") },
                    )
                }
                items(playlists.filter { it.playlist.type == PlaylistType.USER }, key = { it.playlist.id }) { p ->
                    ListItem(
                        modifier = Modifier.clickable {
                            scope.launch { c.repo.addToPlaylist(p.playlist.id, trackIds) }
                            onDismiss()
                        },
                        leadingContent = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) },
                        headlineContent = { Text(p.playlist.name) },
                        supportingContent = { Text("${p.trackCount} Titel") },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}

/** Zeigt alle Playlists mit Häkchen: Antippen fügt den Titel hinzu oder entfernt ihn wieder. */
@Composable
fun PlaylistMembershipDialog(trackId: String, title: String, onDismiss: () -> Unit) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val playlists by c.repo.playlists.collectAsStateWithLifecycle(emptyList())
    val member by remember(trackId) { c.repo.playlistIdsFor(trackId) }.collectAsStateWithLifecycle(emptySet())
    var newName by remember { mutableStateOf(false) }

    if (newName) {
        NameDialog("Neue Playlist", "", onDismiss = { newName = false }) { name ->
            scope.launch {
                val id = c.repo.createPlaylist(name)
                c.repo.addToPlaylist(id, listOf(trackId))
            }
            newName = false
        }
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Playlists", maxLines = 1) },
        text = {
            Column {
                Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                LazyColumn {
                    items(playlists.filter { !it.playlist.isTop }, key = { it.playlist.id }) { p ->
                        val inList = p.playlist.id in member
                        fun toggle() = scope.launch {
                            if (p.playlist.isLiked) c.repo.setLiked(trackId, !inList)
                            else if (inList) c.repo.removeFromPlaylist(p.playlist.id, trackId)
                            else c.repo.addToPlaylist(p.playlist.id, listOf(trackId))
                        }
                        ListItem(
                            modifier = Modifier.clickable { toggle() },
                            leadingContent = {
                                Icon(
                                    if (p.playlist.isLiked) Icons.Filled.Favorite else Icons.AutoMirrored.Filled.QueueMusic,
                                    null,
                                )
                            },
                            headlineContent = { Text(p.playlist.name) },
                            supportingContent = { Text(if (inList) "Enthalten, antippen zum Entfernen" else "${p.trackCount} Titel") },
                            trailingContent = { Checkbox(checked = inList, onCheckedChange = { toggle() }) },
                        )
                    }
                    item {
                        ListItem(
                            modifier = Modifier.clickable { newName = true },
                            leadingContent = { Icon(Icons.Filled.Add, null) },
                            headlineContent = { Text("Neue Playlist …") },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fertig") } },
    )
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Name") }) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onConfirm(text) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
fun MiniPlayer(state: PlayerUiState, onOpen: () -> Unit) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val liked by c.repo.likedIds.collectAsStateWithLifecycle(emptySet())
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.trackId != null) {
                CoverImage(state.trackId, state.parentId, Modifier.size(44.dp))
            } else {
                Icon(Icons.Filled.Radio, contentDescription = null, modifier = Modifier.size(32.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(state.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                Text(
                    state.error ?: state.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.trackId?.let { id ->
                val isLiked = id in liked
                IconButton(onClick = { scope.launch { c.repo.setLiked(id, !isLiked) } }) {
                    Icon(if (isLiked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, contentDescription = "Mag ich")
                }
            }
            IconButton(onClick = { c.player.playPause() }) {
                Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = "Wiedergabe")
            }
            if (!state.isRadio) {
                IconButton(onClick = { c.player.next() }, enabled = state.hasNext) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Weiter")
                }
            }
        }
    }
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

val LIKED_ID = AppDatabase.LIKED_ID
