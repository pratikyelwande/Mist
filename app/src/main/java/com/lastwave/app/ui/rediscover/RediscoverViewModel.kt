package com.lastwave.app.ui.rediscover

import android.content.Context
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lastwave.app.data.rediscover.RediscoverRanker
import com.lastwave.app.data.rediscover.RediscoverRepository
import com.lastwave.app.data.rediscover.RediscoverSettings
import com.lastwave.app.data.rediscover.RediscoverSnapshot
import com.lastwave.app.data.rediscover.RediscoverSort
import com.lastwave.app.data.rediscover.RediscoverTrack
import com.lastwave.app.data.rediscover.RediscoverUiState
import com.lastwave.app.data.rediscover.RediscoverWindow
import com.lastwave.app.playback.MusicPlayer
import com.lastwave.app.playback.PlayableTrack
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

@HiltViewModel
class RediscoverViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val repository: RediscoverRepository,
    private val musicPlayer: MusicPlayer,
) : ViewModel() {

    private val _uiState = MutableStateFlow<RediscoverUiState>(RediscoverUiState.Loading())
    val uiState: StateFlow<RediscoverUiState> = _uiState.asStateFlow()

    private val _sort = MutableStateFlow(RediscoverSort.BEST_MATCH)
    val sort: StateFlow<RediscoverSort> = _sort.asStateFlow()

    private val _unavailableIds = MutableStateFlow<Set<String>>(emptySet())
    private var refreshJob: Job? = null
    private var resolveJob: Job? = null
    private var lastSnapshot: RediscoverSnapshot? = null
    private var latestSettings = RediscoverSettings()
    private var latestExclusions: Set<String> = emptySet()
    private var latestOnline = repository.isOnline.value
    private var lastAccountFp: String? = null
    private var lastHistoryCount = -1

    init {
        val accountChanges = combine(
            repository.observeYtConnection().map { it.accountScopeKey() }.distinctUntilChanged(),
            repository.observeLastfmSession().map { it.username.trim().lowercase() }.distinctUntilChanged(),
            repository.observeListenBrainz().map { "${it.connected}|${it.server}|${it.user}" }.distinctUntilChanged(),
            repository.observeLibreFm().map { "${it.connected}|${it.server}|${it.user}" }.distinctUntilChanged(),
        ) { yt, lfm, lb, lf -> "$yt|$lfm|$lb|$lf" }.distinctUntilChanged()

        viewModelScope.launch(Dispatchers.IO) {
            combine(
                combine(
                    repository.settings,
                    repository.observeExclusions().map { list -> list.mapTo(HashSet()) { it.trackKey } }.distinctUntilChanged(),
                    repository.isOnline,
                ) { settings, exclusions, online -> Triple(settings, exclusions, online) },
                musicPlayer.state.map { state ->
                    val current = state.current
                    current?.videoId to current?.let { RediscoverRanker.identityKey(it.title, it.artist) }
                }.distinctUntilChanged(),
                _unavailableIds,
                accountChanges,
            ) { (settings, exclusions, online), (currentVid, currentKey), unavailable, _ ->
                Trigger(settings, exclusions, online, currentVid, currentKey, unavailable)
            }.collect { trigger ->
                val settingsChanged = trigger.settings.window != latestSettings.window ||
                    trigger.settings.includeLocalHistory != latestSettings.includeLocalHistory
                latestSettings = trigger.settings
                latestExclusions = trigger.exclusions
                latestOnline = trigger.online

                val scope = repository.currentAccountScope(trigger.settings.includeLocalHistory)
                val accountChanged = lastAccountFp != null && lastAccountFp != scope.fingerprint
                lastAccountFp = scope.fingerprint

                val candidateCache = if (accountChanged) {
                    lastSnapshot = null
                    null
                } else {
                    lastSnapshot ?: trigger.settings.cachedSnapshot?.takeIf {
                        it.accountFingerprint == scope.fingerprint &&
                            it.windowDays == trigger.settings.window.days &&
                            it.includeLocal == trigger.settings.includeLocalHistory
                    }
                }

                if (candidateCache != null) {
                    val now = System.currentTimeMillis()
                    val recent = repository.loadRecentKeys(scope, now - trigger.settings.window.days * RediscoverRanker.DAY_MS + 1L)
                    val offlineKeys = repository.loadOfflineIndex().keys
                    val filtered = RediscoverRanker.filterSnapshot(
                        snapshot = candidateCache,
                        nowMillis = now,
                        currentVideoId = trigger.currentVid,
                        currentTrackKey = trigger.currentKey,
                        recentTrackKeys = recent,
                        excludedKeys = trigger.exclusions,
                        activeSnoozes = trigger.settings.snoozes,
                        unavailableIds = trigger.unavailable,
                        offlineKeys = offlineKeys,
                    )
                    lastSnapshot = filtered
                    publishSnapshot(filtered, trigger.settings, trigger.online, isRefreshing = false)
                }

                val today = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
                val stale = candidateCache == null ||
                    candidateCache.dayEpoch != today ||
                    (System.currentTimeMillis() - candidateCache.generatedAtMillis) >= RediscoverRanker.DAY_MS
                if (accountChanged || settingsChanged || stale) {
                    refreshInternal(force = accountChanged || settingsChanged || candidateCache == null)
                }
            }
        }

        // Invalidate immediately whenever listening history changes, or on cold start if a
        // cached empty snapshot survived a restore or external DB update.
        viewModelScope.launch(Dispatchers.IO) {
            repository.observeHistoryCount().distinctUntilChanged().collect { count ->
                val changed = lastHistoryCount >= 0 && count != lastHistoryCount
                val cachedEmptyWithHistory = lastHistoryCount < 0 && count > 0 &&
                    (lastSnapshot ?: repository.loadCachedSnapshot())?.let { it.shelf.isEmpty() && it.allRanked.isEmpty() } == true
                if (changed || cachedEmptyWithHistory) {
                    lastSnapshot = null
                    repository.clearCache()
                    refreshInternal(force = true)
                }
                lastHistoryCount = count
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            var previousToken: Long? = null
            repository.observeStatsChangeToken().distinctUntilChanged().collect { token ->
                if (previousToken != null && token != previousToken) {
                    val scope = repository.currentAccountScope(latestSettings.includeLocalHistory)
                    val cached = lastSnapshot ?: return@collect
                    val now = System.currentTimeMillis()
                    val recent = repository.loadRecentKeys(scope, now - latestSettings.window.days * RediscoverRanker.DAY_MS + 1L)
                    val current = musicPlayer.state.value.current
                    val filtered = RediscoverRanker.filterSnapshot(
                        snapshot = cached,
                        nowMillis = now,
                        currentVideoId = current?.videoId,
                        currentTrackKey = current?.let { RediscoverRanker.identityKey(it.title, it.artist) },
                        recentTrackKeys = recent,
                        excludedKeys = latestExclusions,
                        activeSnoozes = latestSettings.snoozes,
                        unavailableIds = _unavailableIds.value,
                        offlineKeys = repository.loadOfflineIndex().keys,
                    )
                    lastSnapshot = filtered
                    publishSnapshot(filtered, latestSettings, latestOnline, isRefreshing = false)
                }
                previousToken = token
            }
        }
    }

    private data class Trigger(
        val settings: RediscoverSettings,
        val exclusions: Set<String>,
        val online: Boolean,
        val currentVid: String?,
        val currentKey: String?,
        val unavailable: Set<String>,
    )

    fun refresh() = refreshInternal(force = true)

    fun setWindow(window: RediscoverWindow) {
        viewModelScope.launch { repository.setWindow(window) }
    }

    fun setSort(sort: RediscoverSort) {
        _sort.value = sort
    }

    fun setIncludeLocalHistory(include: Boolean) {
        viewModelScope.launch { repository.setIncludeLocalHistory(include) }
    }

    private fun refreshInternal(force: Boolean) {
        if (!force && refreshJob?.isActive == true) return
        refreshJob?.cancel()
        val currentState = _uiState.value
        val existing = lastSnapshot
        if (existing != null) {
            publishSnapshot(existing, latestSettings, latestOnline, isRefreshing = true)
        } else if (currentState !is RediscoverUiState.Loading) {
            _uiState.value = RediscoverUiState.Loading(latestSettings.window, latestSettings.includeLocalHistory, latestOnline)
        }
        refreshJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val scope = repository.currentAccountScope(latestSettings.includeLocalHistory)
                val current = musicPlayer.state.value.current
                val fresh = repository.computeSnapshot(
                    scope = scope,
                    window = latestSettings.window,
                    excludedKeys = latestExclusions,
                    activeSnoozes = latestSettings.snoozes,
                    currentVideoId = current?.videoId,
                    currentTrackKey = current?.let { RediscoverRanker.identityKey(it.title, it.artist) },
                    unavailableIds = _unavailableIds.value,
                )
                lastSnapshot = fresh
                publishSnapshot(fresh, latestSettings, latestOnline, isRefreshing = false)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                _uiState.value = RediscoverUiState.Error(
                    message = "Couldn't refresh Rediscover right now.",
                    cachedSnapshot = existing,
                    window = latestSettings.window,
                    includeLocalHistory = latestSettings.includeLocalHistory,
                    isOnline = latestOnline,
                )
            }
        }
    }

    private fun publishSnapshot(
        snapshot: RediscoverSnapshot,
        settings: RediscoverSettings,
        online: Boolean,
        isRefreshing: Boolean,
    ) {
        if (snapshot.shelf.isEmpty() && snapshot.allRanked.isEmpty()) {
            _uiState.value = RediscoverUiState.Empty(
                unplayedFavorites = snapshot.unplayedFavorites,
                window = settings.window,
                includeLocalHistory = settings.includeLocalHistory,
                isOnline = online,
                isRefreshing = isRefreshing,
            )
        } else {
            _uiState.value = RediscoverUiState.Ready(
                snapshot = snapshot,
                window = settings.window,
                includeLocalHistory = settings.includeLocalHistory,
                isOnline = online,
                isRefreshing = isRefreshing,
            )
        }
    }

    fun playTrack(track: RediscoverTrack) {
        resolveJob?.cancel()
        if (!latestOnline && !track.isPlayableOffline) {
            toast("Connect to the internet to play this track")
            return
        }
        resolveJob = viewModelScope.launch {
            val playable = repository.resolvePlayable(track)
            if (playable == null) {
                _unavailableIds.update { it + track.id }
                toast("Track unavailable right now")
                return@launch
            }
            musicPlayer.play(playable, sourceLabel = "Rediscover")
        }
    }

    fun playAll(tracks: List<RediscoverTrack>, shuffle: Boolean = false) {
        val eligible = tracks.filter { latestOnline || it.isPlayableOffline }
        if (eligible.isEmpty()) {
            toast(if (!latestOnline) "No offline-ready tracks in Rediscover" else "No playable tracks available")
            return
        }
        val ordered = if (shuffle) eligible.shuffled() else eligible
        val playable = ordered.mapNotNull { it.toDirectPlayable() }
        if (playable.isNotEmpty()) {
            musicPlayer.playQueue(playable, startIndex = 0, sourceLabel = "Rediscover")
        } else {
            playTrack(ordered.first())
        }
    }

    fun enqueueAll(tracks: List<RediscoverTrack>) {
        val eligible = tracks.filter { latestOnline || it.isPlayableOffline }
        val playable = eligible.mapNotNull { it.toDirectPlayable() }
        if (playable.isEmpty()) {
            toast(if (!latestOnline) "No offline-ready tracks to queue" else "No tracks ready to queue")
            return
        }
        musicPlayer.playNext(playable)
        toast("Added ${playable.size} songs to queue")
    }

    fun hideSong(track: RediscoverTrack) {
        viewModelScope.launch {
            repository.hideTrack(track)
            toast("Hidden from Rediscover")
        }
    }

    fun snooze30Days(track: RediscoverTrack) {
        viewModelScope.launch {
            repository.snooze30Days(track)
            toast("Snoozed for 30 days")
        }
    }

    fun notInterested(track: RediscoverTrack) {
        viewModelScope.launch {
            repository.markNotInterested(track)
            toast("Won't recommend again")
        }
    }

    private fun RediscoverTrack.toDirectPlayable(): PlayableTrack? {
        val url = if (isPlayableOffline) {
            offlinePath?.takeIf(String::isNotBlank)?.let {
                if (it.startsWith("content://") || it.startsWith("file://")) it else "file://$it"
            }
        } else null
        if (url.isNullOrBlank() && videoId.isNullOrBlank()) return null
        return PlayableTrack(
            title = title,
            artist = artist,
            album = album,
            artworkUrl = artworkUrl,
            videoId = videoId,
            playbackUrl = url,
            durationMs = durationMs.takeIf { it > 0L },
        )
    }

    private fun toast(message: String) {
        Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
    }
}
