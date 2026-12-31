package com.lastwave.app.data.autoeq

import android.app.Application
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.lastwave.app.di.DataStoreModule
import com.lastwave.app.playback.InternalDirectOutput
import com.lastwave.app.playback.LoudnessMode
import com.lastwave.app.playback.loudnessDataStore
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class ProfileStoreTest {
    @Test fun legacyStoresMigrateOnceAndConsecutiveEditsSurviveReload() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val prefs = DataStoreModule.providePreferencesDataStore(context)
        prefs.edit {
            it[booleanPreferencesKey("lw_eq_enabled")] = true
            it[stringPreferencesKey("lw_eq_preset")] = "Mine"
            it[stringPreferencesKey("lw_eq_user_presets")] = "Mine\t" + List(15) { 1f }.joinToString(",")
        }
        context.loudnessDataStore.edit { it[stringPreferencesKey("lw_loudness_mode")] = "track" }
        val key = stringPreferencesKey("device_profiles")
        val state = AutoEqState(settings = PeqSettings(-2.0, listOf(PeqFilter(gainDb = 2.0))))
        context.autoEqDataStore.edit {
            it[key] = profileJson.encodeToString(mapOf("wired" to state))
            it[booleanPreferencesKey("enabled")] = true
            it[booleanPreferencesKey("auto_per_device")] = false
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val direct = mockk<InternalDirectOutput> {
            every { session } returns MutableStateFlow(null)
        }
        try {
            val controller = AutoEqController(context, prefs, AutoEqTargets(context), direct, scope)
            val loaded = withTimeout(10_000) { controller.studio.filterNotNull().first() }
            assertThat(loaded.library.automatic).isFalse()
            assertThat(loaded.library.graphicPresets.single().name).isEqualTo("Mine")
            val wired = loaded.library.profiles.single { it.device?.key == "wired" }
            assertThat(wired.correction).isEqualTo(state)
            assertThat(wired.graphic.gainsDb).containsExactlyElementsIn(List(15) { 1f })
            assertThat(wired.loudness.mode).isEqualTo(LoudnessMode.TRACK)
            assertThat(wired.graphicEnabled && wired.peqEnabled).isTrue()
            controller.edit(wired.id) { it.copy(name = "Old") }
            controller.edit(wired.id) { it.copy(name = "Night", volumeLimit = .35f) }.join()
            val saved = profileJson.decodeFromString<ProfileLibrary>(context.autoEqDataStore.data.first()[key]!!)
            val renamed = saved.profiles.single { it.id == wired.id }
            assertThat(renamed.name).isEqualTo("Night")
            assertThat(renamed.volumeLimit).isEqualTo(.35f)
            assertThat(renamed.correction).isEqualTo(state)
            assertThat(saved.deviceDefaults["wired"]).isEqualTo(wired.id)

            withTimeout(10_000) {
                val route = OutputStatus(direct = wired.device, directRate = 48000)
                controller.output(route)
                controller.use(wired.id)
                val active = controller.applied.first { it.ceiling == .35f }
                assertThat(active.loudness.mode).isEqualTo(LoudnessMode.TRACK)
                controller.output(route.copy(sharedVolume = true))
                val shared = controller.applied.first { it.ceiling == 1f }
                assertThat(shared.loudness.mode).isEqualTo(LoudnessMode.OFF)
                assertThat(shared.eq).isEqualTo(active.eq)
                controller.output(route.copy(bypass = "Bit-perfect"))
                val bypassed = controller.applied.first { it.warning == "Bit-perfect" }
                assertThat(bypassed.eq.isFlat).isTrue()
                assertThat(bypassed.profile).isNull()
                controller.output(route)
                assertThat(controller.applied.first { it.ceiling == .35f }).isEqualTo(active)
            }
        } finally {
            scope.cancel()
        }
    }
}
