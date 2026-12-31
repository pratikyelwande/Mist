package com.lastwave.app.ui.feed

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lastwave.app.ui.common.ExpressiveMotion
import kotlinx.coroutines.delay

/** Reads the system animation duration scale once so Home motion snaps cleanly under reduced motion. */
@Composable
internal fun rememberHomeReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Scroll-linked parallax, slight scale, and fade for the slim Home greeting header.
 * Reads scroll offset solely inside [graphicsLayer] so scrolling never recomposes the header.
 */
internal fun Modifier.homeGreetingScrollEffect(
    listState: LazyListState,
    reduceMotion: Boolean,
): Modifier = if (reduceMotion) this else this.graphicsLayer {
    val rawOffset = if (listState.firstVisibleItemIndex == 0) {
        listState.firstVisibleItemScrollOffset.toFloat()
    } else {
        size.height.coerceAtLeast(1f) * 2f
    }
    val range = (size.height * 1.4f).coerceAtLeast(120f)
    val progress = (rawOffset / range).coerceIn(0f, 1f)
    translationY = rawOffset * 0.22f
    val scale = 1f - progress * 0.04f
    scaleX = scale
    scaleY = scale
    alpha = 1f - progress * 0.85f
}

/**
 * One-shot restrained entrance settle for visible Home sections.
 * Caps stagger delay to the first 5 sections and never loops or replays on scroll-back.
 */
@Composable
internal fun Modifier.homeSectionEntrance(
    orderIndex: Int,
    reduceMotion: Boolean,
): Modifier {
    if (reduceMotion) return this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        val staggerMs = (orderIndex.coerceIn(0, 4) * 35L)
        if (staggerMs > 0L) delay(staggerMs)
        progress.animateTo(1f, animationSpec = ExpressiveMotion.effectsDefault())
    }
    return this.graphicsLayer {
        val p = progress.value
        alpha = p
        translationY = (1f - p) * 14.dp.toPx()
    }
}
