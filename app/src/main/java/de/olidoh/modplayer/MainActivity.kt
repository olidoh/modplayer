package de.olidoh.modplayer

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import de.olidoh.modplayer.ui.ModplayerRoot
import de.olidoh.modplayer.ui.ModplayerTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val signIn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        lifecycleScope.launch {
            container.auth.handleSignInResult(result.data)
                .onSuccess {
                    Toast.makeText(this@MainActivity, "Mit OneDrive verbunden", Toast.LENGTH_SHORT).show()
                    container.sync.requestSync(0)
                }
                .onFailure { Toast.makeText(this@MainActivity, "Anmeldung fehlgeschlagen: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            ModplayerTheme {
                ModplayerRoot(onSignIn = ::startSignIn)
            }
        }
    }

    private fun startSignIn() {
        if (!container.auth.hasClientId()) {
            Toast.makeText(this, "Bitte zuerst die App-ID (Client-ID) eintragen", Toast.LENGTH_LONG).show()
            return
        }
        signIn.launch(container.auth.buildSignInIntent())
    }
}
