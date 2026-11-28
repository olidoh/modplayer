package de.olidoh.modplayer.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.view.KeyEvent
import android.widget.RemoteViews
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaButtonReceiver
import de.olidoh.modplayer.MainActivity
import de.olidoh.modplayer.R
import de.olidoh.modplayer.container
import kotlinx.coroutines.launch
import java.io.File

/** Homescreen-Widget: aktueller Titel, Cover, Zurück/Wiedergabe/Weiter und „Mag ich“. */
class PlayerWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TOGGLE_LIKE) {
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
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_TOGGLE_LIKE = "de.olidoh.modplayer.widget.TOGGLE_LIKE"
        private const val KEY_TITLE = "title"
        private const val KEY_SUBTITLE = "subtitle"
        private const val KEY_PLAYING = "playing"
        private const val KEY_TRACK = "track"
        private const val KEY_LIKED = "liked"
        private const val KEY_COVER = "cover"

        private fun prefs(context: Context) = context.getSharedPreferences("widget", Context.MODE_PRIVATE)

        /** Wird vom Wiedergabe-Dienst bei jeder Änderung aufgerufen (beliebiger Thread). */
        fun update(
            context: Context,
            title: String,
            subtitle: String,
            playing: Boolean,
            trackId: String?,
            liked: Boolean,
            cover: File?,
        ) {
            prefs(context).edit()
                .putString(KEY_TITLE, title)
                .putString(KEY_SUBTITLE, subtitle)
                .putBoolean(KEY_PLAYING, playing)
                .putString(KEY_TRACK, trackId)
                .putBoolean(KEY_LIKED, liked)
                .putString(KEY_COVER, cover?.absolutePath)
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

        @OptIn(UnstableApi::class)
        fun render(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, PlayerWidget::class.java)
            if (manager.getAppWidgetIds(component).isEmpty()) return

            val p = prefs(context)
            val views = RemoteViews(context.packageName, R.layout.widget_player)
            views.setTextViewText(R.id.widget_title, p.getString(KEY_TITLE, null) ?: "modplayer")
            views.setTextViewText(R.id.widget_subtitle, p.getString(KEY_SUBTITLE, null) ?: "Tippen zum Öffnen")
            views.setImageViewResource(
                R.id.widget_play,
                if (p.getBoolean(KEY_PLAYING, false)) R.drawable.ic_w_pause else R.drawable.ic_w_play,
            )

            val hasTrack = p.getString(KEY_TRACK, null) != null
            views.setViewVisibility(R.id.widget_like, if (hasTrack) android.view.View.VISIBLE else android.view.View.GONE)
            views.setImageViewResource(
                R.id.widget_like,
                if (p.getBoolean(KEY_LIKED, false)) R.drawable.ic_w_heart else R.drawable.ic_w_heart_outline,
            )

            val bitmap = p.getString(KEY_COVER, null)?.let { path ->
                runCatching {
                    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 2 })
                }.getOrNull()
            }
            if (bitmap != null) views.setImageViewBitmap(R.id.widget_cover, bitmap)
            else views.setImageViewResource(R.id.widget_cover, R.drawable.ic_launcher_foreground)

            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_root, open)
            views.setOnClickPendingIntent(R.id.widget_cover, open)
            views.setOnClickPendingIntent(R.id.widget_play, mediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            views.setOnClickPendingIntent(R.id.widget_next, mediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT))
            views.setOnClickPendingIntent(R.id.widget_prev, mediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS))
            views.setOnClickPendingIntent(
                R.id.widget_like,
                PendingIntent.getBroadcast(
                    context, 1,
                    Intent(context, PlayerWidget::class.java).setAction(ACTION_TOGGLE_LIKE),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            manager.updateAppWidget(component, views)
        }

        @OptIn(UnstableApi::class)
        private fun mediaKey(context: Context, keyCode: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context, 100 + keyCode,
                Intent(Intent.ACTION_MEDIA_BUTTON)
                    .setComponent(ComponentName(context, MediaButtonReceiver::class.java))
                    .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, keyCode)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}
