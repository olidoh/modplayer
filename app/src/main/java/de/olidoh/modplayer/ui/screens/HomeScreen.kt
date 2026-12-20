@file:OptIn(ExperimentalMaterial3Api::class)

package de.olidoh.modplayer.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import de.olidoh.modplayer.container
import de.olidoh.modplayer.data.RadioStation
import de.olidoh.modplayer.ui.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(nav: NavController) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val playlists by c.repo.playlists.collectAsStateWithLifecycle(emptyList())
    val stations by c.repo.stations.collectAsStateWithLifecycle(emptyList())
    val signedIn by c.auth.signedIn.collectAsStateWithLifecycle()
    val folder by c.settings.folder.collectAsStateWithLifecycle()
    val player by c.player.state.collectAsStateWithLifecycle()
    val trackCount by c.repo.trackCount.collectAsStateWithLifecycle(0)

    var newPlaylist by remember { mutableStateOf(false) }
    var stationMenu by remember { mutableStateOf<RadioStation?>(null) }
    var renameStation by remember { mutableStateOf<RadioStation?>(null) }

    Column(Modifier.fillMaxSize()) {
    ModTopBar(title = { Text("modplayer") }, actions = { ManualButton() })
    LazyVerticalGrid(
        columns = GridCells.Adaptive(140.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (!signedIn || folder == null) {
            fullWidth {
                Card {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            if (!signedIn) "Noch nicht mit OneDrive verbunden" else "Noch kein Musikordner gewählt",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { nav.navigate(Routes.SETTINGS) }) { Text("Zu den Einstellungen") }
                    }
                }
            }
        }

        fullWidth { SectionTitle("Playlists") }
        items(playlists, key = { "p" + it.playlist.id }) { info ->
            val p = info.playlist
            val downloaded = p.offline && info.trackCount > 0 && info.downloadedCount == info.trackCount
            Tile(
                title = p.name,
                subtitle = (if (p.isTop) "Top ${info.trackCount} · 30 Tage" else "${info.trackCount} Titel") +
                    if (p.offline) " · offline ${info.downloadedCount}/${info.trackCount}" else "",
                icon = when {
                    p.isLiked -> Icons.Filled.Favorite
                    p.isTop -> Icons.Filled.Whatshot
                    else -> Icons.AutoMirrored.Filled.QueueMusic
                },
                color = when {
                    p.isLiked -> BrandRed
                    p.isTop -> Color(0xFFC75B12)
                    else -> tileColor(p.name)
                },
                badge = when {
                    downloaded -> Icons.Filled.DownloadDone
                    p.offline -> Icons.Filled.Download
                    else -> null
                },
                onClick = { nav.navigate(Routes.playlist(p.id)) },
                onLongClick = {
                    // Lang drücken spielt die Playlist direkt ab
                    scope.launch { c.player.playTracks(c.repo.playlistTracks(p.id).first(), source = p.id) }
                },
            )
        }
        item(key = "all-tracks") {
            Tile(
                title = "Ganze Bibliothek",
                subtitle = "$trackCount Titel",
                icon = Icons.Filled.LibraryMusic,
                color = MaterialTheme.colorScheme.secondary,
                // Öffnet die ganze Bibliothek als Titelliste, wie eine Playlist; lange drücken spielt gleich zufällig
                onClick = { nav.navigate(Routes.tracks("all", "Ganze Bibliothek")) },
                onLongClick = { scope.launch { c.player.playTracks(c.repo.tracks.first(), shuffle = true) } },
            )
        }
        item(key = "add-playlist") { AddTile("Neue Playlist") { newPlaylist = true } }

        fullWidth { SectionTitle("Radio") }
        items(stations, key = { "r" + it.id }) { s ->
            Box {
                Tile(
                    title = s.name,
                    subtitle = s.country.ifBlank { s.tags.substringBefore(',') }.ifBlank { "Internetradio" },
                    icon = Icons.Filled.Radio,
                    color = tileColor(s.name),
                    imageUrl = s.favicon,
                    active = player.stationId == s.id,
                    onClick = {
                        if (player.stationId == s.id) c.player.playPause() else c.player.playStation(s)
                    },
                    onLongClick = { stationMenu = s },
                )
                DropdownMenu(expanded = stationMenu?.id == s.id, onDismissRequest = { stationMenu = null }) {
                    DropdownMenuItem(text = { Text("Umbenennen") }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                        onClick = { renameStation = s; stationMenu = null })
                    DropdownMenuItem(text = { Text("Entfernen") }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                        onClick = {
                            if (player.stationId == s.id) c.player.stop()
                            scope.launch { c.repo.removeStation(s.id) }
                            stationMenu = null
                        })
                }
            }
        }
        item(key = "add-station") { AddTile("Sender hinzufügen") { nav.navigate(Routes.RADIO_SEARCH) } }
    }
    }

    if (newPlaylist) {
        NameDialog("Neue Playlist", "", onDismiss = { newPlaylist = false }) { name ->
            scope.launch { c.repo.createPlaylist(name) }
            newPlaylist = false
        }
    }
    renameStation?.let { s ->
        NameDialog("Sender umbenennen", s.name, onDismiss = { renameStation = null }) { name ->
            scope.launch { c.repo.renameStation(s.id, name) }
            renameStation = null
        }
    }
}

private fun LazyGridScope.fullWidth(content: @Composable () -> Unit) =
    item(span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
}
