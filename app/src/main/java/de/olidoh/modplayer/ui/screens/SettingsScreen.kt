package de.olidoh.modplayer.ui.screens

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import de.olidoh.modplayer.ui.Routes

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

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Einstellungen", style = MaterialTheme.typography.headlineMedium)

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
                    enabled = signedIn && folder != null && scan !is ScanState.Running,
                    onClick = { c.repo.startScan() },
                ) { Text("Neu einlesen") }
            }
            when (val s = scan) {
                is ScanState.Running -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Lese ein … ${s.tracks} Titel in ${s.folders} Ordnern", style = MaterialTheme.typography.bodySmall)
                }
                is ScanState.Done -> Text("Fertig: ${s.tracks} Titel gefunden", style = MaterialTheme.typography.bodySmall)
                is ScanState.Failed -> Text("Fehler: ${s.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                ScanState.Idle -> {}
            }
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

@Composable
private fun SettingsCard(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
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
