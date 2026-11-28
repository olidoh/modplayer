@file:OptIn(ExperimentalMaterial3Api::class)

package de.olidoh.modplayer.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.olidoh.modplayer.container
import de.olidoh.modplayer.ui.*
import de.olidoh.modplayer.data.MusicFolder
import de.olidoh.modplayer.onedrive.DriveItem
import de.olidoh.modplayer.onedrive.GraphClient

/** Ordnerauswahl in OneDrive. Der Stammordner hat die ID null. */
@Composable
fun FolderPickerScreen(onDone: () -> Unit) {
    val c = LocalContext.current.container
    val stack = remember { mutableStateListOf<Pair<String?, String>>(null to "OneDrive") }
    val current = stack.last()
    var items by remember { mutableStateOf<List<DriveItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(current) {
        loading = true; error = null
        try {
            items = c.graph.children(current.first).sortedWith(compareBy({ it.folder == null }, { it.name.lowercase() }))
        } catch (e: Exception) {
            error = e.message; items = emptyList()
        }
        loading = false
    }

    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else onDone() }
    BackHandler { back() }

    Column(Modifier.fillMaxSize()) {
        ModTopBar(
            title = { Text(current.second, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
        )
        val audioCount = items.count { GraphClient.isAudio(it) }
        Button(
            onClick = {
                // „root“ ist bei Microsoft Graph ein gültiger Alias für den Stammordner.
                c.settings.setFolder(MusicFolder(current.first ?: "root", current.second))
                c.repo.startScan()
                onDone()
            },
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) { Text("Diesen Ordner verwenden" + if (audioCount > 0) " ($audioCount Titel direkt hier)" else "") }

        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }

        LazyColumn(Modifier.fillMaxSize()) {
            items(items.filter { it.folder != null }, key = { it.id }) { f ->
                ListItem(
                    modifier = Modifier.clickable { stack.add(f.id to f.name) },
                    leadingContent = { Icon(Icons.Filled.Folder, null) },
                    headlineContent = { Text(f.name) },
                    supportingContent = { Text("${f.folder?.childCount ?: 0} Elemente") },
                )
            }
        }
    }
}
