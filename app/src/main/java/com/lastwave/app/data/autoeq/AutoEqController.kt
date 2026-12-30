package com.lastwave.app.data.autoeq

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.lastwave.app.data.local.EqPreset
import com.lastwave.app.data.local.legacyEqualizer
import com.lastwave.app.playback.InternalDirectOutput
import com.lastwave.app.playback.LoudnessSettings
import com.lastwave.app.playback.eq.ParametricEqNative
import com.lastwave.app.playback.legacyLoudness
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Everything that defines the active correction.
 *
 * [base] is the lab's published profile; [settings] is what actually runs.
 * They differ when a target / bass / tilt is applied (refitted, not custom)
 * or when the user edits filters by hand ([isCustom]). Choosing the headphone
 * again restores the AutoEQ profile (non-custom).
 */
@Serializable
data class AutoEqState(
    val entry: AutoEqEntry? = null,
    val base: PeqSettings? = null,
    val settings: PeqSettings = PeqSettings(),
    val targetId: String = AutoEqTargets.DEFAULT_TARGET_ID,
    val bassDb: Double = 0.0,
    val tiltDbPerOctave: Double = 0.0,
    val isCustom: Boolean = false,
)

internal val Context.autoEqDataStore: DataStore<Preferences> by preferencesDataStore(name = "autoeq_prefs")

data class OutputStatus(
    val direct: OutputDevice? = null,
    val directRate: Int? = null,
    val source: String? = null,
    val bypass: String? = null,
    val sharedVolume: Boolean = false,
    val platformFallback: Boolean = false,
    val directPcm: Boolean = false,
)

data class Comparison(val original: SoundProfile, val playOriginal: Boolean)

internal data class Session(
    val route: PlaybackRoute = PlaybackRoute(),
    val status: OutputStatus = OutputStatus(),
    val manual: String? = null,
    val comparison: Comparison? = null,
    val graphicPreview: EqPreset? = null,
) {
    fun routed(next: PlaybackRoute): Session =
        if (status.direct != null || route.identity == next.identity) copy(route = next)
        else copy(route = next, manual = null, comparison = null, graphicPreview = null)
}

data class Studio(
    val library: ProfileLibrary,
    val profile: SoundProfile,
    val route: PlaybackRoute,
    val status: OutputStatus,
    val manual: Boolean,
    val comparison: Comparison?,
)

data class AppliedSound(
    val profile: SoundProfile? = null,
    val eq: PeqSettings = PeqSettings(),
    val loudness: LoudnessSettings = LoudnessSettings(),
    val ceiling: Float = 1f,
    val warning: String? = null,
) {
    val activeName get() = profile?.takeIf {
        it.id != "default" || !eq.isFlat || ceiling < 1f || loudness.mode != com.lastwave.app.playback.LoudnessMode.OFF
    }?.name
}

@Singleton
class AutoEqController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferences: DataStore<Preferences>,
    private val targets: AutoEqTargets,
    internalOutput: InternalDirectOutput,
    private val scope: CoroutineScope,
) {
    private val store = context.autoEqDataStore
    private val session = MutableStateFlow(Session())
    val routes = PlaybackRoutes(context, CoroutineScope(scope.coroutineContext + Dispatchers.IO), internalOutput) { route ->
        session.update { it.routed(route) }
    }

    val error = MutableStateFlow(false)

    // Backups may restore an old map while the player is still running.
    private val library = store.data.map { prefs ->
        if (prefs[VERSION] == true) decode(prefs) else migrate()
    }.catch { failure ->
        currentCoroutineContext().ensureActive()
        Log.e("SoundProfiles", "Cannot load saved profiles", failure)
        error.value = true
    }.distinctUntilChanged()

    val studio = combine(library, session) { saved, live ->
        val route = live.status.direct?.let { PlaybackRoute(it, rate = live.status.directRate) } ?: live.route
        val device = route.output
        val key = if (device?.key !in saved.deviceDefaults && route.legacyKey in saved.deviceDefaults) {
            device?.copy(key = requireNotNull(route.legacyKey))
        } else device
        val profile = saved.resolve(key, live.manual)
        Studio(saved, profile, route, live.status, profile.id == live.manual,
            live.comparison?.takeIf { it.original.id == profile.id })
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val _applied = MutableStateFlow(AppliedSound())
    val applied: kotlinx.coroutines.flow.StateFlow<AppliedSound> = _applied
    init {
        scope.launch(Dispatchers.Default) {
            combine(studio.filterNotNull(), session.map { it.graphicPreview }.distinctUntilChanged()) { current, preview ->
                current to preview
            }.collect { (current, preview) ->
                val next = prepare(current, preview)
                if (current != studio.value || preview != session.value.graphicPreview) return@collect
                if (_applied.value.eq != next.eq) publish(next.eq)
                _applied.value = next
            }
        }
    }

    private fun prepare(current: Studio, preview: EqPreset?): AppliedSound {
        val status = current.status
        if (status.bypass != null) return AppliedSound(warning = status.bypass)
        val rate = current.route.dspRate
        val profile = current.profile.let { if (preview != null) it.copy(graphic = preview) else it }
        val comparison = current.comparison
        var eq = profile.render(rate)
        var limit = profile.volumeLimit ?: 1f
        if (comparison != null) {
            val original = comparison.original
            val (a, b) = matchLevels(original.render(rate), eq, rate)
            eq = if (comparison.playOriginal) a else b
            limit = minOf(limit, original.volumeLimit ?: 1f)
        }
        val unsafe = eq.preampDb < -40 || !eq.preampDb.isFinite()
        val warning = when {
            unsafe -> "EQ bypassed · more than 40 dB of headroom required"
            !ParametricEqNative.isAvailable || status.platformFallback -> "Platform audio · only graphic EQ and available ReplayGain tags"
            status.directPcm && profile.loudness.mode != com.lastwave.app.playback.LoudnessMode.OFF ->
                "Direct PCM · normalization unavailable"
            profile.filters().any { it.enabled && it.frequencyHz >= rate * 0.49 } -> "Bands above the output frequency limit are skipped"
            else -> null
        }
        return AppliedSound(
            profile, if (unsafe) PeqSettings() else eq,
            if (comparison != null || status.sharedVolume || status.directPcm) LoudnessSettings() else profile.loudness,
            if (status.sharedVolume) 1f else limit, warning,
        )
    }

    private fun publish(settings: PeqSettings) {
        ParametricEqNative.publish(!settings.isFlat, settings.preampDb.toFloat(), settings.filters.map {
            ParametricEqNative.NativeFilter(it.type.nativeId, it.frequencyHz.toFloat(), it.gainDb.toFloat(), it.q.toFloat(), it.enabled)
        })
    }

    fun output(status: OutputStatus) = session.update {
        if (status.direct == it.status.direct) it.copy(status = status)
        else it.copy(status = status, manual = null, comparison = null, graphicPreview = null)
    }

    fun use(id: String?) = session.update { it.copy(manual = id, comparison = null, graphicPreview = null) }
    fun compare(value: Comparison?) = session.update { it.copy(comparison = value) }
    fun previewGraphic(value: EqPreset?) = session.update { it.copy(graphicPreview = value) }

    // Enqueue in gesture order even if the screen closes before DataStore finishes.
    private val writes = Mutex()

    fun save(change: (ProfileLibrary) -> ProfileLibrary) = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        editLibrary(change)
    }

    suspend fun editLibrary(change: (ProfileLibrary) -> ProfileLibrary) = withContext(NonCancellable) {
        writes.withLock {
            withContext(Dispatchers.Default) { persist(change) }
        }
    }

    private suspend fun persist(change: (ProfileLibrary) -> ProfileLibrary) {
        try {
            if (studio.value == null && error.value) return
            store.edit { prefs ->
                if (prefs[VERSION] != true) return@edit
                val current = decode(prefs)
                val next = change(current)
                if (next != current) prefs[DEVICES] = profileJson.encodeToString(next)
            }
            error.value = false
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            Log.e("SoundProfiles", "Could not save sound profiles", failure)
            error.value = true
        }
    }

    fun edit(id: String, change: (SoundProfile) -> SoundProfile) = save { saved ->
        saved.copy(profiles = saved.profiles.map { profile ->
            if (profile.id != id) profile else change(profile).copy(updatedAt = System.currentTimeMillis())
        })
    }

    suspend fun computed(s: AutoEqState): AutoEqState = s.copy(isCustom = false, settings = computeSettings(s))

    fun availableTargets() = targets.file.targets

    /** Lab profile when nothing is adjusted, else a refit of profile + target delta + bass + tilt. */
    private suspend fun computeSettings(s: AutoEqState): PeqSettings = withContext(Dispatchers.Default) {
        val base = s.base ?: return@withContext s.settings
        val entry = s.entry
        val delta = if (entry != null && s.targetId != AutoEqTargets.DEFAULT_TARGET_ID) {
            targets.byId(s.targetId)?.delta(entry.formFactor)
        } else {
            null
        }
        if (delta == null && s.bassDb == 0.0 && s.tiltDbPerOctave == 0.0) return@withContext base
        val grid = PeqMath.LOG_GRID
        val desired = DoubleArray(grid.size) { i ->
            val f = grid[i]
            val value = PeqMath.filtersDb(base.filters, f) +
                (delta?.getOrNull(i) ?: 0.0) +
                PeqMath.bassShelfDb(s.bassDb, f) +
                PeqMath.tiltDb(s.tiltDbPerOctave, f)
            value.coerceIn(-15.0, 12.0)
        }
        PeqFitter.fit(desired, grid)
    }

    private fun decode(prefs: Preferences): ProfileLibrary {
        val library = profileJson.decodeFromString<ProfileLibrary>(requireNotNull(prefs[DEVICES]))
        require(library.version == 1 && library.profiles.any { it.id == library.defaultId })
        require(library.profiles.all { it.graphic.gainsDb.size == 15 && it.correction.settings.filters.size <= PeqSettings.MAX_FILTERS })
        return library
    }

    private suspend fun migrate(): ProfileLibrary {
        val eq = legacyEqualizer(preferences.data.first())
        val loudness = context.legacyLoudness()
        val legacy = Json { ignoreUnknownKeys = true }
        return decode(store.edit { p ->
            if (p[VERSION] == true) return@edit
            val saved = ProfileLibrary.migrate(
                p[STATE]?.let { legacy.decodeFromString<AutoEqState>(it) } ?: AutoEqState(),
                p[ENABLED] == true, p[AUTO] != false,
                p[DEVICES]?.let { legacy.decodeFromString<Map<String, AutoEqState>>(it) }.orEmpty(),
                p[LABELS]?.let { legacy.decodeFromString<Map<String, String>>(it) }.orEmpty(),
                eq, loudness,
            )
            p[DEVICES] = profileJson.encodeToString(saved)
            p[VERSION] = true
            p.remove(STATE)
            p.remove(ENABLED)
            p.remove(AUTO)
            p.remove(LABELS)
        })
    }

    private companion object {
        val ENABLED = booleanPreferencesKey("enabled")
        val STATE = stringPreferencesKey("state")
        val AUTO = booleanPreferencesKey("auto_per_device")
        val DEVICES = stringPreferencesKey("device_profiles")
        val LABELS = stringPreferencesKey("device_labels")
        val VERSION = booleanPreferencesKey("profiles_v1")
    }
}
