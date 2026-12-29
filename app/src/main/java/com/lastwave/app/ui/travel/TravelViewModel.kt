package com.lastwave.app.ui.travel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lastwave.app.data.travel.TravelCleanupSummary
import com.lastwave.app.data.travel.TravelClock
import com.lastwave.app.data.travel.TravelExpiryCalculator
import com.lastwave.app.data.travel.TravelExpiryReconciler
import com.lastwave.app.data.travel.TravelQualityPolicy
import com.lastwave.app.data.travel.TravelRepository
import com.lastwave.app.data.travel.TravelTripDetail
import com.lastwave.app.data.travel.TravelTripEntity
import com.lastwave.app.data.travel.TravelTripPreview
import com.lastwave.app.playback.PlayableTrack
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TravelViewModel @Inject constructor(
    private val repository: TravelRepository,
    private val reconciler: TravelExpiryReconciler,
    private val clock: TravelClock,
) : ViewModel() {

    private val json = Json { ignoreUnknownKeys = true }

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    val trips: StateFlow<List<TravelTripEntity>> = repository.observeTrips()
        .catch { err ->
            _loadError.value = err.message ?: "Could not load saved trips"
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selectedTripId = MutableStateFlow<String?>(null)
    val selectedTripId: StateFlow<String?> = _selectedTripId.asStateFlow()

    val selectedTripDetail: StateFlow<TravelTripDetail?> = _selectedTripId
        .flatMapLatest { id ->
            if (id == null) flowOf(null)
            else repository.observeTripDetail(id).catch { err ->
                _loadError.value = err.message ?: "Could not load trip details"
                emit(null)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _preview = MutableStateFlow<TravelTripPreview?>(null)
    val preview: StateFlow<TravelTripPreview?> = _preview.asStateFlow()

    private val _isLoadingPreview = MutableStateFlow(false)
    val isLoadingPreview: StateFlow<Boolean> = _isLoadingPreview.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    fun nowMs(): Long = clock.nowMs()

    fun dismissToast() {
        _toastMessage.value = null
    }

    fun selectTrip(tripId: String?) {
        _selectedTripId.value = tripId
    }

    fun loadSavedPlaylistPreview(
        playlistId: Long,
        storageCapBytes: Long = TravelRepository.DEFAULT_STORAGE_CAP_BYTES,
        qualityPolicy: TravelQualityPolicy = TravelQualityPolicy.ORIGINAL_BEST,
    ) {
        viewModelScope.launch {
            _isLoadingPreview.value = true
            _loadError.value = null
            try {
                _preview.value = repository.buildPreviewForSavedPlaylist(playlistId, storageCapBytes, qualityPolicy)
                if (_preview.value == null) {
                    _loadError.value = "Couldn't load this playlist for Travel Mode."
                }
            } catch (err: Exception) {
                _preview.value = null
                _loadError.value = err.message ?: "Couldn't load this playlist for Travel Mode."
            } finally {
                _isLoadingPreview.value = false
            }
        }
    }

    fun loadOfflinePlaylistPreview(
        offlineId: String,
        storageCapBytes: Long = TravelRepository.DEFAULT_STORAGE_CAP_BYTES,
        qualityPolicy: TravelQualityPolicy = TravelQualityPolicy.ORIGINAL_BEST,
    ) {
        viewModelScope.launch {
            _isLoadingPreview.value = true
            _loadError.value = null
            try {
                _preview.value = repository.buildPreviewForOfflinePlaylist(offlineId, storageCapBytes, qualityPolicy)
                if (_preview.value == null) {
                    _loadError.value = "Couldn't load this offline playlist for Travel Mode."
                }
            } catch (err: Exception) {
                _preview.value = null
                _loadError.value = err.message ?: "Couldn't load this offline playlist for Travel Mode."
            } finally {
                _isLoadingPreview.value = false
            }
        }
    }

    fun loadSingleTrackPreview(
        track: com.lastwave.app.data.generate.GeneratedTrack,
        storageCapBytes: Long = TravelRepository.DEFAULT_STORAGE_CAP_BYTES,
        qualityPolicy: TravelQualityPolicy = TravelQualityPolicy.ORIGINAL_BEST,
    ) {
        viewModelScope.launch {
            _isLoadingPreview.value = true
            _loadError.value = null
            try {
                _preview.value = repository.buildPreviewForSingleTrack(track, storageCapBytes, qualityPolicy)
            } catch (err: Exception) {
                _preview.value = null
                _loadError.value = err.message ?: "Couldn't load this song for Travel Mode."
            } finally {
                _isLoadingPreview.value = false
            }
        }
    }

    fun clearPreview() {
        _preview.value = null
        _loadError.value = null
    }

    fun createTrip(
        name: String,
        useThreeDayPreset: Boolean,
        customEndDate: LocalDate,
        endTime: LocalTime,
        wifiOnly: Boolean,
        storageCapBytes: Long,
        qualityPolicy: TravelQualityPolicy = TravelQualityPolicy.ORIGINAL_BEST,
        onCreated: (TravelTripEntity) -> Unit,
    ) {
        val currentPreview = _preview.value ?: return
        val zone = ZoneId.systemDefault()
        val now = clock.nowMs()
        val expiresAtMs = if (useThreeDayPreset) {
            TravelExpiryCalculator.computePresetExpiresAtMs(now, days = 3, endTime = endTime, zoneId = zone)
        } else {
            TravelExpiryCalculator.computeExplicitExpiresAtMs(customEndDate, endTime, zone)
        }
        if (expiresAtMs <= now) {
            _toastMessage.value = "Choose a future expiry date and time"
            return
        }
        viewModelScope.launch(NonCancellable) {
            val trip = repository.createTrip(
                preview = currentPreview,
                name = name,
                expiresAtMs = expiresAtMs,
                displayTimeZoneId = zone.id,
                qualityPolicy = qualityPolicy,
                wifiOnly = wifiOnly,
                storageCapBytes = storageCapBytes,
            )
            _preview.value = null
            _toastMessage.value = if (currentPreview.eligibleManagedCount > 0) {
                "Trip saved (${currentPreview.playableNowCount} ready, ${currentPreview.eligibleManagedCount} queued)"
            } else {
                "Trip saved (${currentPreview.playableNowCount} tracks ready offline)"
            }
            onCreated(trip)
        }
    }

    fun playTrip(tripId: String, onQueueReady: (String, List<PlayableTrack>) -> Unit) {
        viewModelScope.launch {
            val queue = repository.buildPlayableQueue(tripId)
            val title = trips.value.firstOrNull { it.tripId == tripId }?.name ?: "Travel Trip"
            if (queue.isEmpty()) {
                _toastMessage.value = "No playable offline tracks remain in this trip"
            } else {
                onQueueReady(title, queue)
            }
        }
    }

    fun pauseTrip(tripId: String) = viewModelScope.launch(NonCancellable) {
        repository.pauseTrip(tripId)
    }

    fun resumeTrip(tripId: String) = viewModelScope.launch(NonCancellable) {
        repository.resumeTrip(tripId)
    }

    fun extendTripOneDay(trip: TravelTripEntity) = viewModelScope.launch(NonCancellable) {
        val zone = runCatching { ZoneId.of(trip.displayTimeZoneId) }.getOrElse { ZoneId.systemDefault() }
        val baseMs = maxOf(trip.expiresAtMs, clock.nowMs())
        val baseZdt = java.time.Instant.ofEpochMilli(baseMs).atZone(zone)
        val newExpiresAtMs = baseZdt.plusDays(1).toInstant().toEpochMilli()
        val ok = repository.extendTrip(trip.tripId, newExpiresAtMs)
        _toastMessage.value = if (ok) {
            "Extended to ${TravelExpiryCalculator.formatDeadline(newExpiresAtMs, zone.id)}"
        } else {
            "Could not extend trip"
        }
    }

    fun extendTripTo(trip: TravelTripEntity, newDate: LocalDate, newTime: LocalTime) =
        viewModelScope.launch(NonCancellable) {
            val zone = runCatching { ZoneId.of(trip.displayTimeZoneId) }.getOrElse { ZoneId.systemDefault() }
            val newExpiresAtMs = TravelExpiryCalculator.computeExplicitExpiresAtMs(newDate, newTime, zone)
            val ok = repository.extendTrip(trip.tripId, newExpiresAtMs)
            _toastMessage.value = if (ok) {
                "Extended to ${TravelExpiryCalculator.formatDeadline(newExpiresAtMs, zone.id)}"
            } else {
                "Choose a future expiry date and time"
            }
        }

    fun retryFailedTracks(tripId: String) = viewModelScope.launch(NonCancellable) {
        val count = repository.retryFailedTracks(tripId)
        _toastMessage.value = if (count > 0) "Retrying $count track(s)" else "No failed tracks to retry"
    }

    fun removeEndedTrip(tripId: String) = viewModelScope.launch(NonCancellable) {
        val removed = repository.removeEndedTrip(tripId)
        if (removed) {
            if (_selectedTripId.value == tripId) _selectedTripId.value = null
            _toastMessage.value = "Removed from trip history"
        }
    }

    fun endTripEarly(tripId: String) = viewModelScope.launch(NonCancellable) {
        val summary = repository.endTripEarly(tripId)
        _toastMessage.value = formatCleanupToast(summary)
    }

    fun cancelTrip(tripId: String) = viewModelScope.launch(NonCancellable) {
        val summary = repository.cancelTrip(tripId)
        _toastMessage.value = formatCleanupToast(summary)
    }

    fun keepTrackOffline(tripId: String, position: Int) = viewModelScope.launch(NonCancellable) {
        val ok = repository.keepTrackOffline(tripId, position)
        _toastMessage.value = if (ok) "Track kept offline" else "No offline file to keep"
    }

    fun keepTripOffline(tripId: String) = viewModelScope.launch(NonCancellable) {
        val count = repository.keepTripOffline(tripId)
        _toastMessage.value = "$count track(s) marked to keep offline"
    }

    fun prioritizeTrack(tripId: String, position: Int) = viewModelScope.launch(NonCancellable) {
        repository.prioritizeTrack(tripId, position)
        _toastMessage.value = "Moved up in priority"
    }

    fun reconcileNow() = viewModelScope.launch(NonCancellable) {
        val summary = reconciler.reconcileNow(scheduleNext = true)
        _toastMessage.value = formatCleanupToast(summary)
    }

    fun parseSummary(raw: String?): TravelCleanupSummary? =
        raw?.takeIf(String::isNotBlank)?.let {
            runCatching { json.decodeFromString<TravelCleanupSummary>(it) }.getOrNull()
        }

    private fun formatCleanupToast(summary: TravelCleanupSummary): String {
        val parts = mutableListOf<String>()
        parts += "${summary.removedAssets} removed"
        if (summary.freedBytes > 0L) parts += "${formatBytes(summary.freedBytes)} freed"
        if (summary.deferredInUseAssets > 0) parts += "${summary.deferredInUseAssets} deferred while playing"
        return "Cleanup done: ${parts.joinToString(", ")}"
    }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format("%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
