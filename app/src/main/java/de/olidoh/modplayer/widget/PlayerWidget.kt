package de.olidoh.modplayer.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.view.KeyEvent
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import de.olidoh.modplayer.MainActivity
import de.olidoh.modplayer.R
import de.olidoh.modplayer.container
import de.olidoh.modplayer.playback.PlaybackService
import de.olidoh.modplayer.playback.RADIO_PREFIX
import de.olidoh.modplayer.playback.toMediaItem
import kotlinx.coroutines.launch
import java.io.File

/** Homescreen-Widget: großes Cover, Wiederholen/Zurück/Wiedergabe/Weiter/Zufall, Titel und „Mag ich“. */
class PlayerWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_TOGGLE_LIKE -> {
                val trackId = prefs(context).getString(KEY_TRACK, null) ?: return
                val pending = goAsync()
                val c = context.container
                c.scope.launch {
                    try {
                        c.repo.toggleLike(trackId)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_PLAY_PAUSE, ACTION_NEXT, ACTION_PREVIOUS, ACTION_SHUFFLE, ACTION_REPEAT -> {
                // Direkt über die Media-Session; der Media-Tasten-Empfänger nimmt ab Android 8 nur „Play“ an.
                // Wichtig: der Kontext eines BroadcastReceivers darf sich nicht an Dienste binden,
                // deshalb den Anwendungskontext verwenden.
                val app = context.applicationContext
                val pending = goAsync()
                val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
                val future = MediaController.Builder(app, token).buildAsync()
                future.addListener({
                    var handedOff = false
                    try {
                        val c = future.get()
                        if (intent.action == ACTION_NEXT && c.currentMediaItem?.mediaId?.startsWith(RADIO_PREFIX) == true) {
                            // Radio: zum nächsten gespeicherten Sender, nach dem letzten wieder zum ersten
                            handedOff = true
                            nextStation(app, c, pending)
                            return@addListener
                        }
                        when (intent.action) {
                            ACTION_PLAY_PAUSE -> when {
                                c.isPlaying -> c.pause()
                                c.mediaItemCount == 0 -> resumeViaMediaButton(app)
                                else -> {
                                    if (c.playbackState == Player.STATE_IDLE) c.prepare()
                                    c.play()
                                }
                            }
                            ACTION_NEXT -> c.seekToNextMediaItem()
                            ACTION_PREVIOUS -> c.seekToPrevious()
                            ACTION_SHUFFLE -> c.shuffleModeEnabled = !c.shuffleModeEnabled
                            ACTION_REPEAT -> c.repeatMode = when (c.repeatMode) {
                                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
                                Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
                                else -> Player.REPEAT_MODE_OFF
                            }
                        }
                        c.release()
                    } catch (_: Exception) {
                        if (intent.action == ACTION_PLAY_PAUSE) resumeViaMediaButton(app)
                    } finally {
                        if (!handedOff) pending.finish()
                    }
                }, ContextCompat.getMainExecutor(app))
            }
            else -> super.onReceive(context, intent)
        }
    }

    private fun nextStation(app: Context, c: MediaController, pending: android.content.BroadcastReceiver.PendingResult) {
        val container = app.container
        container.scope.launch {
            val stations = runCatching { container.dao.stationsOrdered() }.getOrDefault(emptyList())
            ContextCompat.getMainExecutor(app).execute {
                try {
                    if (stations.isNotEmpty()) {
                        val current = c.currentMediaItem?.mediaId?.removePrefix(RADIO_PREFIX)?.toLongOrNull()
                        val index = stations.indexOfFirst { it.id == current } // -1 (unbekannt) → erster Sender
                        val next = stations[(index + 1) % stations.size]
                        c.shuffleModeEnabled = false
                        c.setMediaItem(next.toMediaItem())
                        c.prepare()
                        c.play()
                    }
                } catch (_: Exception) {
                } finally {
                    c.release()
                    pending.finish()
                }
            }
        }
    }

    data class State(
        val title: String,
        val subtitle: String,
        val playing: Boolean,
        val trackId: String?,
        val liked: Boolean,
        val cover: File?,
        val shuffle: Boolean,
        val repeatMode: Int,
        /** Radiosender: nur Play/Pause anzeigen */
        val radio: Boolean = false,
    )

    companion object {
        const val ACTION_TOGGLE_LIKE = "de.olidoh.modplayer.widget.TOGGLE_LIKE"
        const val ACTION_PLAY_PAUSE = "de.olidoh.modplayer.widget.PLAY_PAUSE"
        const val ACTION_NEXT = "de.olidoh.modplayer.widget.NEXT"
        const val ACTION_PREVIOUS = "de.olidoh.modplayer.widget.PREVIOUS"
        const val ACTION_SHUFFLE = "de.olidoh.modplayer.widget.SHUFFLE"
        const val ACTION_REPEAT = "de.olidoh.modplayer.widget.REPEAT"
        private const val KEY_TITLE = "title"
        private const val KEY_SUBTITLE = "subtitle"
        private const val KEY_PLAYING = "playing"
        private const val KEY_TRACK = "track"
        private const val KEY_LIKED = "liked"
        private const val KEY_COVER = "cover"
        private const val KEY_SHUFFLE = "shuffle"
        private const val KEY_REPEAT = "repeat"
        private const val KEY_RADIO = "radio"

        private fun prefs(context: Context) = context.getSharedPreferences("widget", Context.MODE_PRIVATE)

        /** Wird vom Wiedergabe-Dienst bei jeder Änderung aufgerufen (beliebiger Thread). */
        fun update(context: Context, s: State) {
            prefs(context).edit()
                .putString(KEY_TITLE, s.title)
                .putString(KEY_SUBTITLE, s.subtitle)
                .putBoolean(KEY_PLAYING, s.playing)
                .putString(KEY_TRACK, s.trackId)
                .putBoolean(KEY_LIKED, s.liked)
                .putString(KEY_COVER, s.cover?.absolutePath)
                .putBoolean(KEY_SHUFFLE, s.shuffle)
                .putInt(KEY_REPEAT, s.repeatMode)
                .putBoolean(KEY_RADIO, s.radio)
                .commit()
            render(context)
        }

        /** Herz im Widget nachziehen, wenn „Mag ich“ in der App geändert wurde. */
        fun onLikeChanged(context: Context, trackId: String, liked: Boolean) {
            val p = prefs(context)
            if (p.getString(KEY_TRACK, null) == trackId) {
                p.edit().putBoolean(KEY_LIKED, liked).commit()
                render(context)
            }
        }

        /**
         * Lädt Cover oder Senderlogo klein (höchstens 400 px) und quadratisch (Mitte).
         * Große Bilder würden das Speicherlimit für Widgets sprengen und den Dienst abstürzen lassen.
         */
        private fun loadSquare(path: String): android.graphics.Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 400) sample *= 2
            val b = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val side = minOf(b.width, b.height)
            val square = if (b.width == b.height) b
                else android.graphics.Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
            return if (side <= 400) square else android.graphics.Bitmap.createScaledBitmap(square, 400, 400, true)
        }

        fun render(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, PlayerWidget::class.java)
            if (manager.getAppWidgetIds(component).isEmpty()) return

            val p = prefs(context)
            val normal = context.getColor(R.color.widget_on_panel)
            val accent = context.getColor(R.color.widget_accent)
            /** Ausgeschaltete Umschalter (Zufall, Wiederholen) sind heller */
            val off = context.getColor(R.color.widget_off)
            val views = RemoteViews(context.packageName, R.layout.widget_player)

            views.setTextViewText(R.id.widget_title, p.getString(KEY_TITLE, null) ?: "modplayer")
            views.setTextViewText(R.id.widget_subtitle, p.getString(KEY_SUBTITLE, null) ?: "Tippen zum Öffnen")
            views.setImageViewResource(
                R.id.widget_play,
                if (p.getBoolean(KEY_PLAYING, false)) R.drawable.ic_w_pause else R.drawable.ic_w_play,
            )

            val hasTrack = p.getString(KEY_TRACK, null) != null
            views.setViewVisibility(R.id.widget_like, if (hasTrack) View.VISIBLE else View.GONE)
            views.setImageViewResource(
                R.id.widget_like,
                if (p.getBoolean(KEY_LIKED, false)) R.drawable.ic_w_heart else R.drawable.ic_w_heart_outline,
            )

            val repeat = p.getInt(KEY_REPEAT, Player.REPEAT_MODE_OFF)
            views.setImageViewResource(
                R.id.widget_repeat,
                if (repeat == Player.REPEAT_MODE_ONE) R.drawable.ic_w_repeat_one else R.drawable.ic_w_repeat,
            )
            views.setInt(R.id.widget_repeat, "setColorFilter", if (repeat != Player.REPEAT_MODE_OFF) accent else off)
            views.setInt(R.id.widget_shuffle, "setColorFilter", if (p.getBoolean(KEY_SHUFFLE, false)) accent else off)
            listOf(R.id.widget_prev, R.id.widget_play, R.id.widget_next).forEach { views.setInt(it, "setColorFilter", normal) }
            views.setInt(R.id.widget_like, "setColorFilter", accent)
            // Beim Radio nur Play/Pause und „Nächster Sender“
            val trackControls = if (p.getBoolean(KEY_RADIO, false)) View.GONE else View.VISIBLE
            listOf(R.id.widget_repeat, R.id.widget_prev, R.id.widget_shuffle)
                .forEach { views.setViewVisibility(it, trackControls) }
            views.setViewVisibility(R.id.widget_next, View.VISIBLE)

            val bitmap = p.getString(KEY_COVER, null)?.let { path -> runCatching { loadSquare(path) }.getOrNull() }
            if (bitmap != null) views.setImageViewBitmap(R.id.widget_cover, bitmap)
            else views.setImageViewResource(R.id.widget_cover, R.drawable.ic_launcher_foreground)

            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_HOME, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            // Nur Cover und Titelbereich öffnen die App, damit die Tasten ihre Klicks sicher selbst bekommen
            views.setOnClickPendingIntent(R.id.widget_cover, open)
            views.setOnClickPendingIntent(R.id.widget_info, open)
            views.setOnClickPendingIntent(R.id.widget_play, ownAction(context, ACTION_PLAY_PAUSE, 6))
            views.setOnClickPendingIntent(R.id.widget_next, ownAction(context, ACTION_NEXT, 2))
            views.setOnClickPendingIntent(R.id.widget_prev, ownAction(context, ACTION_PREVIOUS, 3))
            views.setOnClickPendingIntent(R.id.widget_shuffle, ownAction(context, ACTION_SHUFFLE, 4))
            views.setOnClickPendingIntent(R.id.widget_repeat, ownAction(context, ACTION_REPEAT, 5))
            views.setOnClickPendingIntent(R.id.widget_like, ownAction(context, ACTION_TOGGLE_LIKE, 1))
            try {
                manager.updateAppWidget(component, views)
            } catch (e: Exception) {
                // Zur Sicherheit ohne Bild erneut versuchen (z. B. wenn ein Bild zu groß ist)
                views.setImageViewResource(R.id.widget_cover, R.drawable.ic_launcher_foreground)
                runCatching { manager.updateAppWidget(component, views) }
            }
        }

        private fun ownAction(context: Context, action: String, requestCode: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context, requestCode,
                Intent(context, PlayerWidget::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        /** Nichts in der Warteschlange: über die Media-Taste starten, dann setzt der Dienst die letzte Wiedergabe fort. */
        @OptIn(UnstableApi::class)
        private fun resumeViaMediaButton(context: Context) {
            context.sendBroadcast(
                Intent(Intent.ACTION_MEDIA_BUTTON)
                    .setComponent(ComponentName(context, MediaButtonReceiver::class.java))
                    .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
            )
        }
    }
}
