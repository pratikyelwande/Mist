package com.lastwave.app.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer

/** Focus gain is independent of the continuously updated AutoMix/crossfade and user gains. */
@UnstableApi
internal class FocusAudioSink(
    private val sink: AudioSink,
    private val ceiling: () -> Float = { 1f },
    private val focusGain: () -> Float,
) : ForwardingAudioSink(sink) {
    private var volume = 1f
    private var appliedVolume = Float.NaN
    private var appliedFocus = Float.NaN
    private var appliedCeiling = Float.NaN
    private var lastMs = 0L

    override fun setVolume(volume: Float) {
        this.volume = volume
        syncVolume()
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        syncVolume()
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    private fun syncVolume() {
        val focus = focusGain()
        val target = ceiling()
        val now = android.os.SystemClock.elapsedRealtime()
        val limit = rampCeiling(appliedCeiling, target, now - lastMs)
        lastMs = now
        if (volume == appliedVolume && focus == appliedFocus && limit == appliedCeiling) return
        appliedCeiling = limit
        if (sink is NativeProcessingAudioSink) {
            sink.setFocusVolume(volume, focus, limit)
        } else {
            super.setVolume(minOf(volume, limit) * focus)
        }
        appliedVolume = volume
        appliedFocus = focus
    }
}

// Limit release speed even across a long pause. The first buffer starts at the requested cap.
internal fun rampCeiling(previous: Float, requested: Float, elapsedMs: Long): Float {
    val target = if (requested.isFinite()) requested.coerceIn(0f, 1f) else 0f
    if (!previous.isFinite()) return target
    val step = elapsedMs.coerceIn(0, 32) / if (target < previous) 100f else 600f
    return target.coerceIn(previous - step, previous + step)
}
