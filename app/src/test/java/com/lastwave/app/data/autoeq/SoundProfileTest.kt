package com.lastwave.app.data.autoeq

import com.google.common.truth.Truth.assertThat
import com.lastwave.app.data.local.EqualizerPresets
import com.lastwave.app.data.local.EqualizerSettings
import com.lastwave.app.playback.LoudnessMode
import com.lastwave.app.playback.LoudnessSettings
import kotlinx.serialization.encodeToString
import org.junit.Test

class SoundProfileTest {
    private val output = OutputDevice("bt:01:23:45:67:89:AB", "Car")
    private val filter = PeqFilter(frequencyHz = 1000.0, gainDb = 4.0, q = 20.0)
    private val profile = SoundProfile(
        "p", "Night", output, AutoEqState(settings = PeqSettings(-5.0, listOf(filter))),
        peqEnabled = true, loudness = LoudnessSettings(LoudnessMode.TRACK, -2f), volumeLimit = .45f,
    )

    @Test fun localRoundTripAndPrivateExport() {
        assertThat(profileJson.decodeFromString<SoundProfile>(profileJson.encodeToString(profile))).isEqualTo(profile)
        val text = ProfileExchange.export(profile)
        assertThat(text).doesNotContain("01:23")
        val copy = ProfileExchange.parse(text, 48000.0)!!
        assertThat(copy.id).isNotEqualTo(profile.id)
        assertThat(copy.copy(id = profile.id, updatedAt = profile.updatedAt)).isEqualTo(profile.copy(device = null))
        assertThat(ProfileExchange.parse(ProfileExchange.export(profile.copy(version = 2)), 48000.0)).isNull()
        assertThat(ProfileExchange.parse(ProfileExchange.export(profile.copy(volumeLimit = 2f)), 48000.0)).isNull()
    }

    @Test fun migrateKeepsDisabledCorrectionGraphicLibraryAndDeviceDefaults() {
        val eq = EqualizerSettings(true, "Mine", EqualizerPresets.SUB_BASS.gainsDb, listOf(EqualizerPresets.SUB_BASS.copy(name = "Mine")))
        val library = ProfileLibrary.migrate(AutoEqState(), false, true, mapOf("wired" to profile.correction),
            mapOf("wired" to "Jack"), eq, profile.loudness)
        val saved = library.resolve(OutputDevice("wired", "Plug"), null)
        assertThat(saved.correction).isEqualTo(profile.correction)
        assertThat(saved.peqEnabled).isFalse()
        assertThat(saved.graphicSettings(library.graphicPresets)).isEqualTo(eq)
        assertThat(saved.loudness).isEqualTo(profile.loudness)
        assertThat(library.resolve(null, null).id).isEqualTo(library.defaultId)
        assertThat(library.resolve(output, saved.id)).isEqualTo(saved)
        assertThat(library.copy(automatic = false).resolve(saved.device, null).id).isEqualTo(library.defaultId)
        assertThat(library.delete(saved.id).deviceDefaults).isEmpty()
    }

    @Test fun explicitAssignmentAndReassignmentOnlyChangeOneDefault() {
        val first = profile.copy(id = "a")
        val library = ProfileLibrary(listOf(first, profile), first.id).assign(first.id, output).assign(profile.id, output)
        assertThat(library.resolve(output, null).id).isEqualTo(profile.id)
        assertThat(library.assign(profile.id, null).resolve(output, null).id).isEqualTo(first.id)
        assertThat(library.resolve(null, "deleted").id).isEqualTo(first.id)
    }

    @Test fun validatesWholeImportIncludingNyquistAndDisabledFilters() {
        val valid = "Filter 1: OFF PK Fc 16000 Hz Gain 4 dB Q 1"
        fun parse(text: String) = ProfileExchange.parse(text, 48000.0)
        assertThat(parse(valid)!!.correction.settings.filters.single().enabled).isFalse()
        assertThat(ProfileExchange.parse(valid, 32000.0)).isNull()
        for (bad in listOf("garbage", "Filter 2: ON X Fc 30 Hz", "Preamp: NaN dB", "Preamp: 40 dB",
            valid.replace("Q 1", "Q 0"), valid.replace("4 dB", "90 dB"), valid + " x", List(20) { valid }.joinToString("\n"))) {
            assertThat(parse("$valid\n$bad")).isNull()
        }
    }

    @Test fun importedMeasurementMustReferenceTheNamedFolderInsideResults() {
        fun parsed(path: String): SoundProfile? {
            val entry = AutoEqEntry("Buds 2", "Lab", encodedPath = path)
            return ProfileExchange.parse(ProfileExchange.export(profile.copy(
                correction = profile.correction.copy(entry = entry),
            )), 48000.0)
        }
        assertThat(parsed("Lab/in-ear/Buds%202")).isNotNull()
        assertThat(parsed("Lab/in-ear/Buds%203")).isNull()
        assertThat(parsed("Lab/%2e%2e/Buds%202")).isNull()
    }

    @Test fun combinedHeadroomIncludesGraphicBandsAndHighQPeaks() {
        val combined = profile.copy(graphicEnabled = true, graphic = EqualizerPresets.FLAT.copy(
            gainsDb = List(15) { if (it == 8) 6f else 0f },
        )).render(48000.0)
        assertThat(combined.preampDb).isWithin(.11).of(-10.0)
        assertThat(PeqMath.responseDb(combined, 1000.0)).isAtMost(0.00001)
        assertThat(profile.copy(tone = Tone(treble = 4.0)).render(12000.0).filters).containsExactly(filter)
    }

    @Test fun previewDoesNotRaiseEitherLevel() {
        val (a, b) = matchLevels(PeqSettings(), PeqSettings(-6.0), 48000.0)
        assertThat(a.preampDb).isWithin(.0001).of(-6.0)
        assertThat(b.preampDb).isWithin(.0001).of(-6.0)
    }

    @Test fun tonePresetsMatchAndMidrangeMapsTo1800HzFilter() {
        for (preset in TonePreset.entries) {
            assertThat(preset.tone.matchingPreset()).isEqualTo(preset)
            assertThat(preset.tone.presetLabel()).isEqualTo(preset.label)
        }
        val custom = Tone(bass = 1.0, treble = -1.0, vocal = 2.0)
        assertThat(custom.matchingPreset()).isNull()
        assertThat(custom.presetLabel()).isEqualTo("Custom")

        val filters = SoundProfile("t", "Vocal", tone = Tone(vocal = 3.5)).filters()
        val mid = filters.single()
        assertThat(mid.type).isEqualTo(PeqFilterType.PEAKING)
        assertThat(mid.frequencyHz).isEqualTo(1800.0)
        assertThat(mid.gainDb).isEqualTo(3.5)
    }

    @Test fun bundledAutoEqStartersAllParseAndPassValidation() {
        val raw = java.io.File("src/main/assets/${AutoEqStarters.ASSET}").readText()
        val file = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString(AutoEqStarterFile.serializer(), raw)
        assertThat(file.profiles.size).isAtLeast(12)
        val categories = file.profiles.map { it.category }.toSet()
        assertThat(categories).containsAtLeast("AirPods", "Buds", "IEM", "Headphones")
        for (starter in file.profiles) {
            assertThat(starter.entry.validPath()).isTrue()
            val eq = starter.parsedSettings()
            assertThat(eq).isNotNull()
            val profile = SoundProfile("s", starter.shortName, correction = AutoEqState(entry = starter.entry, base = eq, settings = eq!!), peqEnabled = true)
            assertThat(profile.valid(48000.0)).isTrue()
            assertThat(profile.render(48000.0).preampDb).isAtLeast(-40.0)
        }
    }
}
