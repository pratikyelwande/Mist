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
    private val transferProvider: TravelTransferProvider,
    private val transferScheduler: TravelTransferScheduler,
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
        qualityPolicy: TravelQualityPolicy = TravelQualityPolicy.ORIGINAL_BEST,
    ): TravelTripPreview? = withContext(Dispatchers.IO) {
        val playlist = playlistRepository.getById(playlistId) ?: return@withContext null
        val kind = if (playlist.mode == LIKED_SONGS_MODE) {
            TravelSourceKind.LIKED
        } else {
            TravelSourceKind.SAVED_PLAYLIST
        }
        buildPreviewFromTracks(
            sourceKind = kind,
            sourceId = playlist.id.toString(),
            sourceTitle = playlist.title,
            tracks = playlist.tracks,
            storageCapBytes = storageCapBytes,
            qualityPolicy = qualityPolicy,
        )
    }

    suspend fun buildPreviewForOfflinePlaylist(
        offlinePlaylistId: String,
        storageCapBytes: Long = DEFAULT_STORAGE_CAP_BYTES,
        qualityPolicy: TravelQualityPolicy = TravelQualityPolicy.ORIGINAL_BEST,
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
            sourceKind = TravelSourceKind.LOCAL_OFFLINE_PLAYLIST,
            sourceId = offline.id,
            sourceTitle = offline.name,
            tracks = tracks,
            storageCapBytes = storageCapBytes,
            qualityPolicy = qualityPolicy,
        )
    }

    suspend fun buildPreviewForSingleTrack(
        track: GeneratedTrack,
        storageCapBytes: Long = DEFAULT_STORAGE_CAP_BYTES,
        qualityPolicy: TravelQualityPolicy = TravelQualityPolicy.ORIGINAL_BEST,
    ): TravelTripPreview = withContext(Dispatchers.IO) {
        val sourceId = TrackDownloadManager.makeDownloadKey(track.name, track.artist)
        buildPreviewFromTracks(
            sourceKind = TravelSourceKind.SINGLE_TRACK,
            sourceId = sourceId,
            sourceTitle = track.name,
            tracks = listOf(track),
            storageCapBytes = storageCapBytes,
            qualityPolicy = qualityPolicy,
        )
    }

    private suspend fun buildPreviewFromTracks(
        sourceKind: TravelSourceKind,
        sourceId: String,
        sourceTitle: String,
        tracks: List<GeneratedTrack>,
        storageCapBytes: Long,
        qualityPolicy: TravelQualityPolicy,
    ): TravelTripPreview {
        val previewTracks = mutableListOf<TravelPreviewTrack>()
        var localRefs = 0
        var eligibleManaged = 0
        var unavailable = 0
        var unsupported = 0
        var estimatedBytes = 0L
        var hasMultipleQualities = false
        var losslessUnavailableCount = 0
        val countedManagedKeys = mutableSetOf<String>()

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
                val offer = runCatching { transferProvider.resolveOffer(track) }.getOrNull()
                val rendition = offer?.pickRendition(qualityPolicy)
                if (offer != null && rendition != null) {
                    if (offer.hasMultipleRenditions) hasMultipleQualities = true
                    val losslessMissing = qualityPolicy == TravelQualityPolicy.ORIGINAL_BEST && !offer.hasLossless
                    if (losslessMissing) losslessUnavailableCount++
                    val existingAsset = dao.findAssetByContentKey(offer.contentKey)
                    val alreadyReady = existingAsset != null &&
                        existingAsset.state == TravelAssetState.READY.name &&
                        File(existingAsset.localUriOrPath).isFile
                    val itemBytes = if (alreadyReady) 0L else (rendition.sizeBytes ?: 0L)
                    if (!alreadyReady && countedManagedKeys.add(offer.contentKey)) {
                        estimatedBytes += itemBytes
                    }
                    if (alreadyReady) {
                        localRefs++
                    } else {
                        eligibleManaged++
                    }
                    previewTracks += TravelPreviewTrack(
                        position = index,
                        title = track.name.ifBlank { offer.title },
                        artist = track.artist.ifBlank { offer.artist },
                        album = track.album,
                        durationMs = track.durationMs,
                        sourceTrackKey = key,
                        origin = TravelAssetOrigin.TRIP_OWNED,
                        providerId = offer.providerId,
                        localUriOrPath = if (alreadyReady) existingAsset?.localUriOrPath else null,
                        contentKey = offer.contentKey,
                        mimeType = rendition.mimeType,
                        codec = rendition.codec,
                        bitDepth = rendition.bitDepth,
                        sampleRateHz = rendition.sampleRateHz,
                        estimatedBytes = itemBytes,
                        status = if (alreadyReady) TravelTrackStatus.READY else TravelTrackStatus.PENDING,
                        statusReason = if (losslessMissing && !alreadyReady) {
                            "Lossless unavailable — lossy ${rendition.codec} available"
                        } else null,
                        expectedChecksum = rendition.checksumSpec,
                        rightsNote = rendition.rightsNote,
                        losslessUnavailable = losslessMissing && !alreadyReady,
                        hasMultipleRenditions = offer.hasMultipleRenditions,
                        extension = rendition.extension,
                    )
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
                        statusReason = "Online-only track; not available from an approved offline provider",
                    )
                }
            }
        }

        val freeBytes = storage.freeBytes()
        return TravelTripPreview(
            sourceKind = sourceKind,
            sourceId = sourceId,
            sourceTitle = sourceTitle,
            tracks = previewTracks,
            alreadyLocalRefCount = localRefs,
            eligibleManagedCount = eligibleManaged,
            unavailableCount = unavailable,
            unsupportedCount = unsupported,
            estimatedManagedBytes = estimatedBytes,
            freeBytes = freeBytes,
            safetyMarginBytes = storage.safetyMarginBytes(freeBytes),
            storageCapBytes = storageCapBytes,
            hasMultipleQualities = hasMultipleQualities,
            losslessUnavailableCount = losslessUnavailableCount,
            qualityPolicy = qualityPolicy,
        )
    }

    suspend fun createTrip(
        preview: TravelTripPreview,
        name: String,
        expiresAtMs: Long,
        displayTimeZoneId: String,
        qualityPolicy: TravelQualityPolicy = preview.qualityPolicy,
        wifiOnly: Boolean = true,
        storageCapBytes: Long = preview.storageCapBytes,
    ): TravelTripEntity = withContext(Dispatchers.IO) {
        val now = clock.nowMs()
        require(expiresAtMs > now) { "Expiry deadline must be in the future" }
        val tripId = UUID.randomUUID().toString()
        val hasPendingDownloads = preview.tracks.any {
            it.status == TravelTrackStatus.PENDING && it.contentKey != null
        }
        val trip = TravelTripEntity(
            tripId = tripId,
            name = name.trim().ifBlank { preview.sourceTitle },
            sourceKind = preview.sourceKind.name,
            sourceId = preview.sourceId,
            status = if (hasPendingDownloads) TravelTripStatus.PREPARING.name else TravelTripStatus.ACTIVE.name,
            qualityPolicy = qualityPolicy.name,
            wifiOnly = wifiOnly,
            storageCapBytes = storageCapBytes,
            createdAtMs = now,
            expiresAtMs = expiresAtMs,
            displayTimeZoneId = displayTimeZoneId,
        )

        val assetsToInsert = mutableListOf<TravelAssetEntity>()
        val assetsToReuse = mutableListOf<TravelAssetEntity>()
        val tripTracks = mutableListOf<TravelTripTrackEntity>()
        val seenKeys = mutableMapOf<String, String>()

        for (item in preview.tracks) {
            val contentKey = item.contentKey
            val origin = item.origin
            var assetId: String? = null
            var effectiveStatus = item.status
            var bytesDownloaded = 0L
            var totalBytes = item.estimatedBytes.takeIf { it > 0L }

            if (contentKey != null && origin != null &&
                (item.status == TravelTrackStatus.READY || item.status == TravelTrackStatus.PENDING)
            ) {
                val cachedId = seenKeys[contentKey]
                if (cachedId != null) {
                    assetId = cachedId
                } else {
                    val existing = dao.findAssetByContentKey(contentKey)
                    val targetPathForNew: (String) -> String = { id ->
                        item.localUriOrPath ?: storage.targetFileFor(id, item.extension).absolutePath
                    }
                    when {
                        existing != null && existing.state != TravelAssetState.DELETED.name -> {
                            assetId = existing.assetId
                            seenKeys[contentKey] = existing.assetId
                            if (existing.state == TravelAssetState.READY.name) {
                                effectiveStatus = TravelTrackStatus.READY
                                bytesDownloaded = existing.actualBytes
                                totalBytes = existing.actualBytes.takeIf { it > 0L } ?: totalBytes
                            }
                        }
                        existing != null -> {
                            val reused = TravelAssetEntity(
                                assetId = existing.assetId,
                                contentKey = contentKey,
                                origin = origin.name,
                                providerId = item.providerId ?: "local",
                                localUriOrPath = targetPathForNew(existing.assetId),
                                mimeType = item.mimeType,
                                codec = item.codec,
                                bitDepth = item.bitDepth,
                                sampleRateHz = item.sampleRateHz,
                                expectedBytes = item.estimatedBytes.takeIf { it > 0L },
                                actualBytes = 0L,
                                sha256 = item.expectedChecksum,
                                rightsNote = item.rightsNote ?: "Existing local file reference",
                                permanentKeep = false,
                                state = if (item.status == TravelTrackStatus.READY) {
                                    TravelAssetState.READY.name
                                } else {
                                    TravelAssetState.PENDING.name
                                },
                                createdAtMs = now,
                                lastVerifiedAtMs = if (item.status == TravelTrackStatus.READY) now else null,
                            )
                            assetId = reused.assetId
                            seenKeys[contentKey] = reused.assetId
                            assetsToReuse += reused
                        }
                        else -> {
                            val newId = UUID.randomUUID().toString()
                            val created = TravelAssetEntity(
                                assetId = newId,
                                contentKey = contentKey,
                                origin = origin.name,
                                providerId = item.providerId ?: "local",
                                localUriOrPath = targetPathForNew(newId),
                                mimeType = item.mimeType,
                                codec = item.codec,
                                bitDepth = item.bitDepth,
                                sampleRateHz = item.sampleRateHz,
                                expectedBytes = item.estimatedBytes.takeIf { it > 0L },
                                actualBytes = 0L,
                                sha256 = item.expectedChecksum,
                                rightsNote = item.rightsNote ?: "Existing local file reference",
                                permanentKeep = false,
                                state = if (item.status == TravelTrackStatus.READY) {
                                    TravelAssetState.READY.name
                                } else {
                                    TravelAssetState.PENDING.name
                                },
                                createdAtMs = now,
                                lastVerifiedAtMs = if (item.status == TravelTrackStatus.READY) now else null,
                            )
                            assetId = newId
                            seenKeys[contentKey] = newId
                            assetsToInsert += created
                        }
                    }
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
                itemStatus = effectiveStatus.name,
                failureReason = item.statusReason,
                bytesDownloaded = bytesDownloaded,
                totalBytes = totalBytes,
            )
        }

        dao.createTripSnapshot(trip, assetsToInsert, tripTracks, assetsToReuse)
        scheduler.scheduleNextExpiry(dao.getNextActiveExpiryMs(now), now)
        if (hasPendingDownloads) {
            transferScheduler.enqueueTransfer(tripId, wifiOnly, preview.estimatedManagedBytes)
        }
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
        val reusedAssets = mutableListOf<TravelAssetEntity>()
        val tracks = mutableListOf<TravelTripTrackEntity>()
        fixtures.forEachIndexed { idx, (title, artist, file) ->
            val key = "$contentKeyPrefix:${file.name}:${file.length()}"
            val existing = dao.findAssetByContentKey(key)
            val assetId = when {
                existing != null && existing.state != TravelAssetState.DELETED.name -> existing.assetId
                existing != null -> {
                    val copied = storage.copyIntoManagedStorage(file, existing.assetId, file.extension)
                        ?: return@forEachIndexed
                    reusedAssets += TravelAssetEntity(
                        assetId = existing.assetId,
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
                    existing.assetId
                }
                else -> {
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
        dao.createTripSnapshot(trip, assets, tracks, reusedAssets)
        scheduler.scheduleNextExpiry(dao.getNextActiveExpiryMs(now), now)
        trip
    }

    suspend fun pauseTrip(tripId: String) = withContext(Dispatchers.IO) {
        val trip = dao.getTripById(tripId) ?: return@withContext
        if (trip.status == TravelTripStatus.ACTIVE.name || trip.status == TravelTripStatus.PREPARING.name) {
            dao.updateTripStatus(tripId, TravelTripStatus.PAUSED.name)
            transferScheduler.cancelTransfer(tripId)
        }
    }

    suspend fun resumeTrip(tripId: String) = withContext(Dispatchers.IO) {
        val trip = dao.getTripById(tripId) ?: return@withContext
        if (trip.status == TravelTripStatus.PAUSED.name && trip.expiresAtMs > clock.nowMs()) {
            val pending = dao.countPendingManagedTracks(tripId)
            dao.updateTripStatus(
                tripId,
                if (pending > 0) TravelTripStatus.PREPARING.name else TravelTripStatus.ACTIVE.name,
            )
            if (pending > 0) {
                transferScheduler.enqueueTransfer(tripId, trip.wifiOnly)
            }
        }
    }

    suspend fun retryFailedTracks(tripId: String): Int = withContext(Dispatchers.IO) {
        val trip = dao.getTripById(tripId) ?: return@withContext 0
        if (trip.status !in ACTIVE_PLAYABLE_STATUSES || trip.expiresAtMs <= clock.nowMs()) return@withContext 0
        val count = dao.retryFailedForTripTx(tripId)
        if (count > 0) {
            dao.updateTripStatus(tripId, TravelTripStatus.PREPARING.name)
            transferScheduler.enqueueTransfer(tripId, trip.wifiOnly)
        }
        count
    }

    suspend fun extendTrip(tripId: String, newExpiresAtMs: Long): Boolean = withContext(Dispatchers.IO) {
        val now = clock.nowMs()
        if (newExpiresAtMs <= now) return@withContext false
        val updated = dao.extendTrip(tripId, newExpiresAtMs) > 0
        if (updated) scheduler.scheduleNextExpiry(dao.getNextActiveExpiryMs(now), now)
        updated
    }

    suspend fun endTripEarly(tripId: String): TravelCleanupSummary = withContext(Dispatchers.IO) {
        transferScheduler.cancelTransfer(tripId)
        dao.updateTripStatus(tripId, TravelTripStatus.EXPIRED.name)
        reconciler.reconcileNow(scheduleNext = true)
    }

    suspend fun cancelTrip(tripId: String): TravelCleanupSummary = withContext(Dispatchers.IO) {
        transferScheduler.cancelTransfer(tripId)
        dao.updateTripStatus(tripId, TravelTripStatus.CANCELLED.name)
        reconciler.reconcileNow(scheduleNext = true)
    }

    suspend fun removeEndedTrip(tripId: String): Boolean = withContext(Dispatchers.IO) {
        val trip = dao.getTripById(tripId) ?: return@withContext false
        if (trip.status != TravelTripStatus.CLEANED.name && trip.status != TravelTripStatus.CANCELLED.name) {
            return@withContext false
        }
        dao.deleteTripById(tripId)
        true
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
            val path = asset.localUriOrPath
            if (!path.startsWith("content://")) {
                val filePath = if (path.startsWith("file://")) android.net.Uri.parse(path).path.orEmpty() else path
                if (!File(filePath).isFile) return@mapNotNull null
            }
            PlayableTrack(
                title = row.track.trackTitle,
                artist = row.track.trackArtist,
                album = row.track.trackAlbum,
                playbackUrl = path,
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
