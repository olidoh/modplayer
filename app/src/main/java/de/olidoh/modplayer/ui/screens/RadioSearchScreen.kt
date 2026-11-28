@file:OptIn(ExperimentalMaterial3Api::class)

package de.olidoh.modplayer.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import de.olidoh.modplayer.container
import de.olidoh.modplayer.ui.*
import de.olidoh.modplayer.data.RadioStation
import de.olidoh.modplayer.radio.RadioBrowserStation
import kotlinx.coroutines.launch

@Composable
fun RadioSearchScreen(onBack: () -> Unit) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val saved by c.repo.stations.collectAsStateWithLifecycle(emptyList())
    val savedUrls = saved.map { it.streamUrl }.toSet()

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<RadioBrowserStation>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var custom by remember { mutableStateOf(false) }

    fun runSearch() {
        scope.launch {
            loading = true; error = null
            try { results = c.radio.search(query) } catch (e: Exception) { error = e.message ?: "Suche fehlgeschlagen" }
            loading = false
        }
    }
    LaunchedEffect(Unit) { runSearch() }

    Column(Modifier.fillMaxSize()) {
        ModTopBar(
            title = { Text("Sender hinzufügen") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
            actions = { TextButton(onClick = { custom = true }) { Text("Eigene URL") } },
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Sendername, z. B. WDR 2 oder 1LIVE") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { runSearch() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        if (query.isBlank() && !loading) {
            Text("Beliebte Sender in Deutschland", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(results, key = { it.stationuuid.ifBlank { it.streamUrl } }) { s ->
                val added = s.streamUrl in savedUrls
                ListItem(
                    modifier = Modifier.clickable {
                        // Antippen = kurz reinhören
                        c.player.playStation(RadioStation(id = -1, uuid = s.stationuuid, name = s.name, streamUrl = s.streamUrl, favicon = s.favicon))
                    },
                    leadingContent = {
                        Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Radio, null)
                            if (s.favicon.isNotBlank()) AsyncImage(s.favicon, null, Modifier.fillMaxSize())
                        }
                    },
                    headlineContent = { Text(s.name.trim(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Text(
                            listOf(s.country, s.tags.split(',').take(3).joinToString(", "), if (s.bitrate > 0) "${s.bitrate} kbit/s" else "")
                                .filter { it.isNotBlank() }.joinToString(" · "),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingContent = {
                        if (added) {
                            Icon(Icons.Filled.Check, "Hinzugefügt", tint = MaterialTheme.colorScheme.primary)
                        } else {
                            IconButton(onClick = { scope.launch { c.repo.addStation(s) } }) {
                                Icon(Icons.Filled.AddCircle, "Als Kachel hinzufügen")
                            }
                        }
                    },
                )
            }
        }
    }

    if (custom) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { custom = false },
            title = { Text("Eigenen Sender hinzufügen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(url, { url = it }, label = { Text("Stream-URL") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && url.startsWith("http"),
                    onClick = { scope.launch { c.repo.addCustomStation(name, url) }; custom = false },
                ) { Text("Hinzufügen") }
            },
            dismissButton = { TextButton(onClick = { custom = false }) { Text("Abbrechen") } },
        )
    }
}
