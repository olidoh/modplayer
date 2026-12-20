@file:OptIn(ExperimentalMaterial3Api::class)

package de.olidoh.modplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import de.olidoh.modplayer.container
import de.olidoh.modplayer.data.NameCount
import de.olidoh.modplayer.data.Track
import de.olidoh.modplayer.ui.*
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(nav: NavController) {
    val c = LocalContext.current.container
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    val sortValue by c.settings.librarySort.collectAsStateWithLifecycle()
    val sort = TrackSort.of(sortValue)

    Column(Modifier.fillMaxSize()) {
        ModTopBar(
            title = { Text("Bibliothek") },
            actions = {
                if (tab == 0 || query.isNotBlank()) {
                    SortButton(sort, "Interpret und Album") { c.settings.setLibrarySort(it.ordinal) }
                }
                ManualButton()
            },
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Titel, Interpret oder Album suchen") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Leeren") }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 4.dp),
        )
        if (query.isNotBlank()) {
            val results by remember(query) { c.repo.search(query.trim()) }.collectAsStateWithLifecycle(emptyList())
            TrackList(remember(results, sort) { results.sortTracks(sort) })
            return@Column
        }
        TabRow(selectedTabIndex = tab) {
            listOf("Titel", "Interpreten", "Alben").forEachIndexed { i, label ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
            }
        }
        when (tab) {
            0 -> {
                val tracks by c.repo.tracks.collectAsStateWithLifecycle(emptyList())
                TrackList(remember(tracks, sort) { tracks.sortTracks(sort) }, showShuffle = true)
            }
            1 -> {
                val artists by c.repo.artists.collectAsStateWithLifecycle(emptyList())
                NameList(artists, Icons.Filled.Person, covers = false) { nav.navigate(Routes.tracks("artist", it)) }
            }
            else -> {
                val albums by c.repo.albums.collectAsStateWithLifecycle(emptyList())
                NameList(albums, Icons.Filled.Album, covers = true) { nav.navigate(Routes.tracks("album", it)) }
            }
        }
    }
}

@Composable
private fun NameList(
    entries: List<NameCount>,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    covers: Boolean,
    onClick: (String) -> Unit,
) {
    if (entries.isEmpty()) {
        EmptyHint("Noch keine Musik eingelesen. Wähle in den Einstellungen deinen OneDrive-Musikordner.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(entries, key = { it.name }) { e ->
            ListItem(
                modifier = Modifier.clickable { onClick(e.name) },
                leadingContent = {
                    if (covers) CoverImage(e.coverId, e.coverParent, Modifier.size(48.dp), fallback = icon)
                    else Icon(icon, null)
                },
                headlineContent = { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = { Text(listOfNotNull(e.sub, "${e.count} Titel").joinToString(" · ")) },
            )
        }
    }
}

/** Liste von Titeln; Tippen spielt ab dieser Stelle die ganze Liste. */
@Composable
fun TrackList(tracks: List<Track>, showShuffle: Boolean = false, header: (@Composable () -> Unit)? = null) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val liked by c.repo.likedIds.collectAsStateWithLifecycle(emptySet())
    val player by c.player.state.collectAsStateWithLifecycle()

    LazyColumn(Modifier.fillMaxSize()) {
        header?.let { h -> item { h() } }
        if (showShuffle && tracks.isNotEmpty()) {
            item {
                Row(
                    Modifier.padding(16.dp, 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(onClick = { c.player.playTracks(tracks) }) {
                        Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Alle abspielen")
                    }
                    ShuffleToggle(tracks)
                    // Hier nur „Titel wiederholen“ an/aus (ganze Liste wiederholen wird nicht gebraucht)
                    RepeatButton(player.repeatMode, allowAll = false) { c.player.toggleRepeatOne() }
                    Text("${tracks.size} Titel", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (tracks.isEmpty() && header == null) {
            item { EmptyHint("Keine Titel gefunden.") }
        }
        itemsIndexed(tracks, key = { _, t -> t.id }) { index, t ->
            TrackRow(
                track = t,
                liked = t.id in liked,
                playing = player.trackId == t.id,
                onClick = { c.player.playTracks(tracks, index) },
                onToggleLike = { scope.launch { c.repo.setLiked(t.id, t.id !in liked) } },
            )
        }
    }
}

@Composable
fun TracksScreen(kind: String, value: String, onBack: () -> Unit) {
    val c = LocalContext.current.container
    val flow = remember(kind, value) {
        when (kind) {
            "artist" -> c.repo.tracksByArtist(value)
            "all" -> c.repo.tracks
            else -> c.repo.tracksByAlbum(value)
        }
    }
    val tracks by flow.collectAsStateWithLifecycle(emptyList())
    val sortValue by c.settings.librarySort.collectAsStateWithLifecycle()
    val sort = TrackSort.of(sortValue)
    Column(Modifier.fillMaxSize()) {
        ModTopBar(
            title = { Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
            actions = { SortButton(sort, "Album und Titelnummer") { c.settings.setLibrarySort(it.ordinal) } },
        )
        TrackList(remember(tracks, sort) { tracks.sortTracks(sort) }, showShuffle = true)
    }
}

@Composable
fun EmptyHint(text: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Zufall als Umschalter: Läuft schon etwas, spielt der aktuelle Titel weiter und erst ab dem nächsten
 * geht es zufällig weiter. Noch einmal tippen: wieder der Reihe nach. Eingeschaltet ist der Knopf dunkelrot.
 * Läuft noch nichts, startet die Liste gleich zufällig.
 */
@Composable
fun ShuffleToggle(tracks: List<Track>, enabled: Boolean = true, source: Long = 0) {
    val c = LocalContext.current.container
    val player by c.player.state.collectAsStateWithLifecycle()
    // Zeigt immer die gemerkte Einstellung, auch wenn gerade nichts läuft
    val on = player.shuffle
    // Zufall aus und keine Musik (oder Radio): sofort ein zufälliges Lied dieser Liste starten, Zufall bleibt an.
    // Sonst nur umschalten; ein laufender Titel spielt weiter, danach geht es zufällig weiter.
    val onClick = {
        if (player.isRadio || (!player.isPlaying && !player.shuffle)) c.player.playTracks(tracks, shuffle = true, source = source)
        else c.player.toggleShuffle()
    }
    if (on) {
        Button(
            onClick = onClick,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = BrandRed, contentColor = androidx.compose.ui.graphics.Color.White),
        ) { Icon(Icons.Filled.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Zufall an") }
    } else {
        FilledTonalButton(onClick = onClick, enabled = enabled) {
            Icon(Icons.Filled.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Zufall")
        }
    }
}
