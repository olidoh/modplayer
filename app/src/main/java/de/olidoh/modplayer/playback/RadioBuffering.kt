package de.olidoh.modplayer.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy

/** Vorlauf beim Radio: so viele Sekunden werden gesammelt, bevor ein Sender losspielt. */
const val RADIO_HEAD_START_MS = 15_000L

/** Nach einem Funkloch: ab so viel Puffer spielt das Radio weiter. */
private const val RADIO_RESUME_MS = 8_000L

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
        val needUs = (if (parameters.rebuffering) RADIO_RESUME_MS else RADIO_HEAD_START_MS) * 1000
        return parameters.bufferedDurationUs >= needUs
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
