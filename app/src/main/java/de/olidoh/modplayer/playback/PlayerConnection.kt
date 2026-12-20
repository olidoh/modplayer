package de.olidoh.modplayer.playback

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import de.olidoh.modplayer.container
import de.olidoh.modplayer.data.RadioStation
import de.olidoh.modplayer.onedrive.Cover
import de.olidoh.modplayer.data.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class PlayerUiState(
    val mediaId: String? = null,
    val title: String = "",
    val subtitle: String = "",
    val artworkUri: Uri? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val error: String? = null,
    val parentId: String? = null,
    /** Playlist, aus der gerade gespielt wird (0 = Bibliothek, null = nichts/Radio) */
    val sourceId: Long? = null,
) {
    val isRadio: Boolean get() = mediaId?.startsWith(RADIO_PREFIX) == true
    val trackId: String? get() = mediaId?.takeIf { it.startsWith(TRACK_PREFIX) }?.removePrefix(TRACK_PREFIX)
    val stationId: Long? get() = mediaId?.takeIf { isRadio }?.removePrefix(RADIO_PREFIX)?.toLongOrNull()
}

const val TRACK_PREFIX = "track:"
const val RADIO_PREFIX = "radio:"
const val EXTRA_PARENT = "parentId"
/** Playlist, aus der ein Titel gestartet wurde (0 = Bibliothek o. Ä.) */
const val EXTRA_SOURCE = "source"

/** Verbindung der Oberfläche zum Wiedergabe-Dienst. */
class PlayerConnection(private val context: Context) {
    private var controller: MediaController? = null
    private val pending = mutableListOf<(MediaController) -> Unit>()

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = update()
    }

    init {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(listener)
            pending.forEach { it(c) }
            pending.clear()
            update()
        }, ContextCompat.getMainExecutor(context))
    }

    private fun withController(block: (MediaController) -> Unit) {
        controller?.let(block) ?: pending.add(block)
    }

    private fun update() {
        val c = controller ?: return
        val md = c.mediaMetadata
        val mediaId = c.currentMediaItem?.mediaId
        val radio = mediaId?.startsWith(RADIO_PREFIX) == true
        val stationName = c.currentMediaItem?.mediaMetadata?.station?.toString()
        _state.value = PlayerUiState(
            mediaId = mediaId,
            // Beim Radio liefert der Stream (ICY) oft „Interpret - Titel“ als Titel.
            title = md.title?.toString().orEmpty().ifBlank { stationName.orEmpty() },
            subtitle = if (radio) stationName.orEmpty() else listOfNotNull(md.artist, md.albumTitle).joinToString(" · "),
            artworkUri = md.artworkUri,
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            durationMs = c.duration.coerceAtLeast(0),
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            hasNext = c.hasNextMediaItem(),
            hasPrevious = c.hasPreviousMediaItem(),
            error = c.playerError?.let { it.cause?.message ?: it.errorCodeName },
            parentId = c.currentMediaItem?.mediaMetadata?.extras?.getString(EXTRA_PARENT),
            sourceId = if (mediaId?.startsWith(TRACK_PREFIX) == true) c.currentMediaItem?.mediaMetadata?.extras?.getLong(EXTRA_SOURCE) ?: 0L else null,
        )
    }

    fun positionMs(): Long = controller?.currentPosition ?: 0

    /** App-Lautstärke in Prozent; wird gespeichert und auch nach einem Neustart verwendet. */
    fun setVolume(percent: Int) {
        context.container.settings.setVolume(percent)
        withController { it.volume = volumeFor(percent) }
    }

    /**
     * Spielt eine Titelliste. [startIndex] = null: von vorn bzw. bei Zufall mit einem zufälligen Titel.
     * [shuffle] = null lässt die gemerkte Zufallseinstellung unverändert.
     */
    fun playTracks(tracks: List<Track>, startIndex: Int? = null, shuffle: Boolean? = null, source: Long = 0) {
        if (tracks.isEmpty()) return
        val covers = context.container.covers
        val items = tracks.map { it.toMediaItem(covers.cached(Cover(it.id, it.parentId)), source) }
        withController { c ->
            if (shuffle != null) c.shuffleModeEnabled = shuffle
            val start = when {
                startIndex != null -> startIndex.coerceIn(tracks.indices)
                c.shuffleModeEnabled -> tracks.indices.random()
                else -> 0
            }
            c.setMediaItems(items, start, 0)
            c.prepare()
            c.play()
        }
    }

    fun playStation(station: RadioStation) {
        val item = station.toMediaItem()
        withController { c ->
            c.setMediaItem(item)
            c.prepare()
            c.play()
        }
    }

    fun playPause() = withController { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } }
    fun next() = withController { it.seekToNextMediaItem() }
    fun previous() = withController { it.seekToPrevious() }
    fun seekTo(ms: Long) = withController { it.seekTo(ms) }
    fun stop() = withController { it.stop(); it.clearMediaItems() }
    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    /** Nur zwischen „aus“ und „Titel wiederholen“ wechseln */
    fun toggleRepeatOne() = withController {
        it.repeatMode = if (it.repeatMode == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
    }

    fun cycleRepeat() = withController {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
    }
}

/** Hörgerechte Kurve: kleine Werte sind sehr fein abgestuft (20 % entsprechen etwa −28 dB). */
fun volumeFor(percent: Int): Float {
    val x = percent.coerceIn(0, 100) / 100f
    return x * x
}

fun Track.toMediaItem(coverFile: java.io.File? = null, source: Long = 0): MediaItem {
    val uri = PlaybackService.trackUri(id)
    return MediaItem.Builder()
        .setMediaId(TRACK_PREFIX + id)
        .setUri(uri)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setAlbumArtist(albumArtist.ifBlank { null })
                .setGenre(genre.ifBlank { null })
                .setTrackNumber(trackNo.takeIf { it > 0 })
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setArtworkUri(coverFile?.let { Uri.fromFile(it) })
                .setExtras(android.os.Bundle().apply { putString(EXTRA_PARENT, parentId); putLong(EXTRA_SOURCE, source) })
                .build()
        )
        .build()
}

/** Ein Radiosender als abspielbares Element (gemeinsam für App und Widget). */
fun RadioStation.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(RADIO_PREFIX + id)
    .setUri(streamUrl)
    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(streamUrl)).build())
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(name)
            .setStation(name)
            .setArtworkUri(favicon.takeIf { it.isNotBlank() }?.let(Uri::parse))
            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            .setIsPlayable(true)
            .build()
    )
    .build()
