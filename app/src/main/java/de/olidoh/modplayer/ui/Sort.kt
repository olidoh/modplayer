package de.olidoh.modplayer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import de.olidoh.modplayer.data.Track
import java.text.Collator
import java.util.Locale

/** Sortierungen für Titellisten. Der Wert wird in den Einstellungen gespeichert. */
enum class TrackSort(val label: String) {
    /** Bibliothek: Interpret/Album/Titelnummer; Playlist: Reihenfolge der Playlist */
    DEFAULT("Standard"),
    ADDED("Zuletzt hinzugefügt"),
    TITLE("Titel A–Z"),
    ARTIST("Interpret A–Z");

    companion object {
        fun of(v: Int) = entries.getOrElse(v) { DEFAULT }
    }
}

private val collator: Collator = Collator.getInstance(Locale.GERMAN).apply { strength = Collator.PRIMARY }

/**
 * Sortiert eine Titelliste.
 * [addedNewestFirst]: bei Playlists die Titel in der Reihenfolge, in der sie hinzugefügt wurden (neueste zuerst);
 * ohne Angabe gilt das Datum, an dem die Datei auf OneDrive angelegt wurde.
 */
fun List<Track>.sortTracks(sort: TrackSort, addedNewestFirst: (() -> List<Track>)? = null): List<Track> = when (sort) {
    TrackSort.DEFAULT -> this
    TrackSort.ADDED -> addedNewestFirst?.invoke() ?: sortedByDescending { it.addedAt }
    TrackSort.TITLE -> sortedWith(compareBy<Track, String>(collator) { it.title })
    TrackSort.ARTIST -> sortedWith(compareBy<Track, String>(collator) { it.artist }.thenBy(collator) { it.title })
}

/** Knopf in der Titelleiste mit einem Menü zur Auswahl der Sortierung. */
@Composable
fun SortButton(current: TrackSort, defaultLabel: String, onSelect: (TrackSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sortieren") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            TrackSort.entries.forEach { s ->
                DropdownMenuItem(
                    text = { Text(if (s == TrackSort.DEFAULT) defaultLabel else s.label) },
                    leadingIcon = { if (s == current) Icon(Icons.Filled.Check, null) },
                    onClick = { open = false; onSelect(s) },
                )
            }
        }
    }
}
