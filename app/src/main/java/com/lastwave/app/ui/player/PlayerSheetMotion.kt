@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.lastwave.app.ui.player

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

internal const val SHARED_KEY_ARTWORK = "player-artwork"
internal const val SHARED_KEY_TITLE = "player-title"
internal const val SHARED_KEY_SURFACE = "player-surface"

internal val PlayerSharedBoundsSpring = spring<Rect>(
    dampingRatio = 0.78f,
    stiffness = 280f,
)

internal val PlayerSheetOpenSpec = spring<Float>(
    dampingRatio = 0.86f,
    stiffness = 380f,
    visibilityThreshold = 0.002f,
)

internal val PlayerSheetCloseSpec = spring<Float>(
    dampingRatio = 0.90f,
    stiffness = 380f,
    visibilityThreshold = 0.002f,
)

internal val PlayerSheetSettleSpec = spring<Float>(
    dampingRatio = 0.84f,
    stiffness = 360f,
    visibilityThreshold = 0.002f,
)

internal enum class PlayerSheetAnchor {
    COLLAPSED,
    EXPANDED,
}

/**
 * Resolves the target sheet anchor from the dragged downward [offsetPx],
 * release [velocityPxPerSec] (positive downward), and measured [containerHeightPx].
 */
internal fun resolveSheetTargetAnchor(
    offsetPx: Float,
    velocityPxPerSec: Float,
    containerHeightPx: Float,
    flingVelocityPxPerSec: Float,
    collapseFraction: Float = 0.28f,
): PlayerSheetAnchor = when {
    velocityPxPerSec > flingVelocityPxPerSec -> PlayerSheetAnchor.COLLAPSED
    velocityPxPerSec < -flingVelocityPxPerSec -> PlayerSheetAnchor.EXPANDED
    containerHeightPx > 0f && offsetPx > containerHeightPx * collapseFraction -> PlayerSheetAnchor.COLLAPSED
    else -> PlayerSheetAnchor.EXPANDED
}

/**
 * Resolves the host player anchor from normalized [expansion] (0 = collapsed, 1 = expanded)
 * using the same velocity- and distance-based rule as [resolveSheetTargetAnchor].
 */
internal fun resolveExpansionTargetAnchor(
    expansion: Float,
    velocityYPxPerSec: Float,
    containerHeightPx: Float,
    flingVelocityPxPerSec: Float,
    collapseThreshold: Float = 0.72f,
): PlayerSheetAnchor {
    val safeHeight = containerHeightPx.coerceAtLeast(1f)
    val offsetPx = (1f - expansion.coerceIn(0f, 1f)) * safeHeight
    return resolveSheetTargetAnchor(
        offsetPx = offsetPx,
        velocityPxPerSec = velocityYPxPerSec,
        containerHeightPx = safeHeight,
        flingVelocityPxPerSec = flingVelocityPxPerSec,
        collapseFraction = (1f - collapseThreshold).coerceIn(0.05f, 0.95f),
    )
}

internal fun playerSharedBoundsTransform(reduceMotion: Boolean): BoundsTransform =
    BoundsTransform { _, _ -> if (reduceMotion) snap() else PlayerSharedBoundsSpring }

@Immutable
internal data class PlayerSharedTransition(
    val sharedScope: SharedTransitionScope,
    val visibilityScope: AnimatedVisibilityScope,
    val reduceMotion: Boolean,
)

internal val LocalPlayerSharedTransition = staticCompositionLocalOf<PlayerSharedTransition?> { null }

@Composable
internal fun Modifier.playerSharedArtwork(enabled: Boolean = true): Modifier {
    val transition = LocalPlayerSharedTransition.current ?: return this
    if (!enabled) return this
    val transform = remember(transition.reduceMotion) { playerSharedBoundsTransform(transition.reduceMotion) }
    return with(transition.sharedScope) {
        this@playerSharedArtwork.sharedElement(
            sharedContentState = rememberSharedContentState(key = SHARED_KEY_ARTWORK),
            animatedVisibilityScope = transition.visibilityScope,
            boundsTransform = transform,
        )
    }
}

@Composable
internal fun Modifier.playerSharedTitle(enabled: Boolean = true): Modifier {
    val transition = LocalPlayerSharedTransition.current ?: return this
    if (!enabled) return this
    val transform = remember(transition.reduceMotion) { playerSharedBoundsTransform(transition.reduceMotion) }
    return with(transition.sharedScope) {
        this@playerSharedTitle.sharedBounds(
            sharedContentState = rememberSharedContentState(key = SHARED_KEY_TITLE),
            animatedVisibilityScope = transition.visibilityScope,
            boundsTransform = transform,
        )
    }
}

@Composable
internal fun Modifier.playerSharedSurface(enabled: Boolean = true): Modifier {
    val transition = LocalPlayerSharedTransition.current ?: return this
    if (!enabled) return this
    val transform = remember(transition.reduceMotion) { playerSharedBoundsTransform(transition.reduceMotion) }
    return with(transition.sharedScope) {
        this@playerSharedSurface.sharedBounds(
            sharedContentState = rememberSharedContentState(key = SHARED_KEY_SURFACE),
            animatedVisibilityScope = transition.visibilityScope,
            boundsTransform = transform,
        )
    }
}

/** Top corner radius of the sliding sheet in collapsed/transit state. */
internal val PLAYER_SHEET_CORNER_RADIUS = 28.dp

/**
 * Outline for the morphing player card: a rounded rect spanning [left]..[right]
 * horizontally and 0..[height] vertically (layer is already translated to the card top).
 */
internal data class PlayerMorphShape(
    val left: Float,
    val right: Float,
    val height: Float,
    val radius: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val rect = Rect(left, 0f, right, height.coerceAtLeast(0f))
        val r = radius.coerceIn(0f, rect.minDimension / 2f)
        return if (r <= 0.5f) {
            Outline.Rectangle(rect)
        } else {
            Outline.Rounded(RoundRect(rect, CornerRadius(r, r)))
        }
    }
}
