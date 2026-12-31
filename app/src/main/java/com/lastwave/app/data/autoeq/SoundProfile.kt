package com.lastwave.app.data.autoeq

import com.lastwave.app.data.local.EQ_BAND_FREQS_HZ
import com.lastwave.app.data.local.EQ_MAX_GAIN_DB
import com.lastwave.app.data.local.EqPreset
import com.lastwave.app.data.local.EqualizerPresets
import com.lastwave.app.data.local.EqualizerSettings
import com.lastwave.app.playback.LOUDNESS_PREAMP_MAX_DB
import com.lastwave.app.playback.LoudnessSettings
import java.util.UUID
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class OutputDevice(val key: String, val label: String) {
    val type get() = key.substringBefore(':')
}

@Serializable
data class SoundProfile(
    val id: String,
    val name: String,
    val device: OutputDevice? = null,
    val correction: AutoEqState = AutoEqState(),
    val peqEnabled: Boolean = false,
    val graphic: EqPreset = EqualizerPresets.FLAT,
    val graphicEnabled: Boolean = false,
    val tone: Tone = Tone(),
    val loudness: LoudnessSettings = LoudnessSettings(),
    val volumeLimit: Float? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    val version: Int = 1,
) {
    fun graphicSettings(presets: List<EqPreset>) =
        EqualizerSettings(graphicEnabled, graphic.name, graphic.gainsDb, presets)

    fun filters(): List<PeqFilter> = buildList {
        if (peqEnabled) addAll(correction.settings.filters)
        if (graphicEnabled) graphic.gainsDb.forEachIndexed { index, gain ->
            if (gain != 0f) add(PeqFilter(PeqFilterType.PEAKING, EQ_BAND_FREQS_HZ[index].toDouble(), gain.toDouble(), sqrt(2.0)))
        }
        if (tone.bass != 0.0) add(PeqFilter(PeqFilterType.LOW_SHELF, 105.0, tone.bass))
        if (tone.vocal != 0.0) add(PeqFilter(PeqFilterType.PEAKING, 1800.0, tone.vocal, 0.9))
        if (tone.treble != 0.0) add(PeqFilter(PeqFilterType.HIGH_SHELF, 7500.0, tone.treble))
    }

    /** Never allow a manual preamp to consume the headroom required by the entire cascade. */
    fun render(rate: Double): PeqSettings {
        val filters = filters().filter { it.enabled && it.frequencyHz < rate * 0.49 }
        val safe = PeqMath.safePreamp(filters, rate)
        val requested = if (peqEnabled) correction.settings.preampDb else 0.0
        return PeqSettings(minOf(requested, safe), filters)
    }

    fun valid(rate: Double): Boolean {
        val entry = correction.entry
        return version == 1 && name.isNotBlank() && name.length <= 80 &&
            graphic.name.length <= 80 && graphic.gainsDb.size == EQ_BAND_FREQS_HZ.size &&
            graphic.gainsDb.all { it in -EQ_MAX_GAIN_DB..EQ_MAX_GAIN_DB } &&
            (volumeLimit == null || volumeLimit in 0f..1f) &&
            loudness.preampDb in -LOUDNESS_PREAMP_MAX_DB..LOUDNESS_PREAMP_MAX_DB &&
            listOf(tone.bass, tone.treble, tone.vocal, correction.bassDb).all { it in -12.0..12.0 } &&
            correction.tiltDbPerOctave in -1.5..1.5 && correction.targetId.length <= 80 &&
            correction.settings.valid(rate) && correction.base?.valid(PeqMath.DEFAULT_SAMPLE_RATE) != false &&
            (entry == null || (entry.name.isNotBlank() && entry.name.length <= 256 &&
                entry.source.length <= 128 && (entry.rig?.length ?: 0) <= 128 &&
                entry.validPath()))
    }

    companion object {
        fun newId() = UUID.randomUUID().toString()
    }
}

/** User tone controls are separate from the lab's measured correction. */
@Serializable
data class Tone(val bass: Double = 0.0, val treble: Double = 0.0, val vocal: Double = 0.0) {
    fun matchingPreset(): TonePreset? = TonePreset.entries.firstOrNull { it.tone == this }
    fun presetLabel(): String = matchingPreset()?.label ?: "Custom"
}

enum class TonePreset(val label: String, val tone: Tone) {
    BALANCED("Balanced", Tone()),
    DEEP_BASS("Deep Bass", Tone(bass = 5.0, treble = 0.5, vocal = 0.0)),
    VOCAL("Vocal", Tone(bass = -1.0, treble = 1.0, vocal = 3.5)),
    WARM("Warm", Tone(bass = 2.5, treble = -2.0, vocal = 0.5)),
    BRIGHT("Bright", Tone(bass = -0.5, treble = 3.5, vocal = 0.5)),
    ACOUSTIC("Acoustic", Tone(bass = 1.5, treble = 2.0, vocal = 1.5)),
}

@Serializable
data class ProfileLibrary(
    val profiles: List<SoundProfile>,
    val defaultId: String,
    val deviceDefaults: Map<String, String> = emptyMap(),
    val graphicPresets: List<EqPreset> = emptyList(),
    val automatic: Boolean = true,
    val version: Int = 1,
) {
    fun resolve(device: OutputDevice?, override: String?): SoundProfile {
        val assigned = if (automatic) deviceDefaults[device?.key] else null
        return profiles.find { it.id == override }
            ?: profiles.find { it.id == assigned && it.device?.key == device?.key }
            ?: profiles.first { it.id == defaultId }
    }

    fun assign(id: String, device: OutputDevice?): ProfileLibrary {
        if (profiles.none { it.id == id }) return this
        val map = deviceDefaults.filterValues { it != id }.toMutableMap()
        if (device != null) map[device.key] = id
        return copy(
            profiles = profiles.map { if (it.id == id) it.copy(device = device, updatedAt = System.currentTimeMillis()) else it },
            deviceDefaults = map,
        )
    }

    fun delete(id: String): ProfileLibrary {
        val keep = profiles.filterNot { it.id == id }
        if (keep.isEmpty()) return this
        return copy(
            profiles = keep,
            defaultId = if (id == defaultId) keep.first().id else defaultId,
            deviceDefaults = deviceDefaults.filterValues { it != id },
        )
    }

    companion object {
        fun migrate(
            state: AutoEqState,
            enabled: Boolean,
            automatic: Boolean,
            devices: Map<String, AutoEqState>,
            labels: Map<String, String>,
            eq: EqualizerSettings,
            loudness: LoudnessSettings,
        ): ProfileLibrary {
            val main = SoundProfile(
                "default", "Default", correction = state, peqEnabled = enabled,
                graphic = EqPreset(eq.presetName, eq.gainsDb), graphicEnabled = eq.enabled, loudness = loudness,
            )
            val saved = devices.map { (key, value) ->
                val device = OutputDevice(key, labels[key] ?: key.substringAfter(':'))
                main.copy(id = SoundProfile.newId(), name = (value.entry?.name ?: device.label).take(80),
                    device = device, correction = value)
            }
            return ProfileLibrary(listOf(main) + saved, main.id, saved.associate { it.device!!.key to it.id }, eq.userPresets, automatic)
        }
    }
}

internal val profileJson = Json { encodeDefaults = true }

object ProfileExchange {
    const val MAX_CHARS = 65536
    private val address = Regex("""(?i)(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}""")

    fun export(profile: SoundProfile): String =
        address.replace(profileJson.encodeToString(profile.copy(device = null, id = "")), "[private]")

    fun parse(text: String, rate: Double): SoundProfile? {
        if (text.length > MAX_CHARS) return null
        return runCatching {
            val raw = text.trim().removePrefix("\uFEFF")
            val profile = if (raw.startsWith("{")) {
                val fields = profileJson.parseToJsonElement(raw) as kotlinx.serialization.json.JsonObject
                require("version" in fields && "correction" in fields)
                profileJson.decodeFromString<SoundProfile>(raw)
            } else {
                val settings = requireNotNull(ParametricEqText.parse(raw, strict = true))
                SoundProfile("", "Imported EQ", correction = AutoEqState(settings = settings, isCustom = true), peqEnabled = true)
            }
            require(profile.valid(rate) && profile.render(rate).preampDb >= -40.0)
            profile.copy(id = SoundProfile.newId(), device = null, updatedAt = System.currentTimeMillis())
        }.getOrNull()
    }
}

/** Match mean power for equal energy per octave, attenuating only the louder side. */
internal fun matchLevels(a: PeqSettings, b: PeqSettings, rate: Double): Pair<PeqSettings, PeqSettings> {
    fun level(eq: PeqSettings): Double {
        val powers = PeqMath.LOG_GRID.filter { it < rate * 0.49 }.map { 10.0.pow(PeqMath.responseDb(eq, it, rate) / 10) }
        return 10 * log10(powers.average())
    }
    val difference = level(a) - level(b)
    return a.copy(preampDb = a.preampDb - maxOf(0.0, difference)) to
        b.copy(preampDb = b.preampDb + minOf(0.0, difference))
}
