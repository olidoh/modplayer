package de.olidoh.modplayer.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import androidx.media3.common.Player
import de.olidoh.modplayer.data.AppDatabase
import de.olidoh.modplayer.onedrive.Cover
import de.olidoh.modplayer.widget.PlayerWidget
import kotlinx.coroutines.launch
import de.olidoh.modplayer.MainActivity
import de.olidoh.modplayer.container
import java.io.File

/**
 * Hintergrund-Wiedergabe mit Media3. Titel werden über „onedrive://item/<id>“ adressiert;
 * beim Abspielen wird daraus die lokale Offline-Datei oder eine frische OneDrive-Download-URL.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val c = applicationContext.container

        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("modplayer/0.1")
        val upstream = DefaultDataSource.Factory(this, http)
        val resolving = ResolvingDataSource.Factory(upstream) { spec ->
            val id = spec.uri.lastPathSegment
            if (spec.uri.scheme != SCHEME || id == null) {
                spec
            } else {
                val local = c.dao.localPath(id)?.let(::File)?.takeIf { it.exists() }
                if (local != null) spec.withUri(Uri.fromFile(local))
                else spec.withUri(Uri.parse(c.graph.downloadUrlBlocking(id)))
            }
        }

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolving).setLoadErrorHandlingPolicy(RadioErrorPolicy()))
            .setLoadControl(RadioLoadControl())
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        player.volume = volumeFor(c.settings.volume.value)
        // Zufall und Wiederholen wie zuletzt eingestellt
        player.shuffleModeEnabled = c.settings.shuffle
        player.repeatMode = c.settings.repeatMode
        attachListeners(player)
        handler.postDelayed(playCounter, 1_000)
        liveGuard = RadioLiveGuard(player, handler).also { it.start() }

        // Beim Radio: „Weiter“ (Kopfhörer, Benachrichtigung, Auto) springt zum nächsten gespeicherten Sender
        val sessionPlayer = object : androidx.media3.common.ForwardingPlayer(player) {
            private fun radio() = player.currentMediaItem?.mediaId?.startsWith(RADIO_PREFIX) == true

            override fun getAvailableCommands(): Player.Commands {
                val base = super.getAvailableCommands()
                return if (radio()) base.buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).build()
                else base
            }

            override fun isCommandAvailable(command: Int): Boolean =
                (radio() && (command == Player.COMMAND_SEEK_TO_NEXT || command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)) ||
                    super.isCommandAvailable(command)

            override fun hasNextMediaItem(): Boolean = radio() || super.hasNextMediaItem()

            override fun seekToNext() { if (radio()) nextStation(player) else super.seekToNext() }

            override fun seekToNextMediaItem() { if (radio()) nextStation(player) else super.seekToNextMediaItem() }

            // Radio nach einer Pause: live weiter statt an der alten Stelle
            override fun play() { liveGuard?.beforePlay(); super.play() }

            override fun setPlayWhenReady(playWhenReady: Boolean) {
                if (playWhenReady && !player.playWhenReady) liveGuard?.beforePlay()
                super.setPlayWhenReady(playWhenReady)
            }
        }

        session = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(openApp)
            .setCallback(object : MediaSession.Callback {
                // Der Controller überträgt keine URIs; wir setzen sie aus den Request-Metadaten.
                override fun onPlaybackResumption(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                    val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
                    c.scope.launch {
                        try {
                            future.set(loadSavedQueue())
                        } catch (e: Exception) {
                            future.setException(e)
                        }
                    }
                    return future
                }

                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> =
                    Futures.immediateFuture(
                        mediaItems.map { item ->
                            val uri = item.requestMetadata.mediaUri
                            if (uri != null) item.buildUpon().setUri(uri).build() else item
                        }.toMutableList()
                    )
            })
            .build()
    }

    private val prefs by lazy { getSharedPreferences("queue", MODE_PRIVATE) }

    // --- Zählen für „Mag ich Deluxe“: ein Titel zählt erst, wenn seine ersten 45 Sekunden
    // am Stück gelaufen sind (ab Anfang, ohne Spulen). Pausieren unterbricht nicht. ---
    private val handler = Handler(Looper.getMainLooper())
    private var liveGuard: RadioLiveGuard? = null
    private var countedMediaId: String? = null
    /** Wie lange der aktuelle Titel tatsächlich lief (für „nur kurz angehört“) */
    private var heardMediaId: String? = null
    private var heardMs = 0L
    /** Nur Titel, die gerade aus „Mag ich Deluxe“ laufen, können dort rausfliegen */
    private var heardFromTop = false
    /** Titel, der von vorn gestartet und seitdem nicht gespult wurde */
    private var cleanStartMediaId: String? = null
    private val playCounter = object : Runnable {
        override fun run() {
            val player = session?.player ?: return
            val mediaId = player.currentMediaItem?.mediaId
            if (player.isPlaying && mediaId != null && mediaId == heardMediaId) heardMs += 1_000
            if (player.isPlaying && mediaId != null && mediaId.startsWith(TRACK_PREFIX) &&
                mediaId != countedMediaId && mediaId == cleanStartMediaId
            ) {
                // Sehr kurze Titel (unter 45 s) zählen, wenn sie fast bis zum Ende gelaufen sind
                val duration = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
                if (player.currentPosition >= minOf(COUNT_AFTER_MS, duration - 2_000)) {
                    countedMediaId = mediaId
                    val id = mediaId.removePrefix(TRACK_PREFIX)
                    val c = applicationContext.container
                    c.scope.launch { runCatching { c.repo.recordPlay(id) } }
                }
            }
            handler.postDelayed(this, 1_000)
        }
    }

    private fun attachListeners(player: Player) {
        val c = applicationContext.container
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                radioActive = mediaItem?.mediaId?.startsWith(RADIO_PREFIX) == true
                reconnectDelay = 2_000L
                // Läuft gerade „Mag ich Deluxe“ und wurde der Titel nach weniger als 30 Sekunden von Hand verlassen
                // (Weiter, Zurück, anderer Titel): aus „Mag ich Deluxe“ nehmen. Natürliches Ende (AUTO) und Wiederholung zählen nicht.
                val prev = heardMediaId
                if (prev != null && heardFromTop && prev != mediaItem?.mediaId && heardMs < SKIP_DROP_MS &&
                    reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && prev.startsWith(TRACK_PREFIX)
                ) {
                    val id = prev.removePrefix(TRACK_PREFIX)
                    c.scope.launch { runCatching { c.repo.dropFromTopIfListed(id) } }
                }
                heardMediaId = mediaItem?.mediaId
                heardFromTop = mediaItem?.mediaMetadata?.extras?.getLong(EXTRA_SOURCE) == AppDatabase.TOP_ID
                heardMs = 0
            }

            /** Webradio: Der Sender schickt den laufenden Titel im Stream mit (ICY „StreamTitle“). */
            override fun onMetadata(metadata: androidx.media3.common.Metadata) {
                val icy = (0 until metadata.length()).map { metadata.get(it) }
                    .filterIsInstance<androidx.media3.extractor.metadata.icy.IcyInfo>().firstOrNull() ?: return
                showRadioTitle(player, icy.title?.trim()?.trim('-', ' ')?.takeIf { it.isNotEmpty() })
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // Radio: nach einem Abbruch selbst neu verbinden, solange der Nutzer nicht auf Pause gedrückt hat
                if (player.currentMediaItem?.mediaId?.startsWith(RADIO_PREFIX) == true) scheduleReconnect(player)
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && player.isPlaying) reconnectDelay = 2_000L
                if (events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_TIMELINE_CHANGED,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                    )
                ) {
                    updateWidget(player)
                }
                if (events.contains(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) c.settings.shuffle = player.shuffleModeEnabled
                if (events.contains(Player.EVENT_REPEAT_MODE_CHANGED)) c.settings.repeatMode = player.repeatMode
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED)) {
                    saveQueue(player)
                }
                // Neuer Start von vorn (auch Wiederholung desselben Titels) zählt erneut;
                // Spulen oder Fortsetzen mitten im Titel macht den Durchlauf ungültig
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_POSITION_DISCONTINUITY)) {
                    val id = player.currentMediaItem?.mediaId
                    if (player.currentPosition < 1_500) {
                        countedMediaId = null
                        cleanStartMediaId = id
                    } else if (id != countedMediaId) {
                        cleanStartMediaId = null
                    }
                }
                if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && !player.isPlaying) {
                    prefs.edit().putLong(KEY_POS, player.currentPosition).apply()
                }
            }
        })
    }

    /** Schreibt den laufenden Radiotitel in die Metadaten (App, Widget, Benachrichtigung, Auto). */
    private fun showRadioTitle(player: Player, song: String?) {
        val item = player.currentMediaItem ?: return
        if (!item.mediaId.startsWith(RADIO_PREFIX)) return
        val md = item.mediaMetadata
        val station = md.station?.toString() ?: md.title?.toString().orEmpty()
        val title = song ?: station
        if (md.title?.toString() == title) return
        val updated = md.buildUpon()
            .setTitle(title)
            .setArtist(if (song != null) station else null)
            .setStation(station)
            .build()
        // Gleiche Stream-URL: der Player tauscht nur die Anzeige, die Wiedergabe läuft ohne Unterbrechung weiter
        runCatching { player.replaceMediaItem(player.currentMediaItemIndex, item.buildUpon().setMediaMetadata(updated).build()) }
    }

    /** Nächster gespeicherter Sender in der Reihenfolge des Startbildschirms, nach dem letzten wieder der erste. */
    private fun nextStation(player: Player) {
        val c = applicationContext.container
        val currentId = player.currentMediaItem?.mediaId?.removePrefix(RADIO_PREFIX)?.toLongOrNull()
        c.scope.launch {
            val stations = runCatching { c.dao.stationsOrdered() }.getOrDefault(emptyList())
            if (stations.isEmpty()) return@launch
            val index = stations.indexOfFirst { it.id == currentId } // -1 (nicht gespeichert) → erster Sender
            val next = stations[(index + 1) % stations.size]
            handler.post {
                player.setMediaItem(next.toMediaItem())
                player.prepare()
                player.play()
            }
        }
    }

    private var reconnectDelay = 2_000L

    /** Neuer Verbindungsversuch mit wachsender Pause (2, 4, 8 … höchstens 30 Sekunden). */
    private fun scheduleReconnect(player: Player) {
        val delay = reconnectDelay
        reconnectDelay = (reconnectDelay * 2).coerceAtMost(30_000L)
        handler.postDelayed({
            val item = player.currentMediaItem
            if (player.playerError != null && player.playWhenReady && item?.mediaId?.startsWith(RADIO_PREFIX) == true) {
                player.prepare()
                player.play()
            }
        }, delay)
    }

    private fun updateWidget(player: Player) {
        val c = applicationContext.container
        val item = player.currentMediaItem
        val md = player.mediaMetadata
        val mediaId = item?.mediaId
        val trackId = mediaId?.takeIf { it.startsWith(TRACK_PREFIX) }?.removePrefix(TRACK_PREFIX)
        val parentId = item?.mediaMetadata?.extras?.getString(EXTRA_PARENT).orEmpty()
        val station = item?.mediaMetadata?.station?.toString()
        val title = md.title?.toString().orEmpty().ifBlank { station ?: "modplayer" }
        val subtitle = if (trackId == null) station.orEmpty() else listOfNotNull(md.artist).joinToString()
        val playing = player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
        val shuffle = player.shuffleModeEnabled
        val repeat = player.repeatMode
        c.scope.launch {
            val liked = trackId != null && c.dao.isLiked(trackId)
            val cover = trackId?.let { c.covers.get(Cover(it, parentId)) }
                ?: (item?.mediaMetadata?.artworkUri ?: md.artworkUri)?.toString()?.takeIf { it.startsWith("http") }?.let { stationLogo(it) }
            PlayerWidget.update(
                applicationContext,
                PlayerWidget.State(title, subtitle, playing, trackId, liked, cover, shuffle, repeat,
                    radio = mediaId?.startsWith(RADIO_PREFIX) == true),
            )
        }
    }

    /** Senderlogo (Favicon) einmal laden und auf dem Gerät zwischenspeichern, für das Widget. */
    private suspend fun stationLogo(url: String): File? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val dir = File(filesDir, "logos").apply { mkdirs() }
        val f = File(dir, Integer.toHexString(url.hashCode()) + ".img")
        if (f.length() > 0) return@withContext f
        runCatching {
            applicationContext.container.http.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.bytes()?.let { f.writeBytes(it) }
            }
        }
        // Nur die Maße prüfen (kein volles Dekodieren): ist es überhaupt ein lesbares Bild?
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { android.graphics.BitmapFactory.decodeFile(f.absolutePath, bounds) }
        f.takeIf { it.length() > 0 && bounds.outWidth > 0 }
    }

    /** Merkt sich die Warteschlange (nur Titel), damit Wiedergabe nach Neustart fortgesetzt werden kann. */
    private fun saveQueue(player: Player) {
        val current = player.currentMediaItem
        if (current != null && current.mediaId.startsWith(RADIO_PREFIX)) {
            // Radiosender merken, damit Play (Widget, Kopfhörer) nach dem Stoppen wieder diesen Sender startet
            val md = current.mediaMetadata
            val url = (current.requestMetadata.mediaUri ?: current.localConfiguration?.uri)?.toString() ?: return
            prefs.edit()
                .putString(KEY_MODE, MODE_RADIO)
                .putString(KEY_RADIO_ID, current.mediaId)
                .putString(KEY_RADIO_URL, url)
                .putString(KEY_RADIO_NAME, md.station?.toString() ?: md.title?.toString().orEmpty())
                .putString(KEY_RADIO_LOGO, md.artworkUri?.toString())
                .apply()
            return
        }
        val ids = (0 until player.mediaItemCount)
            .map { player.getMediaItemAt(it).mediaId }
            .filter { it.startsWith(TRACK_PREFIX) }
            .map { it.removePrefix(TRACK_PREFIX) }
        if (ids.isEmpty()) return
        prefs.edit()
            .putString(KEY_MODE, MODE_TRACKS)
            .putString(KEY_IDS, ids.joinToString("\n"))
            .putInt(KEY_INDEX, player.currentMediaItemIndex)
            .putLong(KEY_SOURCE, current?.mediaMetadata?.extras?.getLong(EXTRA_SOURCE) ?: 0L)
            .putLong(KEY_POS, player.currentPosition)
            .apply()
    }

    private suspend fun loadSavedQueue(): MediaSession.MediaItemsWithStartPosition {
        val c = applicationContext.container
        if (prefs.getString(KEY_MODE, null) == MODE_RADIO) {
            val url = prefs.getString(KEY_RADIO_URL, null)
            if (url != null) {
                val name = prefs.getString(KEY_RADIO_NAME, null).orEmpty()
                val item = MediaItem.Builder()
                    .setMediaId(prefs.getString(KEY_RADIO_ID, null) ?: RADIO_PREFIX)
                    .setUri(url)
                    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(url)).build())
                    .setMediaMetadata(
                        androidx.media3.common.MediaMetadata.Builder()
                            .setTitle(name)
                            .setStation(name)
                            .setArtworkUri(prefs.getString(KEY_RADIO_LOGO, null)?.let(Uri::parse))
                            .setMediaType(androidx.media3.common.MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                            .setIsPlayable(true)
                            .build()
                    )
                    .build()
                return MediaSession.MediaItemsWithStartPosition(listOf(item), 0, C.TIME_UNSET)
            }
        }
        var ids = prefs.getString(KEY_IDS, null)?.split("\n")?.filter { it.isNotBlank() }.orEmpty()
        var index = prefs.getInt(KEY_INDEX, 0)
        var pos = prefs.getLong(KEY_POS, 0)
        var source = prefs.getLong(KEY_SOURCE, 0)
        if (ids.isEmpty()) {
            // Noch nie etwas gespielt: mit „Mag ich“ starten
            ids = c.dao.playlistTracksOnce(AppDatabase.LIKED_ID).map { it.id }
            index = 0; pos = 0; source = AppDatabase.LIKED_ID
        }
        val byId = ids.chunked(500).flatMap { c.dao.tracksByIds(it) }.associateBy { it.id }
        val tracks = ids.mapNotNull { byId[it] }
        if (tracks.isEmpty()) throw IllegalStateException("Nichts zum Fortsetzen")
        val items = tracks.map { it.toMediaItem(c.covers.cached(Cover(it.id, it.parentId)), source) }
        return MediaSession.MediaItemsWithStartPosition(items, index.coerceIn(items.indices), pos)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(playCounter)
        liveGuard?.stop()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        const val SCHEME = "onedrive"
        /** „Mag ich Deluxe“: so lange muss ein Titel ab Anfang am Stück laufen */
        private const val COUNT_AFTER_MS = 45_000L
        /** Kürzer gehört und dann übersprungen: raus aus „Mag ich Deluxe“ */
        private const val SKIP_DROP_MS = 30_000L
        private const val KEY_IDS = "ids"
        private const val KEY_INDEX = "index"
        private const val KEY_POS = "pos"
        private const val KEY_SOURCE = "source"
        private const val KEY_MODE = "mode"
        private const val MODE_RADIO = "radio"
        private const val MODE_TRACKS = "tracks"
        private const val KEY_RADIO_ID = "radio_id"
        private const val KEY_RADIO_URL = "radio_url"
        private const val KEY_RADIO_NAME = "radio_name"
        private const val KEY_RADIO_LOGO = "radio_logo"
        fun trackUri(id: String): Uri = Uri.parse("$SCHEME://item/$id")
    }
}
