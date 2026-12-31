package com.lastwave.app.ui.settings.autoeq

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lastwave.app.R
import com.lastwave.app.data.autoeq.AutoEqCatalog
import com.lastwave.app.data.autoeq.AutoEqController
import com.lastwave.app.data.autoeq.AutoEqEntry
import com.lastwave.app.data.autoeq.AutoEqIndexParser
import com.lastwave.app.data.autoeq.AutoEqStarter
import com.lastwave.app.data.autoeq.AutoEqStarters
import com.lastwave.app.data.autoeq.AutoEqState
import com.lastwave.app.data.autoeq.AutoEqTarget
import com.lastwave.app.data.autoeq.Comparison
import com.lastwave.app.data.autoeq.OutputDevice
import com.lastwave.app.data.autoeq.PeqFilter
import com.lastwave.app.data.autoeq.PeqMath
import com.lastwave.app.data.autoeq.PeqSettings
import com.lastwave.app.data.autoeq.ProfileExchange
import com.lastwave.app.data.autoeq.SoundProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class AutoEqViewModel @Inject constructor(
    private val controller: AutoEqController,
    private val catalog: AutoEqCatalog,
    private val starterCatalog: AutoEqStarters,
) : ViewModel() {
    val studio = controller.studio
    val applied = controller.applied
    val storageError = controller.error
    val busy = MutableStateFlow(false)
    val messages = MutableSharedFlow<Int>()
    val targets = flow { emit(withContext(Dispatchers.IO) { controller.availableTargets() }) }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList<AutoEqTarget>())
    val starters = flow { emit(withContext(Dispatchers.IO) { starterCatalog.profiles }) }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList<AutoEqStarter>())

    enum class IndexState { IDLE, LOADING, READY, ERROR }
    val query = MutableStateFlow("")
    val indexState = MutableStateFlow(IndexState.IDLE)
    private val entries = MutableStateFlow<List<AutoEqEntry>>(emptyList())
    val results = combine(query, entries) { text, list -> text to list }.mapLatest { (text, list) ->
        delay(150)
        withContext(Dispatchers.Default) { AutoEqIndexParser.search(list, text) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyList())

    fun loadIndex(force: Boolean = false) {
        if (indexState.value == IndexState.LOADING || (indexState.value == IndexState.READY && !force)) return
        indexState.value = IndexState.LOADING
        viewModelScope.launch {
            try {
                entries.value = catalog.entries(forceRefresh = force)
                indexState.value = IndexState.READY
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                indexState.value = IndexState.ERROR
            }
        }
    }

    suspend fun measurement(entry: AutoEqEntry) = catalog.measurement(entry)

    private var original: SoundProfile? = null
    val previous = MutableStateFlow<SoundProfile?>(null)

    fun begin(profile: SoundProfile) {
        original = profile
        previous.value = null
    }

    fun compare(side: Boolean?) {
        controller.compare(side?.let { playOriginal -> original?.let { Comparison(it, playOriginal) } })
    }

    fun edit(change: (SoundProfile) -> SoundProfile) {
        val profile = studio.value?.profile ?: return
        previous.value = profile
        controller.edit(profile.id, change)
    }

    fun restore(undo: Boolean) {
        val saved = (if (undo) previous.value else original) ?: return
        if (saved.id != studio.value?.profile?.id) return
        compare(null)
        edit { saved.copy(device = it.device, name = it.name) }
        if (undo) previous.value = null
    }

    fun use(id: String?) = controller.use(id)
    fun assign(id: String, device: OutputDevice?) {
        controller.save { it.assign(id, device) }
    }

    fun setAutomatic(on: Boolean) {
        controller.use(null)
        controller.save { it.copy(automatic = on) }
    }

    fun setDefault(id: String) {
        controller.save { saved -> if (saved.profiles.any { it.id == id }) saved.copy(defaultId = id) else saved }
    }

    fun rename(id: String, name: String) {
        controller.edit(id) { it.copy(name = name) }
    }

    fun delete(id: String) {
        if (studio.value?.profile?.id == id) use(null)
        controller.save { it.delete(id) }
    }

    fun create(name: String, source: SoundProfile? = null) {
        val device = studio.value?.route?.output?.takeUnless { it.type == "cast" }
        val seed = source ?: SoundProfile("", name, device)
        insert(seed.copy(id = SoundProfile.newId(), name = name, updatedAt = System.currentTimeMillis()))
    }

    private fun insert(profile: SoundProfile) {
        controller.save { it.copy(profiles = it.profiles + profile) }
        use(profile.id)
    }

    suspend fun importSettings(text: String): Boolean {
        val current = studio.value ?: return false
        val profile = withContext(Dispatchers.Default) { ProfileExchange.parse(text, current.route.dspRate) } ?: return false
        val target = profile.correction.targetId
        if (target != com.lastwave.app.data.autoeq.AutoEqTargets.DEFAULT_TARGET_ID &&
            withContext(Dispatchers.IO) { controller.availableTargets().none { it.id == target } }) return false
        if (current.route.identity != studio.value?.route?.identity) return false
        insert(profile)
        return true
    }

    fun applyStarter(starter: AutoEqStarter, onApplied: (String) -> Unit = {}) {
        val current = studio.value ?: return
        val existing = current.library.profiles.firstOrNull {
            it.correction.entry?.encodedPath == starter.entry.encodedPath && it.peqEnabled
        }
        if (existing != null) {
            use(existing.id)
            onApplied(starter.shortName)
            return
        }
        viewModelScope.launch {
            val base = withContext(Dispatchers.Default) { starter.parsedSettings() } ?: run {
                messages.emit(R.string.autoeq_msg_download_failed)
                return@launch
            }
            val updated = controller.computed(AutoEqState(entry = starter.entry, base = base))
            val device = current.route.output?.takeUnless { it.type == "cast" }
            val created = SoundProfile(
                id = SoundProfile.newId(),
                name = starter.shortName.take(80),
                device = device,
                correction = updated,
                peqEnabled = true,
                graphicEnabled = false,
                updatedAt = System.currentTimeMillis(),
            )
            controller.save { saved ->
                val withProfile = saved.copy(profiles = saved.profiles + created)
                if (device != null && device.key !in saved.deviceDefaults) withProfile.assign(created.id, device)
                else withProfile
            }
            use(created.id)
            onApplied(starter.shortName)
        }
    }

    fun select(entry: AutoEqEntry, onDone: () -> Unit) = refit(onDone) {
        val base = catalog.profile(entry)
        require(base.valid(PeqMath.DEFAULT_SAMPLE_RATE))
        AutoEqState(entry = entry, base = base)
    }

    private fun refit(onDone: (() -> Unit)? = null, transform: suspend (AutoEqState) -> AutoEqState) {
        val start = studio.value ?: return
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                val updated = controller.computed(transform(start.profile.correction))
                if (studio.value?.profile != start.profile || studio.value?.route?.identity != start.route.identity) return@launch
                edit { profile ->
                    if (profile.correction != start.profile.correction) profile else profile.copy(
                        correction = updated, peqEnabled = true,
                        graphicEnabled = onDone == null && profile.graphicEnabled && profile.peqEnabled,
                    )
                }
                onDone?.invoke()
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                messages.emit(R.string.autoeq_msg_download_failed)
            } finally {
                busy.value = false
            }
        }
    }

    fun setTarget(id: String) = refit { it.copy(targetId = id) }
    fun setBass(db: Double) = refit { it.copy(bassDb = db) }
    fun setTilt(value: Double) = refit { it.copy(tiltDbPerOctave = value) }
    fun resetToProfile() = refit { AutoEqState(entry = it.entry, base = it.base) }

    fun updateFilter(index: Int, filter: PeqFilter) {
        val rate = studio.value?.route?.dspRate ?: return
        if (filter.frequencyHz >= rate * 0.49) return
        editSettings { settings ->
            if (index !in settings.filters.indices) settings
            else settings.copy(filters = settings.filters.toMutableList().apply { set(index, filter) })
        }
    }

    fun addFilter() = editSettings { settings ->
        if (settings.filters.size >= PeqSettings.MAX_FILTERS) settings
        else settings.copy(filters = settings.filters + PeqFilter())
    }

    fun removeFilter(index: Int) = editSettings { settings ->
        settings.copy(filters = settings.filters.filterIndexed { i, _ -> i != index })
    }

    fun setPreamp(db: Double) = editSettings { it.copy(preampDb = PeqMath.roundTo(db, 0.1)) }

    fun autoPreamp() {
        val rate = studio.value?.route?.dspRate ?: return
        edit { p ->
            val safe = PeqMath.safePreamp(p.copy(peqEnabled = true).filters(), rate).coerceAtLeast(-40.0)
            p.copy(correction = p.correction.copy(settings = p.correction.settings.copy(preampDb = safe)))
        }
    }

    private fun editSettings(change: (PeqSettings) -> PeqSettings) = edit {
        it.copy(
            correction = it.correction.copy(settings = change(it.correction.settings), isCustom = true),
            peqEnabled = true,
            graphicEnabled = it.graphicEnabled && it.peqEnabled,
        )
    }
}
