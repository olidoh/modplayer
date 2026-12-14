package de.olidoh.modplayer.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import android.os.Handler
import android.os.SystemClock
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy

/** Vorlauf beim Radio: so viele Sekunden werden gesammelt, bevor ein Sender losspielt. */
const val RADIO_HEAD_START_MS = 15_000L

/** Nach einem Funkloch: ab so viel Puffer spielt das Radio weiter. */
private const val RADIO_RESUME_MS = 8_000L

/** Mehr als so viel Puffer wird beim Radio nicht gesammelt (sonst wächst der Rückstand zum Live-Stand). */
private const val RADIO_MAX_BUFFER_MS = 20_000L

/** Beim Neuverbinden wegen Rückstand reicht ein kurzer Vorlauf, damit die Lücke klein bleibt. */
@Volatile
var radioQuickStart: Boolean = false

/** Wird vom Wiedergabedienst gesetzt, sobald ein Radiosender läuft. */
@Volatile
var radioActive: Boolean = false

/**
 * Wie die Standard-Puffersteuerung, nur wartet ein Radiosender, bis [RADIO_HEAD_START_MS] Vorlauf da sind.
 * Ein Live-Sender kommt nur in Echtzeit an; der Vorlauf ist der Vorrat, mit dem kurze Funklöcher überbrückt werden.
 */
@OptIn(UnstableApi::class)
class RadioLoadControl : DefaultLoadControl(
    androidx.media3.exoplayer.upstream.DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    /* minBufferMs = */ 30_000,
    /* maxBufferMs = */ 60_000,
    /* bufferForPlaybackMs = */ DEFAULT_BUFFER_FOR_PLAYBACK_MS,
    /* bufferForPlaybackAfterRebufferMs = */ DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    /* targetBufferBytes = */ C.LENGTH_UNSET,
    /* prioritizeTimeOverSizeThresholds = */ true,
    /* backBufferDurationMs = */ 0,
    /* retainBackBufferFromKeyframe = */ false,
) {
    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        if (!isRadio(parameters)) return super.shouldStartPlayback(parameters)
        val needUs = (if (parameters.rebuffering || radioQuickStart) RADIO_RESUME_MS else RADIO_HEAD_START_MS) * 1000
        return parameters.bufferedDurationUs >= needUs
    }

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        if (isRadio(parameters) && parameters.bufferedDurationUs >= RADIO_MAX_BUFFER_MS * 1000) return false
        return super.shouldContinueLoading(parameters)
    }

    private fun isRadio(p: LoadControl.Parameters): Boolean = runCatching {
        val period = p.timeline.getPeriodByUid(p.mediaPeriodId.periodUid, Timeline.Period())
        val window = p.timeline.getWindow(period.windowIndex, Timeline.Window())
        window.mediaItem.mediaId.startsWith(RADIO_PREFIX)
    }.getOrDefault(radioActive)
}

/** Beim Radio nach Netzabbrüchen endlos weiter versuchen (alle paar Sekunden), statt aufzugeben. */
@OptIn(UnstableApi::class)
class RadioErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getMinimumLoadableRetryCount(dataType: Int): Int =
        if (radioActive) Int.MAX_VALUE else super.getMinimumLoadableRetryCount(dataType)
}

/** Ab so viel Rückstand zum Live-Stand verbindet das Radio während der Wiedergabe neu. */
private const val RADIO_MAX_LAG_MS = 30_000L

/** Ab so viel Rückstand (z. B. nach einer Pause) geht es beim Fortsetzen live weiter statt an der alten Stelle. */
private const val RADIO_RESUME_LAG_MS = 5_000L

/**
 * Hält das Radio nah am Live-Stand. Ein Webradio-Stream lässt sich nicht spulen; jeder Hänger und jede Pause
 * bleibt sonst als Rückstand bestehen und addiert sich. Gemessen wird: vergangene Zeit seit Wiedergabebeginn
 * minus tatsächlich gespielte Zeit. Bei HLS-Sendern liefert der Player den Abstand zum Live-Rand selbst.
 */
@OptIn(UnstableApi::class)
class RadioLiveGuard(private val player: ExoPlayer, private val handler: Handler) {
    /** Wanduhr und Position beim ersten Abspielen nach dem (Neu-)Verbinden; -1 = noch nicht gestartet. */
    private var startWallMs = -1L
    private var startPosMs = 0L
    private var lastMediaId: String? = null

    private fun radio() = player.currentMediaItem?.mediaId?.startsWith(RADIO_PREFIX) == true

    /** Wie weit die Wiedergabe hinter dem Zeitpunkt liegt, an dem sie bei lückenlosem Spielen wäre. */
    fun lagMs(): Long {
        if (!radio()) return 0
        // HLS-Sender: der Player kennt den Abstand zum Live-Rand selbst (normale Webradio-Streams nicht)
        val offset = if (player.isCurrentMediaItemLive) player.currentLiveOffset else C.TIME_UNSET
        if (offset != C.TIME_UNSET) {
            val window = player.currentTimeline.takeIf { !it.isEmpty }
                ?.getWindow(player.currentMediaItemIndex, Timeline.Window())
            val target = window?.liveConfiguration?.targetOffsetMs ?: C.TIME_UNSET
            return offset - (if (target == C.TIME_UNSET) 0 else target)
        }
        if (startWallMs < 0) return 0
        // Derselbe Sender neu gestartet: Position beginnt wieder bei 0, Messung neu aufsetzen
        if (player.currentPosition < startPosMs) { startWallMs = -1; markStart(); return 0 }
        return (SystemClock.elapsedRealtime() - startWallMs) - (player.currentPosition - startPosMs)
    }

    /** Zurück an den Live-Stand: HLS springt zum Live-Rand, ein normaler Stream wird neu geöffnet. */
    fun reconnect() {
        val item = player.currentMediaItem ?: return
        startWallMs = -1
        if (player.isCurrentMediaItemLive && player.isCurrentMediaItemSeekable && player.currentLiveOffset != C.TIME_UNSET) {
            player.seekToDefaultPosition()
        } else {
            radioQuickStart = true
            player.setMediaItem(item)
            player.prepare()
        }
    }

    /** Vor dem Fortsetzen: Ist der Rückstand spürbar (z. B. nach einer Pause), live weiter statt alt. */
    fun beforePlay() {
        if (radio() && player.playbackState != Player.STATE_IDLE && lagMs() > RADIO_RESUME_LAG_MS) reconnect()
    }

    val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            // Ein neuer Radiotitel (ICY) tauscht nur die Anzeige; die Messung läuft weiter
            if (mediaItem?.mediaId != lastMediaId) startWallMs = -1
            lastMediaId = mediaItem?.mediaId
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            // Nach einem Abbruch beginnt die Messung mit dem Neuverbinden von vorn
            startWallMs = -1
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying || !radio()) return
            radioQuickStart = false
            markStart()
        }
    }

    /** Beginn der Messung, sobald nach dem (Neu-)Verbinden wirklich Ton kommt. */
    private fun markStart() {
        if (startWallMs >= 0 || !player.isPlaying || !radio()) return
        startWallMs = SystemClock.elapsedRealtime()
        startPosMs = player.currentPosition
    }

    private val tick = object : Runnable {
        override fun run() {
            markStart()
            if (radio() && player.playWhenReady && player.playerError == null && lagMs() > RADIO_MAX_LAG_MS) reconnect()
            handler.postDelayed(this, 5_000)
        }
    }

    fun start() {
        player.addListener(listener)
        handler.postDelayed(tick, 5_000)
    }

    fun stop() {
        handler.removeCallbacks(tick)
        player.removeListener(listener)
    }
}
