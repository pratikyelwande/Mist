package com.lastwave.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.google.common.truth.Truth.assertThat
import com.lastwave.app.data.local.AccentMode
import com.lastwave.app.data.local.MistThemePreset
import com.lastwave.app.data.local.ThemeMode
import com.lastwave.app.data.local.ThemePreferences
import com.lastwave.app.data.repository.ArtworkAccent
import com.lastwave.app.data.repository.artworkPaletteCache
import com.lastwave.app.data.repository.shouldApplyPaletteResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class MistThemeTest {

    private class MemoryDataStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
        override val data = MutableStateFlow(initial)
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val updated = transform(data.value)
            data.value = updated
            return updated
        }
    }

    @Test
    fun mistThemePreferences_defaultsToMidnightMist_andFallsBackForUnknownValues() {
        assertThat(MistThemePreset.fromStorage(null)).isEqualTo(MistThemePreset.MIDNIGHT_MIST)
        assertThat(MistThemePreset.fromStorage("unknown_theme")).isEqualTo(MistThemePreset.MIDNIGHT_MIST)
        MistThemePreset.entries.forEach { preset ->
            assertThat(MistThemePreset.fromStorage(preset.storageValue)).isEqualTo(preset)
        }
    }

    @Test
    fun setMistTheme_persistsAcrossInstances_andPreservesExistingPreferences() = runTest {
        val store = MemoryDataStore()
        val prefs = ThemePreferences(store)
        prefs.setThemeMode(ThemeMode.LIGHT)
        prefs.setAmoled(true)
        prefs.setLiquidGlass(true)
        prefs.setManualAccent("#2196C6", "#2196C6")

        assertThat(prefs.prefs.first().mistThemeConfigured).isFalse()
        assertThat(prefs.prefs.first().mistTheme).isEqualTo(MistThemePreset.DYNAMIC_ALBUM)

        MistThemePreset.entries.forEach { preset ->
            prefs.setMistTheme(preset)
            val reloaded = ThemePreferences(store).prefs.first()
            assertThat(reloaded.mistTheme).isEqualTo(preset)
            assertThat(reloaded.mistThemeConfigured).isTrue()
            assertThat(reloaded.themeMode).isEqualTo(ThemeMode.LIGHT)
            assertThat(reloaded.amoled).isTrue()
            assertThat(reloaded.liquidGlass).isTrue()
            assertThat(reloaded.accentMode).isEqualTo(AccentMode.MANUAL)
            assertThat(reloaded.accentColor).isEqualTo("#2196C6")
        }
    }

    @Test
    fun allPresets_meetMinimumTextContrast() {
        val seeds = mapOf(
            MistThemePreset.MIDNIGHT_MIST to null,
            MistThemePreset.DYNAMIC_ALBUM to "#2962FF",
            MistThemePreset.FROST_NORDIC to null,
            MistThemePreset.CYBER_VAPOR to null,
            MistThemePreset.LIGHT_MIST to null,
        )
        seeds.forEach { (preset, seed) ->
            val scheme = mistThemeScheme(preset, artworkSeedHex = seed)
            assertThat(Md3SchemeBuilder.contrast(scheme.primary, scheme.onPrimary)).isAtLeast(4.5)
            assertThat(Md3SchemeBuilder.contrast(scheme.primaryContainer, scheme.onPrimaryContainer)).isAtLeast(4.5)
            assertThat(Md3SchemeBuilder.contrast(scheme.background, scheme.onBackground)).isAtLeast(4.5)
            assertThat(Md3SchemeBuilder.contrast(scheme.surface, scheme.onSurface)).isAtLeast(4.5)
        }
    }

    @Test
    fun dynamicAlbum_tintsSurfacesFromSongThumbnailSeed_andKeepsContrast() {
        val gold = mistThemeScheme(MistThemePreset.DYNAMIC_ALBUM, artworkSeedHex = "#C99A2E")
        val blue = mistThemeScheme(MistThemePreset.DYNAMIC_ALBUM, artworkSeedHex = "#2962FF")
        assertThat(gold.background).isNotEqualTo(blue.background)
        assertThat(gold.surfaceContainerHigh).isNotEqualTo(blue.surfaceContainerHigh)
        listOf(gold, blue).forEach { scheme ->
            assertThat(Md3SchemeBuilder.contrast(scheme.primary, scheme.onPrimary)).isAtLeast(4.5)
            assertThat(Md3SchemeBuilder.contrast(scheme.primaryContainer, scheme.onPrimaryContainer)).isAtLeast(4.5)
            assertThat(Md3SchemeBuilder.contrast(scheme.background, scheme.onBackground)).isAtLeast(4.5)
            assertThat(Md3SchemeBuilder.contrast(scheme.surface, scheme.onSurface)).isAtLeast(4.5)
        }
    }

    @Test
    fun dynamicAlbum_fallsBackToMidnightMist_forMissingOrInvalidArt() {
        val midnight = mistThemeScheme(MistThemePreset.MIDNIGHT_MIST)
        for (badSeed in listOf(null, "", "   ", "not-a-hex", "#12")) {
            val dynamic = mistThemeScheme(MistThemePreset.DYNAMIC_ALBUM, artworkSeedHex = badSeed)
            assertThat(dynamic.primary).isEqualTo(midnight.primary)
            assertThat(dynamic.background).isEqualTo(midnight.background)
            val tokens = mistThemeTokensFor(MistThemePreset.DYNAMIC_ALBUM, artworkSeedHex = badSeed, scheme = dynamic)
            assertThat(tokens.progressActive).isEqualTo(midnight.primary)
            assertThat(tokens.preset).isEqualTo(MistThemePreset.DYNAMIC_ALBUM)
        }
    }

    @Test
    fun presetVisualPolarity_matchesDesignSpec() {
        val cyber = mistThemeScheme(MistThemePreset.CYBER_VAPOR)
        assertThat(cyber.background).isEqualTo(Color.Black)
        assertThat(cyber.surface).isEqualTo(Color.Black)
        assertThat(MistThemePreset.CYBER_VAPOR.isDark).isTrue()

        val frost = mistThemeScheme(MistThemePreset.FROST_NORDIC)
        assertThat(MistThemePreset.FROST_NORDIC.isDark).isFalse()
        assertThat(frost.background.luminance()).isGreaterThan(0.75f)
        assertThat(frost.onBackground.luminance()).isLessThan(0.15f)

        val light = mistThemeScheme(MistThemePreset.LIGHT_MIST)
        assertThat(MistThemePreset.LIGHT_MIST.isDark).isFalse()
        assertThat(light.background.luminance()).isGreaterThan(0.85f)
        assertThat(light.onBackground.luminance()).isLessThan(0.15f)
    }

    @Test
    fun paletteCoordinator_rejectsStaleOrMismatchedResults() {
        assertThat(
            shouldApplyPaletteResult(requestId = 2, latestRequestId = 2, resultUrl = "https://art/b", activeUrl = "https://art/b"),
        ).isTrue()
        assertThat(
            shouldApplyPaletteResult(requestId = 1, latestRequestId = 2, resultUrl = "https://art/a", activeUrl = "https://art/b"),
        ).isFalse()
        assertThat(
            shouldApplyPaletteResult(requestId = 2, latestRequestId = 2, resultUrl = "https://art/a", activeUrl = "https://art/b"),
        ).isFalse()
        assertThat(
            shouldApplyPaletteResult(requestId = 2, latestRequestId = 2, resultUrl = "https://art/b", activeUrl = null),
        ).isFalse()
    }

    @Test
    fun paletteCache_storesAndRetrievesByArtworkKey() {
        artworkPaletteCache.evictAll()
        val a = ArtworkAccent("#1E3A8A")
        val b = ArtworkAccent("#D81B60")
        artworkPaletteCache.put("https://art/1", a)
        artworkPaletteCache.put("https://art/2", b)

        assertThat(artworkPaletteCache.get("https://art/1")).isEqualTo(a)
        assertThat(artworkPaletteCache.get("https://art/2")).isEqualTo(b)
        assertThat(artworkPaletteCache.get("https://art/missing")).isNull()
        artworkPaletteCache.evictAll()
    }
}
