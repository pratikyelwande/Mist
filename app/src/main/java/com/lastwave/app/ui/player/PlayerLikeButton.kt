package com.lastwave.app.ui.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lastwave.app.ui.common.ExpressiveMotion
import com.lastwave.app.ui.common.LocalAmbientAnimationsActive
import com.lastwave.app.ui.theme.LiquidGlassPreset
import com.lastwave.app.ui.theme.LiquidGlassSurface
import com.lastwave.app.ui.theme.LocalLiquidGlass
import com.lastwave.app.ui.theme.liquidGlassChrome
import com.lastwave.app.ui.theme.liquidGlassContainerColor
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val PlayerLikedColor = Color(0xFFE91E63) // Vibrant pink-red
private val LikedBg = Color.White.copy(alpha = 0.92f)
private const val LIKE_BURST_PARTICLE_COUNT = 8

/**
 * Pure check ensuring Like pulse/burst only runs for an intentional tap increment,
 * never on initial composition, recomposition, or background account sync.
 */
internal fun shouldTriggerLikePulse(
    currentTrigger: Int,
    baselineTrigger: Int,
    reduceMotion: Boolean,
): Boolean = !reduceMotion && currentTrigger > baselineTrigger

@Composable
internal fun PlayerLikeButton(
    liked: Boolean,
    onClick: () -> Unit,
    size: Dp,
    modifier: Modifier = Modifier,
    pulseTrigger: Int = 0,
) {
    val playerForeground = LocalPlayerForeground.current
    val solidContainer = LocalPlayerButtonContainer.current
    val solidContent = LocalPlayerButtonContent.current
    val likeMotion = LocalPlayerLikeMotion.current
    val ambientActive = LocalAmbientAnimationsActive.current
    val reduceMotion = rememberPlayerReduceMotion()
    val overlayHandlesUnlike = likeMotion != null && ambientActive && !reduceMotion
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = ExpressiveMotion.spatialFast(),
        label = "heartPress",
    )

    // Pop (1.0 -> 1.3 -> 1.0) and particle burst run ONLY when pulseTrigger advances
    // from an intentional tap result — never on recomposition or account sync.
    val initialPulse = remember { pulseTrigger }
    val heartPopScale = remember { Animatable(1f) }
    val burstProgress = remember { Animatable(1f) }
    LaunchedEffect(pulseTrigger, reduceMotion) {
        if (!shouldTriggerLikePulse(pulseTrigger, initialPulse, reduceMotion)) {
            heartPopScale.snapTo(1f)
            burstProgress.snapTo(1f)
            return@LaunchedEffect
        }
        coroutineScope {
            launch {
                heartPopScale.snapTo(1f)
                heartPopScale.animateTo(1.3f, tween(durationMillis = 110, easing = FastOutSlowInEasing))
                heartPopScale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 420f))
            }
            launch {
                burstProgress.snapTo(0f)
                burstProgress.animateTo(1f, tween(durationMillis = 420, easing = FastOutSlowInEasing))
            }
        }
    }

    val fillProgress by animateFloatAsState(
        targetValue = if (liked) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "heartFill",
    )

    val background by animateColorAsState(
        targetValue = if (liked) LikedBg else (solidContainer ?: playerForeground.copy(alpha = 0.14f)),
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "heartBackground",
    )

    val foreground by animateColorAsState(
        targetValue = if (liked) PlayerLikedColor else (solidContent ?: playerForeground.copy(alpha = 0.85f)),
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "heartForeground",
    )

    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        // Small radial burst drawn outside button clip without triggering recomposition per frame.
        Canvas(Modifier.fillMaxSize()) {
            val p = burstProgress.value
            if (p >= 1f) return@Canvas
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val baseRadius = this.size.minDimension * 0.42f
            val travel = this.size.minDimension * 0.52f * p
            val dotRadius = (3.dp.toPx() * (1f - 0.55f * p)).coerceAtLeast(1f)
            val alpha = (1f - p).coerceIn(0f, 1f)
            repeat(LIKE_BURST_PARTICLE_COUNT) { idx ->
                val angle = idx * (2.0 * PI / LIKE_BURST_PARTICLE_COUNT)
                val pos = center + Offset(
                    x = (cos(angle) * (baseRadius + travel)).toFloat(),
                    y = (sin(angle) * (baseRadius + travel)).toFloat(),
                )
                drawCircle(
                    color = if (idx % 2 == 0) PlayerLikedColor else Color(0xFFFF80AB),
                    radius = dotRadius,
                    center = pos,
                    alpha = alpha,
                )
            }
        }
        LiquidGlassSurface(
            glassModifier = Modifier.liquidGlassChrome(
                CircleShape,
                LocalLiquidGlass.current,
                LiquidGlassPreset.PlayerControls,
                interactionSource = interaction,
            ),
            onClick = onClick,
            interactionSource = interaction,
            shape = CircleShape,
            color = liquidGlassContainerColor(background),
            contentColor = foreground,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coordinates ->
                    likeMotion?.button = coordinates.positionInRoot() +
                        Offset(coordinates.size.width / 2f, coordinates.size.height / 2f)
                    likeMotion?.buttonWidth = coordinates.size.width.toFloat()
                }
                .semantics {
                    selected = liked
                    contentDescription = if (liked) "Unlike song" else "Like song"
                }
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                },
        ) {
            val iconSize = size * 0.52f
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val outlineVisible = if (overlayHandlesUnlike && !liked) true else fillProgress < 1f
                if (outlineVisible) {
                    Icon(
                        imageVector = Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = foreground,
                        modifier = Modifier
                            .size(iconSize)
                            .graphicsLayer {
                                if (overlayHandlesUnlike && !liked) {
                                    // Stationary unliked heart revealed cleanly as broken halves separate.
                                    alpha = 1f
                                    scaleX = 1f
                                    scaleY = 1f
                                } else {
                                    alpha = (1f - fillProgress).coerceIn(0f, 1f)
                                    val s = (1f - 0.2f * fillProgress).coerceIn(0.8f, 1f)
                                    scaleX = s
                                    scaleY = s
                                }
                            },
                    )
                }
                val filledVisible = if (overlayHandlesUnlike) liked else fillProgress > 0f
                if (filledVisible) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = PlayerLikedColor,
                        modifier = Modifier
                            .size(iconSize)
                            .graphicsLayer {
                                alpha = fillProgress.coerceIn(0f, 1f)
                                val s = if (liked) heartPopScale.value else (0.8f + 0.2f * fillProgress)
                                scaleX = s
                                scaleY = s
                            },
                    )
                }
            }
        }
    }
}
