package com.lastwave.app.data.rediscover

import com.lastwave.app.data.generate.GeneratedTrack
import com.lastwave.app.data.generate.GenerateRepository
import com.lastwave.app.data.generate.youtubeVideoIdOrNull
import com.lastwave.app.data.local.SessionPreferences
import com.lastwave.app.data.local.db.DownloadedTrackDao
import com.lastwave.app.data.local.db.ListeningHistoryDao
import com.lastwave.app.data.local.db.SongPlayStatsDao
import com.lastwave.app.data.music.InnerTubeMusicApi
import com.lastwave.app.data.network.NetworkMonitor
import com.lastwave.app.data.playlist.PlaylistRepository
import com.lastwave.app.data.scrobbler.ExtraScrobblerPreferences
import com.lastwave.app.data.scrobbler.ExtraService
import com.lastwave.app.data.scrobbler.LibreFmClient
import com.lastwave.app.data.scrobbler.ListenBrainzClient
import com.lastwave.app.data.scrobbler.ScrobblerAccount
import com.lastwave.app.data.scrobbler.normalizeServer
import com.lastwave.app.data.ytmusic.YtConnection
import com.lastwave.app.data.ytmusic.YtMusicAuthManager
import com.lastwave.app.playback.PlayableTrack
import com.lastwave.app.util.ArtistHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Pure helper so account scoping and custom-server isolation can be unit-tested directly. */
internal fun buildRediscoverAccountScope(
    includeLocal: Boolean,
    ytConnection: YtConnection,
    lastfmUsername: String,
    listenBrainz: ScrobblerAccount,
    libreFm: ScrobblerAccount,
): RediscoverAccountScope {
    val lbUser = listenBrainz.user.trim().lowercase(Locale.ROOT)
    val lbServer = if (listenBrainz.connected && lbUser.isNotBlank()) {
        normalizeServer(listenBrainz.server, ListenBrainzClient.DEFAULT_SERVER)
    } else ""
    val lbDefault = lbServer.equals(ListenBrainzClient.DEFAULT_SERVER, ignoreCase = true)

    val lfUser = libreFm.user.trim().lowercase(Locale.ROOT)
    val lfServer = if (libreFm.connected && lfUser.isNotBlank()) {
        normalizeServer(libreFm.server, LibreFmClient.DEFAULT_SERVER)
    } else ""
    val lfDefault = lfServer.equals(LibreFmClient.DEFAULT_SERVER, ignoreCase = true)

    val ytScope = ytConnection.accountScopeKey().trim().lowercase(Locale.ROOT)
    val ytTakeout = ytScope.ifBlank { if (includeLocal) "default" else "" }
    return RediscoverAccountScope(
        includeLocal = includeLocal,
        ytAccountScope = ytScope,
        lastfmUser = lastfmUsername.trim().lowercase(Locale.ROOT),
        listenBrainzAccount = if (lbServer.isNotBlank()) "$lbServer|$lbUser" else "",
        listenBrainzUser = if (lbDefault) lbUser else "",
        listenBrainzDefaultServer = lbDefault,
        libreFmAccount = if (lfServer.isNotBlank()) "$lfServer|$lfUser" else "",
        libreFmUser = if (lfDefault) lfUser else "",
        libreFmDefaultServer = lfDefault,
        ytTakeoutAccount = ytTakeout,
    )
}

@Singleton
class RediscoverRepository @Inject constructor(
    private val historyDao: ListeningHistoryDao,
    private val statsDao: SongPlayStatsDao,
    private val downloadedTrackDao: DownloadedTrackDao,
    private val playlistRepository: PlaylistRepository,
    private val generateRepository: GenerateRepository,
    private val preferences: RediscoverPreferences,
    private val sessionPreferences: SessionPreferences,
    private val extraScrobblerPreferences: ExtraScrobblerPreferences,
    private val ytAuth: YtMusicAuthManager,
    private val networkMonitor: NetworkMonitor,
    private val innerTube: InnerTubeMusicApi,
) {
    val settings = preferences.settings
    val isOnline = networkMonitor.isOnline

    fun observeExclusions() = generateRepository.observeRecommendationExclusions()
    fun observeHistoryCount() = historyDao.observeCount()
    fun observeStatsChangeToken() = statsDao.observeChangeToken()
    fun observeLastfmSession() = sessionPreferences.session
    fun observeYtConnection() = ytAuth.connection
    fun observeListenBrainz() = extraScrobblerPreferences.account(ExtraService.LISTENBRAINZ)
    fun observeLibreFm() = extraScrobblerPreferences.account(ExtraService.LIBREFM)

    suspend fun currentAccountScope(includeLocal: Boolean): RediscoverAccountScope = withContext(Dispatchers.IO) {
        buildRediscoverAccountScope(
            includeLocal = includeLocal,
            ytConnection = ytAuth.connection.value,
            lastfmUsername = sessionPreferences.session.value.username,
            listenBrainz = extraScrobblerPreferences.current(ExtraService.LISTENBRAINZ),
            libreFm = extraScrobblerPreferences.current(ExtraService.LIBREFM),
        )
    }

    /** Loads offline-playable track keys and local paths without touching lyrics blobs. */
    suspend fun loadOfflineIndex(): Map<String, String> = withContext(Dispatchers.IO) {
        val refs = runCatching { downloadedTrackDao.getOfflineRefs() }.getOrDefault(emptyList())
        val map = LinkedHashMap<String, String>(refs.size)
        for (ref in refs) {
            val uri = ref.mediaStoreUri?.takeIf(String::isNotBlank)
                ?: ref.filePath.takeIf { it.isNotBlank() && runCatching { File(it).exists() }.getOrDefault(false) }
                ?: continue
            map[RediscoverRanker.identityKey(ref.title, ref.artist)] = uri
            map["${ref.title.trim()}|${ref.artist.trim()}".lowercase(Locale.ROOT)] = uri
        }
        map
    }

    suspend fun loadRecentKeys(scope: RediscoverAccountScope, sinceMs: Long): Set<String> = withContext(Dispatchers.IO) {
        val keys = HashSet<String>()
        keys.addAll(
            historyDao.getTrackKeysPlayedSince(
                includeLocal = if (scope.includeLocal) 1 else 0,
                lastfmAccount = scope.lastfmUser,
                listenBrainzAccount = scope.listenBrainzAccount,
                listenBrainzUser = scope.listenBrainzUser,
                listenBrainzDefaultServer = if (scope.listenBrainzDefaultServer) 1 else 0,
                libreFmAccount = scope.libreFmAccount,
                libreFmUser = scope.libreFmUser,
                libreFmDefaultServer = if (scope.libreFmDefaultServer) 1 else 0,
                ytTakeoutAccount = scope.ytTakeoutAccount,
                sinceMs = sinceMs,
            ),
        )
        if (scope.includeLocal) {
            keys.addAll(statsDao.getTrackKeysPlayedSince(sinceMs))
        }
        keys
    }

    /**
     * Generates a fresh daily snapshot off the main thread using bounded SQLite aggregations.
     * Never downloads audio or hits remote network APIs to score recommendations.
     */
    suspend fun computeSnapshot(
        scope: RediscoverAccountScope,
        window: RediscoverWindow,
        excludedKeys: Set<String>,
        activeSnoozes: Map<String, Long>,
        currentVideoId: String?,
        currentTrackKey: String?,
        unavailableIds: Set<String>,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): RediscoverSnapshot = withContext(Dispatchers.IO) {
        val cutoffMillis = nowMillis - window.days * RediscoverRanker.DAY_MS
        val date = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val monthDay = "%02d-%02d".format(date.monthValue, date.dayOfMonth)
        val beforeThisYearMs = date.withDayOfYear(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        val includeLocalFlag = if (scope.includeLocal) 1 else 0
        val lbDefaultFlag = if (scope.listenBrainzDefaultServer) 1 else 0
        val lfDefaultFlag = if (scope.libreFmDefaultServer) 1 else 0

        val historyRows = historyDao.getRediscoverCandidates(
            includeLocal = includeLocalFlag,
            lastfmAccount = scope.lastfmUser,
            listenBrainzAccount = scope.listenBrainzAccount,
            listenBrainzUser = scope.listenBrainzUser,
            listenBrainzDefaultServer = lbDefaultFlag,
            libreFmAccount = scope.libreFmAccount,
            libreFmUser = scope.libreFmUser,
            libreFmDefaultServer = lfDefaultFlag,
            ytTakeoutAccount = scope.ytTakeoutAccount,
            maxLastPlayedMs = cutoffMillis,
            limit = MAX_HISTORY_CANDIDATES,
        )
        currentCoroutineContext().ensureActive()

        val onThisDayRows = historyDao.getOnThisDayCandidates(
            includeLocal = includeLocalFlag,
            lastfmAccount = scope.lastfmUser,
            listenBrainzAccount = scope.listenBrainzAccount,
            listenBrainzUser = scope.listenBrainzUser,
            listenBrainzDefaultServer = lbDefaultFlag,
            libreFmAccount = scope.libreFmAccount,
            libreFmUser = scope.libreFmUser,
            libreFmDefaultServer = lfDefaultFlag,
            ytTakeoutAccount = scope.ytTakeoutAccount,
            monthDay = monthDay,
            beforeYearStartMs = beforeThisYearMs,
            limit = MAX_ON_THIS_DAY_CANDIDATES,
        )
        val onThisDayKeys = onThisDayRows.mapTo(HashSet()) { it.trackKey }

        val statsRows = if (scope.includeLocal) {
            statsDao.getRediscoverCandidates(cutoffMillis, MAX_STATS_CANDIDATES)
        } else emptyList()
        val recentKeys = loadRecentKeys(scope, cutoffMillis + 1L)
        val offlineIndex = loadOfflineIndex()
        val likedTracks: List<GeneratedTrack> = runCatching {
            playlistRepository.getLikedSongs()?.tracks.orEmpty()
        }.getOrDefault(emptyList())
        val likedByKey = HashMap<String, GeneratedTrack>(likedTracks.size)
        val likedVideoIds = HashSet<String>(likedTracks.size)
        for (lt in likedTracks) {
            likedByKey[RediscoverRanker.identityKey(lt.name, lt.artist)] = lt
            lt.youtubeVideoIdOrNull()?.let { likedVideoIds += it }
        }
        currentCoroutineContext().ensureActive()

        val candidates = ArrayList<RediscoverCandidate>(historyRows.size + statsRows.size + likedTracks.size)
        val seenLikedKeys = HashSet<String>()

        for (row in historyRows) {
            val idKey = RediscoverRanker.identityKey(row.title, row.artist)
            val liked = likedByKey[idKey]
            if (liked != null) seenLikedKeys += idKey
            val offlinePath = offlineIndex[idKey] ?: offlineIndex[row.trackKey]
            candidates += RediscoverCandidate(
                title = row.title,
                artist = row.artist,
                album = row.album,
                videoId = liked?.youtubeVideoIdOrNull(),
                artworkUrl = liked?.artworkUrl,
                durationMs = row.totalPlayTimeMs.takeIf { row.playCount > 0 }?.div(row.playCount) ?: 0L,
                playCount = row.playCount,
                distinctDays = row.distinctDays,
                totalPlayTimeMs = row.totalPlayTimeMs,
                firstPlayedAtMillis = row.firstPlayedAtMillis,
                lastPlayedAtMillis = row.lastPlayedAtMillis,
                isLiked = liked != null,
                isPlayableOffline = offlinePath != null,
                offlinePath = offlinePath,
                isOnThisDay = row.trackKey in onThisDayKeys,
            )
        }

        for (row in statsRows) {
            val idKey = RediscoverRanker.identityKey(row.title, row.artist)
            val vid = row.videoId?.takeIf(String::isNotBlank)
            val isLiked = (vid != null && vid in likedVideoIds) || idKey in likedByKey
            if (isLiked) seenLikedKeys += idKey
            val offlinePath = offlineIndex[idKey] ?: offlineIndex[row.trackKey]
            candidates += RediscoverCandidate(
                title = row.title,
                artist = row.artist,
                videoId = vid,
                artworkUrl = row.artworkUrl,
                durationMs = if (row.playCount > 0) row.totalPlayTimeMs / row.playCount else 0L,
                playCount = row.playCount.toLong(),
                distinctDays = if (row.lastPlayedAtMillis > 0L) 1L else 0L,
                totalPlayTimeMs = row.totalPlayTimeMs,
                firstPlayedAtMillis = row.lastPlayedAtMillis,
                lastPlayedAtMillis = row.lastPlayedAtMillis,
                isLiked = isLiked,
                isPlayableOffline = offlinePath != null,
                offlinePath = offlinePath,
                isOnThisDay = row.trackKey in onThisDayKeys,
            )
        }

        // Add liked songs with zero historical listens so Ranker isolates them in "Unplayed favourites".
        for (lt in likedTracks) {
            val idKey = RediscoverRanker.identityKey(lt.name, lt.artist)
            if (idKey in seenLikedKeys) continue
            val offlinePath = offlineIndex[idKey] ?: offlineIndex[lt.key]
            candidates += RediscoverCandidate(
                title = lt.name,
                artist = lt.artist,
                album = lt.album.orEmpty(),
                videoId = lt.youtubeVideoIdOrNull(),
                artworkUrl = lt.artworkUrl,
                durationMs = lt.durationMs ?: 0L,
                playCount = 0L,
                distinctDays = 0L,
                lastPlayedAtMillis = 0L,
                isLiked = true,
                isPlayableOffline = offlinePath != null,
                offlinePath = offlinePath,
            )
        }

        val ranked = RediscoverRanker.rank(
            candidates = candidates,
            window = window,
            nowMillis = nowMillis,
            accountFingerprint = scope.fingerprint,
            currentVideoId = currentVideoId,
            currentTrackKey = currentTrackKey,
            recentTrackKeys = recentKeys,
            excludedKeys = excludedKeys,
            activeSnoozes = activeSnoozes,
            unavailableIds = unavailableIds,
            zoneId = zoneId,
        ).copy(includeLocal = scope.includeLocal)

        preferences.saveCache(ranked)
        ranked
    }

    suspend fun loadCachedSnapshot(): RediscoverSnapshot? =
        preferences.settings.first().cachedSnapshot

    suspend fun setWindow(window: RediscoverWindow) = preferences.setWindow(window)
    suspend fun setIncludeLocalHistory(include: Boolean) = preferences.setIncludeLocalHistory(include)
    suspend fun setEnabled(enabled: Boolean) = preferences.setEnabled(enabled)
    suspend fun clearCache() = preferences.clearCache()

    suspend fun hideTrack(track: RediscoverTrack): Boolean {
        val ok = generateRepository.excludeFromRecommendations(track.title, track.artist)
        if (ok) preferences.recordFeedback(track.exclusionKey, "hidden")
        return ok
    }

    suspend fun markNotInterested(track: RediscoverTrack): Boolean {
        val ok = generateRepository.excludeFromRecommendations(track.title, track.artist)
        if (ok) preferences.recordFeedback(track.exclusionKey, "not_interested")
        return ok
    }

    suspend fun snooze30Days(track: RediscoverTrack, nowMillis: Long = System.currentTimeMillis()) {
        preferences.snooze(track.exclusionKey, nowMillis + RediscoverRanker.SNOOZE_DURATION_MS, nowMillis)
    }

    /**
     * Resolves a Rediscover track to a PlayableTrack on user tap only.
     * Never hits the network when offline or when a stored videoId/local file already exists,
     * and validates version compatibility (never substituting e.g. Live for Studio).
     */
    suspend fun resolvePlayable(track: RediscoverTrack): PlayableTrack? = withContext(Dispatchers.IO) {
        if (track.isPlayableOffline && !track.offlinePath.isNullOrBlank()) {
            val uri = track.offlinePath.let {
                if (it.startsWith("content://") || it.startsWith("file://")) it else "file://$it"
            }
            return@withContext PlayableTrack(
                title = track.title,
                artist = track.artist,
                album = track.album,
                artworkUrl = track.artworkUrl,
                videoId = track.videoId,
                playbackUrl = uri,
                durationMs = track.durationMs.takeIf { it > 0L },
            )
        }
        if (!track.videoId.isNullOrBlank()) {
            return@withContext PlayableTrack(
                title = track.title,
                artist = track.artist,
                album = track.album,
                artworkUrl = track.artworkUrl,
                videoId = track.videoId,
                durationMs = track.durationMs.takeIf { it > 0L },
            )
        }
        if (!networkMonitor.isCurrentlyConnected()) return@withContext null

        val hits = try {
            innerTube.searchSongs("${track.title} ${track.artist}", limit = 8)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            return@withContext null
        }
        currentCoroutineContext().ensureActive()
        val expectedArtist = ArtistHelper.primaryArtist(track.artist).ifBlank { track.artist }.lowercase(Locale.ROOT)
        val match = hits.firstOrNull { hit ->
            hit.videoId.isNotBlank() &&
                RediscoverRanker.isCompatibleVersion(track.title, hit.title) &&
                ArtistHelper.primaryArtist(hit.artist).ifBlank { hit.artist }.lowercase(Locale.ROOT) == expectedArtist
        } ?: return@withContext null
        PlayableTrack(
            title = track.title,
            artist = track.artist,
            album = track.album.ifBlank { match.album.orEmpty() },
            artworkUrl = track.artworkUrl ?: match.artworkUrl,
            videoId = match.videoId,
            durationMs = match.durationSeconds?.takeIf { it > 0 }?.times(1_000L) ?: track.durationMs.takeIf { it > 0L },
        )
    }

    companion object {
        const val MAX_HISTORY_CANDIDATES = 400
        const val MAX_STATS_CANDIDATES = 400
        const val MAX_ON_THIS_DAY_CANDIDATES = 40
    }
}
