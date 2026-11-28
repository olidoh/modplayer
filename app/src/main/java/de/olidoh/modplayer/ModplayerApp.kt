package de.olidoh.modplayer

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import de.olidoh.modplayer.auth.AuthManager
import de.olidoh.modplayer.data.AppDatabase
import de.olidoh.modplayer.data.LibraryRepository
import de.olidoh.modplayer.data.Settings
import de.olidoh.modplayer.onedrive.GraphClient
import de.olidoh.modplayer.playback.PlayerConnection
import de.olidoh.modplayer.radio.RadioBrowserClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class ModplayerApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(DOWNLOAD_CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        const val DOWNLOAD_CHANNEL = "downloads"
    }
}

/** Einfache manuelle Abhängigkeitsverwaltung für die ganze App. */
class AppContainer(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val settings = Settings(context)
    val db = AppDatabase.build(context)
    val dao = db.dao()
    val auth = AuthManager(context, settings)
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    val graph = GraphClient(http, auth)
    val radio = RadioBrowserClient(http)
    val repo = LibraryRepository(context, dao, graph, settings, scope)
    val player: PlayerConnection by lazy { PlayerConnection(context) }
}

val Context.container: AppContainer
    get() = (applicationContext as ModplayerApp).container
