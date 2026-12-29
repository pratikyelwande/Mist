package com.lastwave.app.ui.theme

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import com.lastwave.app.data.local.MistThemePreset

/**
 * Extra non-Material visual tokens shared across Mist surfaces (player gradients,
 * frosted translucency, and progress accents). Provided via [LocalMistThemeTokens]
 * so surfaces can crossfade smoothly without rebuilding the root [ColorScheme] every frame.
 */
@Immutable
data class MistThemeTokens(
    val preset: MistThemePreset,
    val isDark: Boolean,
    val gradientTop: Color,
    val gradientBottom: Color,
    val frostedSurface: Color,
    val frostedBorder: Color,
    val playerSurface: Color,
    val playerForeground: Color,
    val controlContainer: Color,
    val controlContent: Color,
    val progressActive: Color,
    val progressTrack: Color,
    val accentGlow: Color,
)

val LocalMistThemeTokens = compositionLocalOf {
    mistThemeTokensFor(MistThemePreset.MIDNIGHT_MIST)
}

internal fun isUsablePaletteHex(hex: String?): Boolean {
    if (hex.isNullOrBlank()) return false
    val clean = hex.trim().removePrefix("#")
    return clean.length == 6 && clean.toIntOrNull(16) != null
}

private val MidnightMistScheme = darkColorScheme(
    primary = Color(0xFFB8A5FF),
    onPrimary = Color(0xFF1E134A),
    primaryContainer = Color(0xFF332A5C),
    onPrimaryContainer = Color(0xFFE6DFFF),
    secondary = Color(0xFF9DB2E8),
    onSecondary = Color(0xFF14213D),
    secondaryContainer = Color(0xFF233052),
    onSecondaryContainer = Color(0xFFDCE5FF),
    tertiary = Color(0xFFC9B6F2),
    onTertiary = Color(0xFF28194B),
    tertiaryContainer = Color(0xFF3B2C66),
    onTertiaryContainer = Color(0xFFEEE8FF),
    background = Color(0xFF0B0F1A),
    onBackground = Color(0xFFECEEFF),
    surface = Color(0xFF0F1524),
    onSurface = Color(0xFFECEEFF),
    surfaceVariant = Color(0xFF1B2338),
    onSurfaceVariant = Color(0xFFA8B0CE),
    surfaceContainerLowest = Color(0xFF080B14),
    surfaceContainerLow = Color(0xFF121829),
    surfaceContainer = Color(0xFF171E33),
    surfaceContainerHigh = Color(0xFF1E2740),
    surfaceContainerHighest = Color(0xFF26314F),
    outline = Color(0xFF525C7A),
    outlineVariant = Color(0xFF2A334E),
    inverseSurface = Color(0xFFE5E8F7),
    inverseOnSurface = Color(0xFF151B2C),
    inversePrimary = Color(0xFF5E4BA8),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color.Black,
)

private val FrostNordicScheme = lightColorScheme(
    primary = Color(0xFF2B6F85),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCBE2EC),
    onPrimaryContainer = Color(0xFF10323F),
    secondary = Color(0xFF45697A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD3E5EE),
    onSecondaryContainer = Color(0xFF1A3340),
    tertiary = Color(0xFF4E6580),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD8E4F2),
    onTertiaryContainer = Color(0xFF1B2E45),
    background = Color(0xFFECF3F8),
    onBackground = Color(0xFF1B303E),
    surface = Color(0xFFECF3F8),
    onSurface = Color(0xFF1B303E),
    surfaceVariant = Color(0xFFD8E6EF),
    onSurfaceVariant = Color(0xFF435B6B),
    surfaceContainerLowest = Color(0xFFF6FAFD),
    surfaceContainerLow = Color(0xFFE5EFF5),
    surfaceContainer = Color(0xFFDDE9F1),
    surfaceContainerHigh = Color(0xFFD2E2EC),
    surfaceContainerHighest = Color(0xFFC6D9E6),
    outline = Color(0xFF6D8798),
    outlineVariant = Color(0xFFB7CCD9),
    inverseSurface = Color(0xFF1F3443),
    inverseOnSurface = Color(0xFFEAF3F8),
    inversePrimary = Color(0xFF8CCAE0),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    scrim = Color.Black,
)

private val CyberVaporScheme = darkColorScheme(
    primary = Color(0xFF00E5FF),
    onPrimary = Color(0xFF002026),
    primaryContainer = Color(0xFF003B45),
    onPrimaryContainer = Color(0xFFB3F7FF),
    secondary = Color(0xFFB77CFF),
    onSecondary = Color(0xFF200046),
    secondaryContainer = Color(0xFF331557),
    onSecondaryContainer = Color(0xFFEBDCFF),
    tertiary = Color(0xFFE56EF5),
    onTertiary = Color(0xFF2B0033),
    tertiaryContainer = Color(0xFF47114F),
    onTertiaryContainer = Color(0xFFFFD6FF),
    background = Color(0xFF000000),
    onBackground = Color(0xFFEAFBFF),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFEAFBFF),
    surfaceVariant = Color(0xFF121622),
    onSurfaceVariant = Color(0xFFA3B8C4),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF080A10),
    surfaceContainer = Color(0xFF0E121B),
    surfaceContainerHigh = Color(0xFF151A27),
    surfaceContainerHighest = Color(0xFF1C2334),
    outline = Color(0xFF3A495C),
    outlineVariant = Color(0xFF1C2536),
    inverseSurface = Color(0xFFEAFBFF),
    inverseOnSurface = Color(0xFF0A0F14),
    inversePrimary = Color(0xFF006A78),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color.Black,
)

private val LightMistScheme = lightColorScheme(
    primary = Color(0xFF6D5BD0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE5E0FA),
    onPrimaryContainer = Color(0xFF271E5C),
    secondary = Color(0xFF70698F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE9E6F5),
    onSecondaryContainer = Color(0xFF2C2645),
    tertiary = Color(0xFF8C6394),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF3E2F7),
    onTertiaryContainer = Color(0xFF3B1B42),
    background = Color(0xFFF5F6FA),
    onBackground = Color(0xFF1E222E),
    surface = Color(0xFFF5F6FA),
    onSurface = Color(0xFF1E222E),
    surfaceVariant = Color(0xFFE6E8F2),
    onSurfaceVariant = Color(0xFF4F5467),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFEEF7),
    surfaceContainer = Color(0xFFE9EAF4),
    surfaceContainerHigh = Color(0xFFE1E3EF),
    surfaceContainerHighest = Color(0xFFD8DBE9),
    outline = Color(0xFF787D93),
    outlineVariant = Color(0xFFC9CDD9),
    inverseSurface = Color(0xFF252936),
    inverseOnSurface = Color(0xFFF2F3F9),
    inversePrimary = Color(0xFFC9BFFF),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    scrim = Color.Black,
)

/**
 * Semantic Material 3 [ColorScheme] for a [MistThemePreset].
 * [MistThemePreset.DYNAMIC_ALBUM] falls back cleanly to Midnight Mist whenever
 * [artworkSeedHex] is missing or unparseable.
 */
fun mistThemeScheme(
    preset: MistThemePreset,
    artworkSeedHex: String? = null,
    amoled: Boolean = false,
): ColorScheme = when (preset) {
    MistThemePreset.MIDNIGHT_MIST -> if (amoled) Md3SchemeBuilder.applyAmoledTheme(MidnightMistScheme) else MidnightMistScheme
    MistThemePreset.DYNAMIC_ALBUM -> {
        val base = if (isUsablePaletteHex(artworkSeedHex)) {
            val normalized = artworkSeedHex!!.trim().let { if (it.startsWith("#")) it else "#$it" }
            Md3SchemeBuilder.buildDarkScheme(normalized, amoled = amoled, useLegacyColors = true)
        } else {
            MidnightMistScheme
        }
        if (amoled) Md3SchemeBuilder.applyAmoledTheme(base) else base
    }
    MistThemePreset.FROST_NORDIC -> FrostNordicScheme
    MistThemePreset.CYBER_VAPOR -> CyberVaporScheme
    MistThemePreset.LIGHT_MIST -> LightMistScheme
}

/** Extra gradient, frosted-surface, and player-control tokens matching [preset]. */
fun mistThemeTokensFor(
    preset: MistThemePreset,
    artworkSeedHex: String? = null,
    scheme: ColorScheme = mistThemeScheme(preset, artworkSeedHex),
): MistThemeTokens = when (preset) {
    MistThemePreset.MIDNIGHT_MIST -> MistThemeTokens(
        preset = preset,
        isDark = true,
        gradientTop = Color(0xFF1A203A),
        gradientBottom = Color(0xFF090C16),
        frostedSurface = Color(0xCC161E34),
        frostedBorder = Color(0x2EB8A5FF),
        playerSurface = scheme.surface,
        playerForeground = scheme.onSurface,
        controlContainer = Color(0x26B8A5FF),
        controlContent = Color(0xFFECEEFF),
        progressActive = scheme.primary,
        progressTrack = Color(0x33ECEEFF),
        accentGlow = Color(0x66B8A5FF),
    )
    MistThemePreset.DYNAMIC_ALBUM -> {
        if (!isUsablePaletteHex(artworkSeedHex)) {
            mistThemeTokensFor(MistThemePreset.MIDNIGHT_MIST, scheme = scheme).copy(preset = preset)
        } else {
            MistThemeTokens(
                preset = preset,
                isDark = true,
                gradientTop = lerp(scheme.surfaceContainerLowest, scheme.primaryContainer, 0.72f),
                gradientBottom = scheme.surfaceContainerLowest,
                frostedSurface = scheme.surfaceContainerHigh.copy(alpha = 0.84f),
                frostedBorder = scheme.primary.copy(alpha = 0.28f),
                playerSurface = lerp(scheme.surfaceContainerLowest, scheme.primaryContainer, 0.24f),
                playerForeground = scheme.onSurface,
                controlContainer = scheme.primaryContainer.copy(alpha = 0.78f),
                controlContent = scheme.onPrimaryContainer,
                progressActive = scheme.primary,
                progressTrack = scheme.onSurface.copy(alpha = 0.22f),
                accentGlow = scheme.primary.copy(alpha = 0.42f),
            )
        }
    }
    MistThemePreset.FROST_NORDIC -> MistThemeTokens(
        preset = preset,
        isDark = false,
        gradientTop = Color(0xFFDCEBF4),
        gradientBottom = Color(0xFFF3F8FC),
        frostedSurface = Color(0xCCEAF3F8),
        frostedBorder = Color(0x332B6F85),
        playerSurface = scheme.surface,
        playerForeground = scheme.onSurface,
        controlContainer = Color(0xFFD2E4EE),
        controlContent = Color(0xFF10323F),
        progressActive = scheme.primary,
        progressTrack = Color(0x291B303E),
        accentGlow = Color(0x402B6F85),
    )
    MistThemePreset.CYBER_VAPOR -> MistThemeTokens(
        preset = preset,
        isDark = true,
        gradientTop = Color(0xFF0A1422),
        gradientBottom = Color(0xFF000000),
        frostedSurface = Color(0xD90B0E17),
        frostedBorder = Color(0x3800E5FF),
        playerSurface = Color(0xFF000000),
        playerForeground = scheme.onSurface,
        controlContainer = Color(0x2400E5FF),
        controlContent = Color(0xFFEAFBFF),
        progressActive = scheme.primary,
        progressTrack = Color(0x3300E5FF),
        accentGlow = Color(0x4D00E5FF),
    )
    MistThemePreset.LIGHT_MIST -> MistThemeTokens(
        preset = preset,
        isDark = false,
        gradientTop = Color(0xFFEEEAF9),
        gradientBottom = Color(0xFFF8F8FC),
        frostedSurface = Color(0xCCF5F6FA),
        frostedBorder = Color(0x2E6D5BD0),
        playerSurface = scheme.surface,
        playerForeground = scheme.onSurface,
        controlContainer = Color(0xFFE5E0FA),
        controlContent = Color(0xFF271E5C),
        progressActive = scheme.primary,
        progressTrack = Color(0x261E222E),
        accentGlow = Color(0x386D5BD0),
    )
}

/**
 * Smoothly crossfades Mist's token colors via [animateColorAsState] without
 * recreating the player or triggering root-level color scheme animation stalls.
 */
@Composable
fun rememberAnimatedMistThemeTokens(target: MistThemeTokens): MistThemeTokens {
    val context = LocalContext.current
    val reduceMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
    val spec = remember(reduceMotion) {
        if (reduceMotion) snap() else tween<Color>(durationMillis = 320, easing = FastOutSlowInEasing)
    }
    val gradientTop by animateColorAsState(target.gradientTop, spec, label = "mistGradientTop")
    val gradientBottom by animateColorAsState(target.gradientBottom, spec, label = "mistGradientBottom")
    val frostedSurface by animateColorAsState(target.frostedSurface, spec, label = "mistFrostedSurface")
    val frostedBorder by animateColorAsState(target.frostedBorder, spec, label = "mistFrostedBorder")
    val playerSurface by animateColorAsState(target.playerSurface, spec, label = "mistPlayerSurface")
    val playerForeground by animateColorAsState(target.playerForeground, spec, label = "mistPlayerForeground")
    val controlContainer by animateColorAsState(target.controlContainer, spec, label = "mistControlContainer")
    val controlContent by animateColorAsState(target.controlContent, spec, label = "mistControlContent")
    val progressActive by animateColorAsState(target.progressActive, spec, label = "mistProgressActive")
    val progressTrack by animateColorAsState(target.progressTrack, spec, label = "mistProgressTrack")
    val accentGlow by animateColorAsState(target.accentGlow, spec, label = "mistAccentGlow")

    return MistThemeTokens(
        preset = target.preset,
        isDark = target.isDark,
        gradientTop = gradientTop,
        gradientBottom = gradientBottom,
        frostedSurface = frostedSurface,
        frostedBorder = frostedBorder,
        playerSurface = playerSurface,
        playerForeground = playerForeground,
        controlContainer = controlContainer,
        controlContent = controlContent,
        progressActive = progressActive,
        progressTrack = progressTrack,
        accentGlow = accentGlow,
    )
}
