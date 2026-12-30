package com.lastwave.app.data.local

import com.lastwave.app.data.autoeq.AutoEqController
import kotlinx.coroutines.flow.filterNotNull
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ln

/** The 15 standard ISO 2/3-octave center frequencies (Hz) the equalizer's
 *  band sliders map onto. Low end is bass body, mid range carries vocals,
 *  the top end is air and sparkle. */
val EQ_BAND_FREQS_HZ = intArrayOf(25, 40, 63, 100, 160, 250, 400, 630, 1000, 1600, 2500, 4000, 6300, 10000, 16000)
const val EQ_MAX_GAIN_DB = 12f

/** Compact frequency label under each band slider ("63", "1K", "16K"...). */
fun eqBandLabel(hz: Int): String = when {
    hz < 1000 -> "$hz"
    hz % 1000 == 0 -> "${hz / 1000}K"
    else -> "${hz / 1000}.${hz % 1000 / 100}K"
}

@kotlinx.serialization.Serializable
data class EqPreset(
    val name: String,
    /** Gain in dB per band, same order as [EQ_BAND_FREQS_HZ]. */
    val gainsDb: List<Float>,
)

/** Graphic curves use the same gain range in preferences, native DSP and AudioFX. */
object EqualizerPresets {
    const val CUSTOM_NAME = "Custom"

    val FLAT = EqPreset("Default", List(EQ_BAND_FREQS_HZ.size) { 0f })
    /**
     * Crystal-open audiophile reference curve for Studio Master Clarity.
     * Tight, controlled sub-bass depth, a deliberate low-mid dip that
     * removes congestion and mud, natural vocal body, strong presence lift
     * and a tall silky air shelf — the "window opened" spacious sound.
     */
    val STUDIO_MASTER = EqPreset(
        "Studio Master",
        listOf(
            2.6f, 2.8f, 2.2f, 0.6f, -1.8f,
            -2.6f, -1.2f, 0.0f, 1.2f, 2.4f,
            3.6f, 4.0f, 4.2f, 4.5f, 4.8f,
        ),
    )

    // The reference's ten octave bands are sampled in log-frequency space,
    // rather than assigning them to the first ten of our fifteen faders.
    // Provenance and original curves: docs/sonara-eq-reference.md.
    private val referenceFrequencies = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

    private fun referenceCurve(name: String, gains: List<Float>): EqPreset = EqPreset(
        name,
        EQ_BAND_FREQS_HZ.map { hz ->
            when {
                hz <= referenceFrequencies.first() -> gains.first()
                hz >= referenceFrequencies.last() -> gains.last()
                else -> {
                    val upper = referenceFrequencies.indexOfFirst { it >= hz }
                    val lower = upper - 1
                    val fraction = ln(hz.toDouble() / referenceFrequencies[lower]) /
                        ln(referenceFrequencies[upper].toDouble() / referenceFrequencies[lower])
                    (gains[lower] + (gains[upper] - gains[lower]) * fraction).toFloat()
                }
            }
        },
    )

    val SUB_BASS = referenceCurve("Sub Bass", listOf(9.4f, 8.5f, 4.5f, 1.5f, 0f, 0f, 0f, 0f, 0f, 0f))
    val BASS_HEAVY = referenceCurve("Bass Heavy", listOf(7f, 6f, 5f, 3f, 1f, 0f, -1f, -1f, 0f, 0f))
    val HARDSTYLE = referenceCurve("Hardstyle", listOf(6.6f, 12f, 0.6f, -12f, 0.3f, 6.5f, -1.1f, -4.5f, -7.7f, -10f))
    val BASS_PRESETS: List<EqPreset> = listOf(SUB_BASS, BASS_HEAVY, HARDSTYLE)

    val ALL: List<EqPreset> = listOf(
        FLAT,
        STUDIO_MASTER,
        *BASS_PRESETS.toTypedArray(),
        EqPreset("Acoustic", listOf(3.0f, 2.5f, 2.0f, 1.5f, 0.5f, 1.0f, 1.5f, 2.0f, 2.0f, 1.5f, 1.0f, 1.0f, 1.0f, 1.5f, 1.5f)),
        EqPreset("Vocal Clarity", listOf(-1.5f, -1.0f, -0.5f, 0f, 0.5f, 1.0f, 2.0f, 3.0f, 3.5f, 3.0f, 2.5f, 2.0f, 1.5f, 1.5f, 1.0f)),
        EqPreset("Classical", listOf(3.0f, 2.5f, 2.0f, 1.5f, 0.5f, 0f, 0f, 0f, 0.5f, 1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 3.0f)),
        EqPreset("Jazz", listOf(2.5f, 2.0f, 1.5f, 1.0f, 0f, -0.5f, 0f, 0.5f, 1.0f, 1.5f, 2.0f, 2.0f, 2.5f, 2.5f, 2.5f)),
        EqPreset("Rock", listOf(4.0f, 3.5f, 3.0f, 1.5f, 0f, -1.0f, -1.0f, -0.5f, 0.5f, 1.5f, 2.5f, 3.0f, 3.5f, 4.0f, 4.0f)),
        EqPreset("Pop", listOf(-1.0f, -0.5f, 0.0f, 1.0f, 1.5f, 2.0f, 2.0f, 1.5f, 1.0f, 0.5f, 0.5f, 1.0f, 1.5f, 2.0f, 2.5f)),
        EqPreset("Treble Air", listOf(0f, 0f, 0f, -0.5f, -0.5f, -0.5f, 0f, 0.5f, 1.0f, 1.5f, 2.0f, 3.0f, 3.5f, 4.5f, 5.0f)),
        EqPreset("Deep Bass Clean", listOf(5.0f, 4.5f, 3.5f, 2.5f, 1.0f, 0f, -0.5f, -0.5f, 0f, 0f, 0f, 0f, 0.5f, 0.5f, 0.5f)),
        EqPreset("Electronic", listOf(4.5f, 4.0f, 3.0f, 2.0f, 0.5f, -0.5f, 0f, 1.0f, 2.0f, 2.5f, 2.5f, 2.5f, 3.0f, 3.5f, 4.0f)),
        EqPreset("R&B", listOf(5.0f, 4.5f, 3.5f, 2.0f, 1.0f, -0.5f, -1.0f, -0.5f, 0.5f, 1.5f, 2.0f, 2.5f, 3.0f, 3.0f, 3.0f)),
    )

    fun byName(name: String): EqPreset? = ALL.firstOrNull { it.name.equals(name, ignoreCase = true) }
}

data class EqualizerSettings(
    val enabled: Boolean = false,
    val presetName: String = EqualizerPresets.FLAT.name,
    /** Per-band gain in dB, index-aligned with [EQ_BAND_FREQS_HZ]. */
    val gainsDb: List<Float> = EqualizerPresets.FLAT.gainsDb,
    /** The listener's own named presets (at most [MAX_USER_EQ_PRESETS]), shared by every output. */
    val userPresets: List<EqPreset> = emptyList(),
) {
    fun isUserPreset(name: String): Boolean = userPresets.any { it.name.equals(name, ignoreCase = true) }
}

const val MAX_USER_EQ_PRESETS = 20
const val MAX_EQ_PRESET_NAME_LENGTH = 30

/** Why a preset name was refused, or null when it can be used. */
fun eqPresetNameProblem(name: String, settings: EqualizerSettings, renaming: String? = null): String? {
    val clean = cleanEqPresetName(name)
    return when {
        clean.isEmpty() -> "Enter a name"
        clean.length > MAX_EQ_PRESET_NAME_LENGTH -> "Keep it under $MAX_EQ_PRESET_NAME_LENGTH characters"
        clean.equals(EqualizerPresets.CUSTOM_NAME, ignoreCase = true) ||
            EqualizerPresets.byName(clean) != null -> "That name belongs to a built-in preset"
        settings.userPresets.any {
            it.name.equals(clean, ignoreCase = true) && !it.name.equals(renaming, ignoreCase = true)
        } -> "You already have a preset with that name"
        else -> null
    }
}

/** Names are stored one per line, tab-separated from their gains. */
fun cleanEqPresetName(name: String): String = name.replace(Regex("[\\t\\r\\n]"), " ").trim()

/** The next free "Custom N" name, for the save dialog's suggestion. */
fun nextEqPresetName(settings: EqualizerSettings): String =
    generateSequence(1) { it + 1 }
        .map { "Custom $it" }
        .first { candidate -> !settings.isUserPreset(candidate) }

private object LegacyEqKeys {
    val ENABLED = booleanPreferencesKey("lw_eq_enabled")
    val PRESET_NAME = stringPreferencesKey("lw_eq_preset")
    val GAINS_DB = stringPreferencesKey("lw_eq_gains")
    /** "name\tg1,g2,...\n" per user preset, in the order they were created. */
    val USER_PRESETS = stringPreferencesKey("lw_eq_user_presets")
}

internal fun legacyEqualizer(p: Preferences): EqualizerSettings {
    val storedGains = decodeGains(p.readSafely(LegacyEqKeys.GAINS_DB))
    val userPresets = decodeUserPresets(p.readSafely(LegacyEqKeys.USER_PRESETS))
    // The stored name is trusted as-is: every writer of GAINS_DB also
    // updates PRESET_NAME (Custom on manual band edits), so the pair can't
    // drift apart. Unknown names fall back to Default.
    val resolvedName = p.readSafely(LegacyEqKeys.PRESET_NAME)
        ?.let { name ->
            val known = name == EqualizerPresets.CUSTOM_NAME ||
                EqualizerPresets.byName(name) != null ||
                userPresets.any { it.name == name }
            if (known) name else null
        }
        ?: EqualizerPresets.FLAT.name
    val gains = storedGains
        ?: EqualizerPresets.byName(resolvedName)?.gainsDb
        ?: userPresets.firstOrNull { it.name == resolvedName }?.gainsDb
        ?: EqualizerPresets.FLAT.gainsDb
    return EqualizerSettings(
        enabled = p.readSafely(LegacyEqKeys.ENABLED) ?: false,
        presetName = resolvedName,
        gainsDb = gains,
        userPresets = userPresets,
    )
}

private fun decodeGains(raw: String?): List<Float>? =
    raw?.split(',')?.mapNotNull(String::toFloatOrNull)
        ?.takeIf { it.size == EQ_BAND_FREQS_HZ.size }
        ?.map { gain -> if (gain.isFinite()) gain.coerceIn(-EQ_MAX_GAIN_DB, EQ_MAX_GAIN_DB) else 0f }

/** Malformed lines are skipped, never allowed to drop the rest. */
private fun decodeUserPresets(raw: String?): List<EqPreset> =
    raw.orEmpty().lineSequence()
        .mapNotNull { line ->
            val name = line.substringBefore('\t', missingDelimiterValue = "").trim()
            val gains = decodeGains(line.substringAfter('\t', missingDelimiterValue = ""))
            if (name.isEmpty() || gains == null) null else EqPreset(name, gains)
        }
        .distinctBy { it.name.lowercase() }
        .take(MAX_USER_EQ_PRESETS)
        .toList()

/** The graphic sheet edits the same profile as the studio. Named curves are shared templates. */
@Singleton
class EqualizerPreferences @Inject constructor(private val controller: AutoEqController) {
    val settings: Flow<EqualizerSettings> = controller.studio.filterNotNull().map {
        it.profile.graphicSettings(it.library.graphicPresets)
    }

    private suspend fun change(transform: (EqualizerSettings) -> EqualizerSettings) {
        val id = controller.studio.value?.profile?.id ?: return
        controller.editLibrary { library ->
            val profile = library.profiles.find { it.id == id } ?: return@editLibrary library
            val before = profile.graphicSettings(library.graphicPresets)
            val after = transform(before)
            if (before == after) return@editLibrary library
            val next = profile.copy(
                graphicEnabled = after.enabled,
                graphic = EqPreset(after.presetName, after.gainsDb),
                peqEnabled = profile.peqEnabled && (!after.enabled || before.enabled),
                updatedAt = System.currentTimeMillis(),
            )
            library.copy(profiles = library.profiles.map { if (it.id == id) next else it }, graphicPresets = after.userPresets)
        }
        controller.previewGraphic(null)
    }

    suspend fun setEnabled(enabled: Boolean) = change { it.copy(enabled = enabled) }

    suspend fun applyPreset(preset: EqPreset) = change {
        it.copy(enabled = true, presetName = preset.name, gainsDb = preset.gainsDb)
    }

    fun preview(gains: List<Float>?) = controller.previewGraphic(gains?.let { EqPreset(EqualizerPresets.CUSTOM_NAME, it) })

    suspend fun setBandGain(bandIndex: Int, gainDb: Float) = change { current ->
        if (bandIndex !in EQ_BAND_FREQS_HZ.indices || !gainDb.isFinite()) return@change current
        val gains = current.gainsDb.toMutableList()
        gains[bandIndex] = gainDb.coerceIn(-EQ_MAX_GAIN_DB, EQ_MAX_GAIN_DB)
        val name = current.presetName.takeIf(current::isUserPreset) ?: EqualizerPresets.CUSTOM_NAME
        current.copy(gainsDb = gains, presetName = name, userPresets = current.userPresets.map {
            if (it.name == name) it.copy(gainsDb = gains) else it
        })
    }

    suspend fun saveUserPreset(name: String) = change { current ->
        val clean = cleanEqPresetName(name)
        if (current.userPresets.size >= MAX_USER_EQ_PRESETS || eqPresetNameProblem(clean, current) != null) current
        else current.copy(presetName = clean, userPresets = current.userPresets + EqPreset(clean, current.gainsDb))
    }

    suspend fun renameUserPreset(oldName: String, newName: String) = change { current ->
        val clean = cleanEqPresetName(newName)
        if (eqPresetNameProblem(clean, current, oldName) != null || !current.isUserPreset(oldName)) current
        else current.copy(
            presetName = if (current.presetName == oldName) clean else current.presetName,
            userPresets = current.userPresets.map { if (it.name == oldName) it.copy(name = clean) else it },
        )
    }

    suspend fun deleteUserPreset(name: String) = change { current ->
        current.copy(
            presetName = if (current.presetName == name) EqualizerPresets.CUSTOM_NAME else current.presetName,
            userPresets = current.userPresets.filterNot { it.name == name },
        )
    }
}
