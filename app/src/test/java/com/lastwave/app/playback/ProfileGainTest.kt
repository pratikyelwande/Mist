package com.lastwave.app.playback

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ProfileGainTest {
    @Test fun firstBufferStartsLimitedAndLongPausesCannotJumpToUnity() {
        val first = rampCeiling(Float.NaN, .3f, 0)
        assertThat(first).isEqualTo(.3f)
        assertThat(rampCeiling(first, 1f, 10_000)).isAtMost(.36f)
        assertThat(rampCeiling(first, Float.NaN, 32)).isEqualTo(0f)
    }

    @Test fun smoothBothDirectionsWithoutOvershoot() {
        var gain = 1f
        repeat(20) { gain = rampCeiling(gain, .25f, 10) }
        assertThat(gain).isEqualTo(.25f)
        repeat(100) { gain = rampCeiling(gain, 5f, 10) }
        assertThat(gain).isEqualTo(1f)
    }
}
