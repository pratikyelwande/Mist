package com.lastwave.app.ui.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PlayerMotionDesignTest {

    @Test
    fun sharedBoundsSpring_matchesRequestedPhysics() {
        assertThat(PlayerSharedBoundsSpring.dampingRatio).isWithin(0.001f).of(0.78f)
        assertThat(PlayerSharedBoundsSpring.stiffness).isWithin(0.01f).of(280f)
    }

    @Test
    fun sheetAnchorResolution_respectsVelocityAndMeasuredHeight() {
        val height = 2000f
        val fling = 1800f

        assertThat(
            resolveSheetTargetAnchor(offsetPx = 120f, velocityPxPerSec = 2200f, containerHeightPx = height, flingVelocityPxPerSec = fling),
        ).isEqualTo(PlayerSheetAnchor.COLLAPSED)
        assertThat(
            resolveSheetTargetAnchor(offsetPx = 900f, velocityPxPerSec = -2200f, containerHeightPx = height, flingVelocityPxPerSec = fling),
        ).isEqualTo(PlayerSheetAnchor.EXPANDED)
        assertThat(
            resolveSheetTargetAnchor(offsetPx = 600f, velocityPxPerSec = 0f, containerHeightPx = height, flingVelocityPxPerSec = fling),
        ).isEqualTo(PlayerSheetAnchor.COLLAPSED)
        assertThat(
            resolveSheetTargetAnchor(offsetPx = 300f, velocityPxPerSec = 0f, containerHeightPx = height, flingVelocityPxPerSec = fling),
        ).isEqualTo(PlayerSheetAnchor.EXPANDED)
        assertThat(
            resolveSheetTargetAnchor(offsetPx = 50f, velocityPxPerSec = 0f, containerHeightPx = 0f, flingVelocityPxPerSec = fling),
        ).isEqualTo(PlayerSheetAnchor.EXPANDED)
    }

    @Test
    fun expansionAnchorResolution_matchesSheetThresholdAndFling() {
        val height = 2400f
        val fling = 1800f

        assertThat(resolveExpansionTargetAnchor(1f, 0f, height, fling)).isEqualTo(PlayerSheetAnchor.EXPANDED)
        assertThat(resolveExpansionTargetAnchor(0.73f, 0f, height, fling)).isEqualTo(PlayerSheetAnchor.EXPANDED)
        assertThat(resolveExpansionTargetAnchor(0.70f, 0f, height, fling)).isEqualTo(PlayerSheetAnchor.COLLAPSED)
        assertThat(resolveExpansionTargetAnchor(0.95f, 2100f, height, fling)).isEqualTo(PlayerSheetAnchor.COLLAPSED)
        assertThat(resolveExpansionTargetAnchor(0.30f, -2100f, height, fling)).isEqualTo(PlayerSheetAnchor.EXPANDED)
    }

    @Test
    fun playPauseMorphGeometry_interpolatesAndClampsCleanly() {
        val play = playPauseMorphGeometry(0f)
        val mid = playPauseMorphGeometry(0.5f)
        val pause = playPauseMorphGeometry(1f)

        assertThat(playPauseMorphGeometry(-1f)).isEqualTo(play)
        assertThat(playPauseMorphGeometry(2f)).isEqualTo(pause)
        assertThat(play.right.p1.y).isWithin(0.01f).of(play.right.p2.y)
        assertThat(pause.left.p1.x).isLessThan(pause.right.p0.x)
        assertThat(mid.left.p1.x).isGreaterThan(pause.left.p1.x)
        assertThat(mid.left.p1.x).isLessThan(play.left.p1.x)
    }

    @Test
    fun likePulse_onlyTriggersOnIntentionalIncrementWithoutReduceMotion() {
        assertThat(shouldTriggerLikePulse(currentTrigger = 0, baselineTrigger = 0, reduceMotion = false)).isFalse()
        assertThat(shouldTriggerLikePulse(currentTrigger = 1, baselineTrigger = 1, reduceMotion = false)).isFalse()
        assertThat(shouldTriggerLikePulse(currentTrigger = 0, baselineTrigger = 1, reduceMotion = false)).isFalse()
        assertThat(shouldTriggerLikePulse(currentTrigger = 1, baselineTrigger = 0, reduceMotion = true)).isFalse()
        assertThat(shouldTriggerLikePulse(currentTrigger = 2, baselineTrigger = 0, reduceMotion = false)).isTrue()
    }
}
