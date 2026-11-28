package de.olidoh.modplayer

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import de.olidoh.modplayer.onedrive.CoverFetcher
import de.olidoh.modplayer.onedrive.CoverKeyer
import de.olidoh.modplayer.onedrive.CoverStore
import kotlinx.coroutines.launch
import de.olidoh.modplayer.auth.AuthManager
import de.olidoh.modplayer.data.AppDatabase
import de.olidoh.modplayer.data.LibraryRepository
import de.olidoh.modplayer.data.PlaylistSync
import de.olidoh.modplayer.data.Settings
import de.olidoh.modplayer.onedrive.GraphClient
import de.olidoh.modplayer.playback.PlayerConnection
import de.olidoh.modplayer.radio.RadioBrowserClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class ModplayerApp : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(DOWNLOAD_CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW)
        )
        // Nach einem Update fehlende Ordner-IDs (für Cover) durch erneutes Einlesen nachtragen
        container.scope.launch {
            val signedIn = container.auth.signedIn.value
            if ((container.dao.countMissingParent() > 0 || container.dao.countMissingAdded() > 0) && signedIn) container.repo.startScan(restart = false)
            else {
                container.sync.syncNow()
                // Nach dem Update: Interpreten/Titel aus den Dateien nachlesen
                if (signedIn) container.repo.startTagScan()
            }
        }
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(CoverKeyer())
            add(CoverFetcher.Factory { container.covers })
        }
        .crossfade(true)
        .build()

    companion object {
        const val DOWNLOAD_CHANNEL = "downloads"
    }
}

/** Einfache manuelle Abhängigkeitsverwaltung für die ganze App. */
class AppContainer(val context: Context) {
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO +
            // Ein Fehler in einer Hintergrundaufgabe (z. B. kaputtes Senderlogo) darf nie die App abstürzen lassen
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.e("modplayer", "Hintergrundfehler", e) }
    )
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
    val covers = CoverStore(context, graph)
    val repo: LibraryRepository = LibraryRepository(context, dao, graph, settings, scope) { sync.requestSync() }
    val sync: PlaylistSync = PlaylistSync(db, dao, graph, auth, settings, scope) { repo.syncOffline() }
    val player: PlayerConnection by lazy { PlayerConnection(context) }
}

val Context.container: AppContainer
    get() = (applicationContext as ModplayerApp).container
