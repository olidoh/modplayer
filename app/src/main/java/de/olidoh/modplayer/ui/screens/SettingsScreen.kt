package de.olidoh.modplayer.ui.screens

import android.provider.OpenableColumns
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import de.olidoh.modplayer.data.M3u
import de.olidoh.modplayer.data.SyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import de.olidoh.modplayer.BuildConfig
import de.olidoh.modplayer.auth.AuthManager
import de.olidoh.modplayer.container
import de.olidoh.modplayer.data.ScanState
import de.olidoh.modplayer.ui.*

@Composable
fun SettingsScreen(nav: NavController, onSignIn: () -> Unit) {
    val ctx = LocalContext.current
    val c = ctx.container
    val signedIn by c.auth.signedIn.collectAsStateWithLifecycle()
    val clientId by c.settings.clientId.collectAsStateWithLifecycle()
    val folder by c.settings.folder.collectAsStateWithLifecycle()
    val wifiOnly by c.settings.wifiOnly.collectAsStateWithLifecycle()
    val scan by c.repo.scan.collectAsStateWithLifecycle()
    val trackCount by c.repo.trackCount.collectAsStateWithLifecycle(0)
    var clientIdInput by remember(clientId) { mutableStateOf(clientId) }
    val offlineSize = remember(scan, trackCount) { Formatter.formatShortFileSize(ctx, c.repo.offlineBytes()) }
    val syncEnabled by c.settings.syncEnabled.collectAsStateWithLifecycle()
    val syncState by c.sync.state.collectAsStateWithLifecycle()
    val themeMode by c.settings.themeMode.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var importMessage by remember { mutableStateOf<String?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            val lines = mutableListOf<String>()
            for (uri in uris) {
                try {
                    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Import"
                    val bytes = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
                    val r = c.repo.importM3u(name.substringBeforeLast('.'), M3u.decode(bytes))
                    lines += "„${r.name}“: ${r.matched} von ${r.total} Titeln gefunden" +
                        if (r.missing.isEmpty()) "" else "\nNicht gefunden:\n" + r.missing.joinToString("\n") { "• $it" }
                } catch (e: Exception) {
                    lines += "Fehler: ${e.message}"
                }
            }
            importMessage = lines.joinToString("\n")
            importing = false
        }
    }

    Column(Modifier.fillMaxSize()) {
    ModTopBar(title = { Text("Einstellungen") }, actions = { ManualButton() })
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {

        SettingsCard("OneDrive-Konto", Icons.Filled.Cloud) {
            if (!signedIn) {
                Text(
                    "Melde dich mit deinem Microsoft-Konto an und wähle danach deinen Musikordner.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (BuildConfig.MS_CLIENT_ID.isBlank()) {
                    OutlinedTextField(
                        value = clientIdInput,
                        onValueChange = { clientIdInput = it },
                        label = { Text("App-ID (Client-ID)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Weiterleitungs-URI für die Registrierung: ${AuthManager.REDIRECT_URI}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    enabled = clientIdInput.isNotBlank(),
                    onClick = {
                        c.settings.setClientId(clientIdInput)
                        onSignIn()
                    },
                ) { Text("Bei OneDrive anmelden") }
            } else {
                Text("Angemeldet", style = MaterialTheme.typography.bodyLarge)
                OutlinedButton(onClick = { c.auth.signOut() }) { Text("Abmelden") }
            }
        }

        SettingsCard("Musikordner", Icons.Filled.Folder) {
            Text(folder?.name ?: "Kein Ordner gewählt", style = MaterialTheme.typography.bodyLarge)
            Text("$trackCount Titel in der Bibliothek", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = signedIn, onClick = { nav.navigate(Routes.FOLDER) }) { Text("Ordner wählen") }
                OutlinedButton(
                    enabled = signedIn && folder != null && scan !is ScanState.Running && scan !is ScanState.ReadingTags,
                    onClick = { c.repo.startScan() },
                ) { Text("Neu einlesen") }
            }
            when (val s = scan) {
                is ScanState.Running -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Lese ein … ${s.tracks} Titel in ${s.folders} Ordnern", style = MaterialTheme.typography.bodySmall)
                }
                is ScanState.ReadingTags -> {
                    LinearProgressIndicator(
                        progress = { if (s.total == 0) 0f else s.done.toFloat() / s.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Lese Interpreten und Titel aus den Dateien … ${s.done} von ${s.total}", style = MaterialTheme.typography.bodySmall)
                }
                is ScanState.Done -> Text(
                    (listOf("Fertig: ${s.tracks} Titel gefunden") + s.imports).joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                )
                is ScanState.Waiting -> Text(s.message, style = MaterialTheme.typography.bodySmall)
                is ScanState.Failed -> Text("Fehler: ${s.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                ScanState.Idle -> {}
            }
        }

        SettingsCard("Playlists auf allen Geräten", Icons.Filled.Sync) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Playlists, „Mag ich“ und Sender über OneDrive abgleichen", Modifier.weight(1f))
                Switch(checked = syncEnabled, onCheckedChange = {
                    c.settings.setSyncEnabled(it)
                    if (it) c.sync.requestSync(0)
                })
            }
            when (val s = syncState) {
                SyncState.Running -> Text("Gleiche ab …", style = MaterialTheme.typography.bodySmall)
                is SyncState.Done -> Text(
                    "Zuletzt abgeglichen: " + DateFormat.getTimeFormat(ctx).format(Date(s.time)) + ", " +
                        DateFormat.getDateFormat(ctx).format(Date(s.time)),
                    style = MaterialTheme.typography.bodySmall,
                )
                is SyncState.Failed -> Text("Fehler: ${s.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                SyncState.NeedsLogin -> {
                    Text(
                        "Für den Abgleich braucht modplayer eine zusätzliche Berechtigung. Bitte einmal ab- und wieder anmelden.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = { c.auth.signOut(); onSignIn() }) { Text("Neu anmelden") }
                }
                SyncState.Idle -> {}
            }
            OutlinedButton(
                enabled = signedIn && syncEnabled && syncState != SyncState.Running,
                onClick = { scope.launch { c.sync.syncNow() } },
            ) { Text("Jetzt abgleichen") }
            Text(
                "Gespeichert in OneDrive unter Apps/modplayer.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SettingsCard("Playlists importieren", Icons.Filled.FileOpen) {
            Text(
                "M3U-Dateien (z. B. aus CloudPlayer) werden den Titeln deiner Bibliothek zugeordnet. " +
                    "M3U-Dateien im OneDrive-Musikordner werden beim Einlesen automatisch übernommen.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(
                enabled = trackCount > 0 && !importing,
                onClick = { importLauncher.launch(arrayOf("*/*")) },
            ) { Text("M3U-Datei vom Handy wählen") }
            OutlinedButton(
                enabled = signedIn && folder != null && scan !is ScanState.Running && scan !is ScanState.ReadingTags,
                onClick = { c.repo.reimportM3u() },
            ) { Text("M3U-Dateien aus OneDrive erneut importieren") }
            if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
            importMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }

        SettingsCard("Darstellung", Icons.Filled.Palette) {
            listOf(ThemeMode.SYSTEM to "Wie das Handy", ThemeMode.LIGHT to "Hell", ThemeMode.DARK to "Dunkel").forEach { (mode, label) ->
                Row(
                    Modifier.fillMaxWidth().clickable { c.settings.setThemeMode(mode) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = themeMode == mode, onClick = { c.settings.setThemeMode(mode) })
                    Text(label)
                }
            }
        }

        SettingsCard("Lautstärke", Icons.Filled.VolumeUp) {
            Text(
                "Zusätzlich zur Lautstärke des Handys, in feinen Schritten. Wird gespeichert, " +
                    "damit die Box beim nächsten Start nicht zu laut ist.",
                style = MaterialTheme.typography.bodyMedium,
            )
            VolumeRow()
        }

        SettingsCard("Offline-Downloads", Icons.Filled.DownloadForOffline) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Nur im WLAN herunterladen", Modifier.weight(1f))
                Switch(checked = wifiOnly, onCheckedChange = {
                    c.settings.setWifiOnly(it)
                    c.repo.syncOffline()
                })
            }
            Text("Belegter Speicher: $offlineSize", style = MaterialTheme.typography.bodySmall)
            Text(
                "Offline-Downloads schaltest du pro Playlist ein, auch für „Mag ich“.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Text("modplayer ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    }
}

@Composable
private fun SettingsCard(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null)
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            content()
        }
    }
}
