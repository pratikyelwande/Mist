package com.lastwave.app.data.travel

import com.lastwave.app.data.download.TrackDownloadManager
import com.lastwave.app.data.generate.GeneratedTrack
import com.lastwave.app.data.generate.isLocalAudioPath
import com.lastwave.app.data.local.db.DownloadedTrackDao
import com.lastwave.app.data.localmusic.LocalOfflineRepository
import com.lastwave.app.data.playlist.LIKED_SONGS_MODE
import com.lastwave.app.data.playlist.LOCAL_SONGS_MODE
import com.lastwave.app.data.playlist.PlaylistRepository
import com.lastwave.app.playback.PlayableTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TravelRepository @Inject constructor(
    private val dao: TravelDao,
    private val storage: TravelStorage,
    private val playlistRepository: PlaylistRepository,
    private val localOfflineRepository: LocalOfflineRepository,
    private val downloadedTrackDao: DownloadedTrackDao,
    private val reconciler: TravelExpiryReconciler,
    private val scheduler: TravelExpiryScheduler,
    private val clock: TravelClock,
) {
    fun observeTrips(): Flow<List<TravelTripEntity>> = dao.observeTrips()

    fun observeTripDetail(tripId: String): Flow<TravelTripDetail?> =
        combine(dao.observeTrip(tripId), dao.observeTripTracks(tripId)) { trip, tracks ->
            trip?.let { TravelTripDetail(it, tracks) }
        }

    suspend fun buildPreviewForSavedPlaylist(
        playlistId: Long,
        storageCapBytes: Long = DEFAULT_STORAGE_CAP_BYTES,
    ): TravelTripPreview? = withContext(Dispatchers.IO) {
        val playlist = playlistRepository.getById(playlistId) ?: return@withContext null
        val kind = if (playlist.mode == LIKED_SONGS_MODE) {
            TravelSourceKind.LIKED
        } else {
            TravelSourceKind.SAVED_PLAYLIST
        }
        buildPreviewFromTracks(kind, playlist.id.toString(), playlist.title, playlist.tracks, storageCapBytes)
    }

    suspend fun buildPreviewForOfflinePlaylist(
        offlinePlaylistId: String,
        storageCapBytes: Long = DEFAULT_STORAGE_CAP_BYTES,
    ): TravelTripPreview? = withContext(Dispatchers.IO) {
        localOfflineRepository.awaitLoaded()
        val offline = localOfflineRepository.playlists.value.firstOrNull { it.id == offlinePlaylistId }
            ?: return@withContext null
        val localTracks = playlistRepository.getAll()
            .firstOrNull { it.mode == LOCAL_SONGS_MODE }
            ?.tracks
            .orEmpty()
        val byNormUrl = localTracks.associateBy { LocalOfflineRepository.normalizeUrl(it.url) }
        val tracks = offline.trackUrls.mapNotNull { url -> byNormUrl[LocalOfflineRepository.normalizeUrl(url)] }
        buildPreviewFromTracks(
            TravelSourceKind.LOCAL_OFFLINE_PLAYLIST,
            offline.id,
            offline.name,
            tracks,
            storageCapBytes,
        )
    }

    private suspend fun buildPreviewFromTracks(
        sourceKind: TravelSourceKind,
        sourceId: String,
        sourceTitle: String,
        tracks: List<GeneratedTrack>,
        storageCapBytes: Long,
    ): TravelTripPreview {
        val previewTracks = mutableListOf<TravelPreviewTrack>()
        var localRefs = 0
        var unavailable = 0
        var unsupported = 0

        tracks.forEachIndexed { index, track ->
            val key = TrackDownloadManager.makeDownloadKey(track.name, track.artist)
            val localUrl = track.url?.takeIf { isLocalAudioPath(it) }
            val existingDownload = if (localUrl == null) {
                downloadedTrackDao.findByTrackKey(key)
                    ?: downloadedTrackDao.findByTitleAndArtist(track.name, track.artist)
            } else null

            val candidatePath = localUrl ?: existingDownload?.mediaStoreUri?.takeIf(String::isNotBlank)
                ?: existingDownload?.filePath?.takeIf(String::isNotBlank)
            val origin = when {
                localUrl != null -> TravelAssetOrigin.LOCAL_REFERENCE
                existingDownload != null -> TravelAssetOrigin.PERMANENT_DOWNLOAD_REF
                else -> null
            }

            if (candidatePath != null && origin != null) {
                val probe = storage.probeLocalAudio(candidatePath)
                if (probe == null) {
                    unavailable++
                    previewTracks += TravelPreviewTrack(
                        position = index,
                        title = track.name,
                        artist = track.artist,
                        album = track.album,
                        durationMs = track.durationMs,
                        sourceTrackKey = key,
                        origin = origin,
                        providerId = "local",
                        localUriOrPath = candidatePath,
                        contentKey = "local:$candidatePath",
                        mimeType = null,
                        codec = null,
                        bitDepth = null,
                        sampleRateHz = null,
                        estimatedBytes = 0L,
                        status = TravelTrackStatus.UNAVAILABLE,
                        statusReason = "Local file is missing or unreadable",
                    )
                } else if (!probe.playable) {
                    unsupported++
                    previewTracks += TravelPreviewTrack(
                        position = index,
                        title = track.name,
                        artist = track.artist,
                        album = track.album,
                        durationMs = track.durationMs,
                        sourceTrackKey = key,
                        origin = origin,
                        providerId = "local",
                        localUriOrPath = candidatePath,
                        contentKey = "local:$candidatePath",
                        mimeType = probe.mimeType,
                        codec = probe.codec,
                        bitDepth = probe.bitDepth,
                        sampleRateHz = probe.sampleRateHz,
                        estimatedBytes = 0L,
                        status = TravelTrackStatus.UNSUPPORTED,
                        statusReason = "Format not supported for offline playback",
                    )
                } else {
                    localRefs++
                    previewTracks += TravelPreviewTrack(
                        position = index,
                        title = track.name,
                        artist = track.artist,
                        album = track.album,
                        durationMs = track.durationMs,
                        sourceTrackKey = key,
                        origin = origin,
                        providerId = if (origin == TravelAssetOrigin.LOCAL_REFERENCE) "local" else "download",
                        localUriOrPath = candidatePath,
                        contentKey = "${origin.name.lowercase()}:$candidatePath",
                        mimeType = probe.mimeType,
                        codec = probe.codec,
                        bitDepth = probe.bitDepth,
                        sampleRateHz = probe.sampleRateHz,
                        estimatedBytes = 0L, // Existing local files are referenced, never duplicated.
                        status = TravelTrackStatus.READY,
                    )
                }
            } else {
                unavailable++
                previewTracks += TravelPreviewTrack(
                    position = index,
                    title = track.name,
                    artist = track.artist,
                    album = track.album,
                    durationMs = track.durationMs,
                    sourceTrackKey = key,
                    origin = null,
                    providerId = null,
                    localUriOrPath = null,
                    contentKey = null,
                    mimeType = null,
                    codec = null,
                    bitDepth = null,
                    sampleRateHz = null,
                    estimatedBytes = 0L,
                    status = TravelTrackStatus.UNAVAILABLE,
                    statusReason = "Online-only track; requires an approved download provider",
                )
            }
        }

        val freeBytes = storage.freeBytes()
        return TravelTripPreview(
            sourceKind = sourceKind,
            sourceId = sourceId,
            sourceTitle = sourceTitle,
            tracks = previewTracks,
            alreadyLocalRefCount = localRefs,
            eligibleManagedCount = 0, // Phase A has no remote provider downloader yet.
            unavailableCount = unavailable,
            unsupportedCount = unsupported,
            estimatedManagedBytes = 0L,
            freeBytes = freeBytes,
            safetyMarginBytes = storage.safetyMarginBytes(freeBytes),
            storageCapBytes = storageCapBytes,
        )
    }

    suspend fun createTrip(
        preview: TravelTripPreview,
        name: String,
        expiresAtMs: Long,
        displayTimeZoneId: String,
        qualityPolicy: TravelQualityPolicy = TravelQualityPolicy.ORIGINAL_BEST,
        wifiOnly: Boolean = true,
        storageCapBytes: Long = preview.storageCapBytes,
    ): TravelTripEntity = withContext(Dispatchers.IO) {
        val now = clock.nowMs()
        require(expiresAtMs > now) { "Expiry deadline must be in the future" }
        val tripId = UUID.randomUUID().toString()
        val trip = TravelTripEntity(
            tripId = tripId,
            name = name.trim().ifBlank { preview.sourceTitle },
            sourceKind = preview.sourceKind.name,
            sourceId = preview.sourceId,
            status = TravelTripStatus.ACTIVE.name,
            qualityPolicy = qualityPolicy.name,
            wifiOnly = wifiOnly,
            storageCapBytes = storageCapBytes,
            createdAtMs = now,
            expiresAtMs = expiresAtMs,
            displayTimeZoneId = displayTimeZoneId,
        )

        val assetsToInsert = mutableListOf<TravelAssetEntity>()
        val tripTracks = mutableListOf<TravelTripTrackEntity>()
        val seenKeys = mutableMapOf<String, String>()

        for (item in preview.tracks) {
            val contentKey = item.contentKey
            val localPath = item.localUriOrPath
            val origin = item.origin
            var assetId: String? = null
            if (contentKey != null && localPath != null && origin != null && item.status == TravelTrackStatus.READY) {
                assetId = seenKeys[contentKey] ?: dao.findAssetByContentKey(contentKey)?.assetId ?: UUID.randomUUID().toString().also { newId ->
                    seenKeys[contentKey] = newId
                    assetsToInsert += TravelAssetEntity(
                        assetId = newId,
                        contentKey = contentKey,
                        origin = origin.name,
                        providerId = item.providerId ?: "local",
                        localUriOrPath = localPath,
                        mimeType = item.mimeType,
                        codec = item.codec,
                        bitDepth = item.bitDepth,
                        sampleRateHz = item.sampleRateHz,
                        expectedBytes = item.estimatedBytes.takeIf { it > 0L },
                        actualBytes = 0L,
                        rightsNote = "Existing local file reference",
                        permanentKeep = false,
                        state = TravelAssetState.READY.name,
                        createdAtMs = now,
                        lastVerifiedAtMs = now,
                    )
                }
            }
            tripTracks += TravelTripTrackEntity(
                tripId = tripId,
                position = item.position,
                trackTitle = item.title,
                trackArtist = item.artist,
                trackAlbum = item.album,
                durationMs = item.durationMs,
                sourceTrackKey = item.sourceTrackKey,
                assetId = assetId,
                itemStatus = item.status.name,
                failureReason = item.statusReason,
            )
        }

        dao.createTripSnapshot(trip, assetsToInsert, tripTracks)
        scheduler.scheduleNextExpiry(dao.getNextActiveExpiryMs(now), now)
        trip
    }

    /** Phase A helper for tests/isolation: copies original local fixture files into `filesDir/travel_media/`. */
    internal suspend fun createTripFromManagedFixtures(
        name: String,
        fixtures: List<Triple<String, String, File>>,
        expiresAtMs: Long,
        displayTimeZoneId: String,
        contentKeyPrefix: String = "fixture",
    ): TravelTripEntity = withContext(Dispatchers.IO) {
        val now = clock.nowMs()
        val tripId = UUID.randomUUID().toString()
        val trip = TravelTripEntity(
            tripId = tripId,
            name = name,
            sourceKind = TravelSourceKind.SAVED_PLAYLIST.name,
            sourceId = "fixture:$tripId",
            status = TravelTripStatus.ACTIVE.name,
            qualityPolicy = TravelQualityPolicy.ORIGINAL_BEST.name,
            wifiOnly = true,
            storageCapBytes = DEFAULT_STORAGE_CAP_BYTES,
            createdAtMs = now,
            expiresAtMs = expiresAtMs,
            displayTimeZoneId = displayTimeZoneId,
        )
        val assets = mutableListOf<TravelAssetEntity>()
        val tracks = mutableListOf<TravelTripTrackEntity>()
        fixtures.forEachIndexed { idx, (title, artist, file) ->
            val key = "$contentKeyPrefix:${file.name}:${file.length()}"
            val existing = dao.findAssetByContentKey(key)
            val assetId = existing?.takeIf { it.state != TravelAssetState.DELETED.name }?.assetId ?: run {
                val newId = UUID.randomUUID().toString()
                val copied = storage.copyIntoManagedStorage(file, newId, file.extension)
                    ?: return@forEachIndexed
                assets += TravelAssetEntity(
                    assetId = newId,
                    contentKey = key,
                    origin = TravelAssetOrigin.TRIP_OWNED.name,
                    providerId = "fixture",
                    localUriOrPath = copied.absolutePath,
                    mimeType = TravelStorage.mimeForExtension(file.extension),
                    codec = file.extension.uppercase(),
                    expectedBytes = copied.length(),
                    actualBytes = copied.length(),
                    sha256 = storage.sha256Hex(copied),
                    rightsNote = "Original test fixture",
                    permanentKeep = false,
                    state = TravelAssetState.READY.name,
                    createdAtMs = now,
                    lastVerifiedAtMs = now,
                )
                newId
            }
            tracks += TravelTripTrackEntity(
                tripId = tripId,
                position = idx,
                trackTitle = title,
                trackArtist = artist,
                trackAlbum = null,
                durationMs = null,
                sourceTrackKey = TrackDownloadManager.makeDownloadKey(title, artist),
                assetId = assetId,
                itemStatus = TravelTrackStatus.READY.name,
                bytesDownloaded = file.length(),
                totalBytes = file.length(),
            )
        }
        dao.createTripSnapshot(trip, assets, tracks)
        scheduler.scheduleNextExpiry(dao.getNextActiveExpiryMs(now), now)
        trip
    }

    suspend fun pauseTrip(tripId: String) = withContext(Dispatchers.IO) {
        val trip = dao.getTripById(tripId) ?: return@withContext
        if (trip.status == TravelTripStatus.ACTIVE.name || trip.status == TravelTripStatus.PREPARING.name) {
            dao.updateTripStatus(tripId, TravelTripStatus.PAUSED.name)
        }
    }

    suspend fun resumeTrip(tripId: String) = withContext(Dispatchers.IO) {
        val trip = dao.getTripById(tripId) ?: return@withContext
        if (trip.status == TravelTripStatus.PAUSED.name && trip.expiresAtMs > clock.nowMs()) {
            dao.updateTripStatus(tripId, TravelTripStatus.ACTIVE.name)
        }
    }

    suspend fun extendTrip(tripId: String, newExpiresAtMs: Long): Boolean = withContext(Dispatchers.IO) {
        val now = clock.nowMs()
        if (newExpiresAtMs <= now) return@withContext false
        val updated = dao.extendTrip(tripId, newExpiresAtMs) > 0
        if (updated) scheduler.scheduleNextExpiry(dao.getNextActiveExpiryMs(now), now)
        updated
    }

    suspend fun endTripEarly(tripId: String): TravelCleanupSummary = withContext(Dispatchers.IO) {
        dao.updateTripStatus(tripId, TravelTripStatus.EXPIRED.name)
        reconciler.reconcileNow(scheduleNext = true)
    }

    suspend fun cancelTrip(tripId: String): TravelCleanupSummary = withContext(Dispatchers.IO) {
        dao.updateTripStatus(tripId, TravelTripStatus.CANCELLED.name)
        reconciler.reconcileNow(scheduleNext = true)
    }

    suspend fun keepTrackOffline(tripId: String, position: Int): Boolean = withContext(Dispatchers.IO) {
        dao.keepTrackOfflineTx(tripId, position)
    }

    suspend fun keepTripOffline(tripId: String): Int = withContext(Dispatchers.IO) {
        dao.keepTripOfflineTx(tripId)
    }

    suspend fun prioritizeTrack(tripId: String, position: Int) = withContext(Dispatchers.IO) {
        val nextRank = dao.getMaxPriorityRank(tripId) + 1
        dao.updateTrackPriority(tripId, position, nextRank)
    }

    /** Returns only verified, ready local tracks for strict offline playback (never streams). */
    suspend fun buildPlayableQueue(tripId: String): List<PlayableTrack> = withContext(Dispatchers.IO) {
        val trip = dao.getTripById(tripId) ?: return@withContext emptyList()
        if (trip.status !in ACTIVE_PLAYABLE_STATUSES || trip.expiresAtMs <= clock.nowMs()) {
            return@withContext emptyList()
        }
        dao.getTripTracksWithAssets(tripId).mapNotNull { row ->
            val asset = row.asset ?: return@mapNotNull null
            if (!row.isPlayableNow) return@mapNotNull null
            PlayableTrack(
                title = row.track.trackTitle,
                artist = row.track.trackArtist,
                album = row.track.trackAlbum,
                playbackUrl = asset.localUriOrPath,
                playbackMimeType = asset.mimeType,
                durationMs = row.track.durationMs,
                travelAssetId = asset.assetId,
            )
        }
    }

    companion object {
        const val DEFAULT_STORAGE_CAP_BYTES = 2L * 1024 * 1024 * 1024
        private val ACTIVE_PLAYABLE_STATUSES = setOf(
            TravelTripStatus.PREPARING.name,
            TravelTripStatus.ACTIVE.name,
            TravelTripStatus.PAUSED.name,
        )
    }
}
