package com.lastwave.app.data.travel

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.lastwave.app.data.download.TrackDownloadManager
import com.lastwave.app.data.lossless.LosslessMusicApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class TravelTransferProgress(
    val tripId: String,
    val tripName: String,
    val currentTrackTitle: String,
    val completedTracks: Int,
    val totalTracks: Int,
    val downloadedBytes: Long,
    val totalBytes: Long?,
)

enum class TravelTransferResult {
    COMPLETED,
    PAUSED,
    WAITING_FOR_WIFI,
    LOW_STORAGE,
    EXPIRED_OR_CANCELLED,
    FAILED,
}

/** Both the app downloader and resumable provider transfers commit only to managed storage. */
@Singleton
class TravelTransferRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: TravelDao,
    private val storage: TravelStorage,
    private val provider: TravelTransferProvider,
    private val httpClient: OkHttpClient,
    private val clock: TravelClock,
    private val downloadManager: TrackDownloadManager,
) {
    // Trips can share an asset. Only one worker may write its staging file at a time.
    private val assetLocks = Array(32) { Mutex() }
    private var unmeteredChecker: () -> Boolean = ::isDeviceUnmetered

    /** Test hook to deterministically simulate metered/unmetered connectivity. */
    internal constructor(
        context: Context,
        dao: TravelDao,
        storage: TravelStorage,
        provider: TravelTransferProvider,
        httpClient: OkHttpClient,
        clock: TravelClock,
        downloadManager: TrackDownloadManager,
        testUnmeteredChecker: () -> Boolean,
    ) : this(context, dao, storage, provider, httpClient, clock, downloadManager) {
        unmeteredChecker = testUnmeteredChecker
    }

    suspend fun runTripTransfers(
        tripId: String,
        onProgress: (TravelTransferProgress) -> Unit = {},
    ): TravelTransferResult = withContext(Dispatchers.IO) {
        val trip = dao.getTripById(tripId) ?: return@withContext TravelTransferResult.EXPIRED_OR_CANCELLED
        if (isEndedOrExpired(trip)) return@withContext TravelTransferResult.EXPIRED_OR_CANCELLED
        if (trip.status == TravelTripStatus.PAUSED.name) return@withContext TravelTransferResult.PAUSED

        val rows = dao.getPendingTracksByPriority(tripId)
        var completed = 0
        var anyFailed = false
        for (row in rows) {
            currentCoroutineContext().ensureActive()
            val assetId = row.track.assetId ?: continue
            val lock = assetLocks[assetId.hashCode().and(Int.MAX_VALUE) % assetLocks.size]
            val outcome = lock.withLock {
                // The initial snapshot may predate another trip or a duplicate earlier in this playlist.
                val asset = dao.getAssetById(assetId) ?: return@withLock TravelTransferResult.FAILED
                if (asset.origin != TravelAssetOrigin.TRIP_OWNED.name && asset.origin != TravelAssetOrigin.FIXTURE.name) {
                    return@withLock TravelTransferResult.FAILED
                }
                if (asset.state == TravelAssetState.READY.name && File(asset.localUriOrPath).isFile) {
                    dao.updateTrackTransferState(
                        tripId, row.track.position, TravelTrackStatus.READY.name, null, asset.actualBytes, asset.actualBytes,
                    )
                    TravelTransferResult.COMPLETED
                } else {
                    downloadSingleAsset(trip, row.track, asset) { written, total ->
                        onProgress(TravelTransferProgress(tripId, trip.name, row.track.trackTitle, completed, rows.size, written, total))
                    }
                }
            }
            when (outcome) {
                TravelTransferResult.COMPLETED -> completed++
                TravelTransferResult.FAILED -> anyFailed = true
                else -> return@withContext outcome
            }
        }

        val latestTrip = dao.getTripById(tripId)
        if (latestTrip != null && !isEndedOrExpired(latestTrip) && latestTrip.status == TravelTripStatus.PREPARING.name) {
            dao.updateTripStatus(tripId, TravelTripStatus.ACTIVE.name)
        }
        if (anyFailed) TravelTransferResult.FAILED else TravelTransferResult.COMPLETED
    }

    private class TransferStopped(val result: TravelTransferResult, reason: String? = null) : Exception(reason)

    private suspend fun checkTransfer(tripId: String, requiredBytes: Long) {
        val latest = dao.getTripById(tripId)
        when {
            latest == null || isEndedOrExpired(latest) ->
                throw TransferStopped(TravelTransferResult.EXPIRED_OR_CANCELLED)
            latest.status == TravelTripStatus.PAUSED.name ->
                throw TransferStopped(TravelTransferResult.PAUSED)
            latest.wifiOnly && !unmeteredChecker() ->
                throw TransferStopped(TravelTransferResult.WAITING_FOR_WIFI, "Waiting for Wi-Fi")
            !storage.hasSufficientSpace(requiredBytes) ->
                throw TransferStopped(TravelTransferResult.LOW_STORAGE, "Paused due to low storage")
        }
    }

    private suspend fun downloadSingleAsset(
        trip: TravelTripEntity,
        track: TravelTripTrackEntity,
        asset: TravelAssetEntity,
        onProgress: (Long, Long?) -> Unit,
    ): TravelTransferResult {
        val tripId = trip.tripId
        val policy = runCatching { TravelQualityPolicy.valueOf(trip.qualityPolicy) }
            .getOrDefault(TravelQualityPolicy.ORIGINAL_BEST)
        val useTrackDownload = asset.providerId == TravelTrackDownload.PROVIDER_ID
        val remaining = trip.storageCapBytes - dao.readyManagedBytes(tripId)
        var partial = asset.partialPath?.takeIf(storage::isOwnedManagedPath)?.let(::File)
        var expected = if (useTrackDownload) null else asset.expectedBytes

        fun checkCap(bytes: Long) {
            if (bytes > remaining) throw IOException("Track exceeds the remaining trip storage cap")
        }

        try {
            checkTransfer(tripId, SAFETY_CHUNK_BYTES)
            val rendition = if (useTrackDownload) null else {
                provider.resolveRenditionForContentKey(asset.contentKey, policy)
                    ?: throw IOException("Source unavailable or license no longer allows offline download")
            }
            val part = storage.partialFileFor(asset.assetId, rendition?.extension)
            partial = part
            if (rendition?.resumable != true) part.delete()
            val existing = part.length()
            expected = rendition?.sizeBytes ?: expected
            checkCap(expected ?: existing)
            checkTransfer(tripId, expected?.let { (it - existing).coerceAtLeast(0L) } ?: SAFETY_CHUNK_BYTES)
            dao.updateAssetTransferProgress(
                asset.assetId, TravelAssetState.TRANSFERRING.name, part.absolutePath, expected, existing,
            )
            var lastReported = existing
            suspend fun report(written: Long, total: Long?) {
                checkCap(written)
                if (written - lastReported < CHECK_INTERVAL_BYTES && total != written) return
                lastReported = written
                checkTransfer(tripId, SAFETY_CHUNK_BYTES)
                dao.updateAssetTransferProgress(
                    asset.assetId, TravelAssetState.TRANSFERRING.name, part.absolutePath, total, written,
                )
                dao.updateTrackTransferState(tripId, track.position, TravelTrackStatus.PENDING.name, null, written, total)
                onProgress(written, total)
            }

            val extension = if (rendition == null) {
                downloadManager.downloadTemporaryTrack(
                    title = track.trackTitle,
                    artist = track.trackArtist,
                    album = track.trackAlbum,
                    videoId = TravelTrackDownload.videoId(asset.contentKey),
                    durationMs = track.durationMs,
                    quality = when (policy) {
                        TravelQualityPolicy.ORIGINAL_BEST -> LosslessMusicApi.QUALITY_MAX_HI_RES
                        TravelQualityPolicy.DATA_SAVER -> LosslessMusicApi.QUALITY_DATA_SAVER
                    },
                    target = part,
                    onProgress = ::report,
                )
            } else {
                downloadRendition(rendition, part, expected, ::report)
                rendition.extension
            }
            val bytes = part.length()
            checkCap(bytes)
            if (expected != null && bytes != expected) throw IOException("Incomplete file size")
            if (!storage.verifyChecksum(part, rendition?.checksumSpec ?: asset.sha256)) {
                part.delete()
                throw IOException("Checksum verification failed")
            }

            val target = storage.targetFileFor(asset.assetId, extension)
            val hash = storage.sha256Hex(part)
            checkTransfer(tripId, 0L)
            // Once renamed, cleanup needs the final path even if Android stops the worker.
            withContext(NonCancellable) {
                if (!storage.commitPartial(part, target)) {
                    part.delete()
                    throw IOException("Could not finalize downloaded file")
                }
                val probe = storage.probeLocalAudio(target.absolutePath)
                dao.promoteAssetReady(
                    assetId = asset.assetId,
                    localUriOrPath = target.absolutePath,
                    actualBytes = bytes,
                    sha256 = hash,
                    mimeType = probe?.mimeType ?: rendition?.mimeType,
                    codec = probe?.codec ?: rendition?.codec,
                    bitDepth = probe?.bitDepth ?: rendition?.bitDepth,
                    sampleRateHz = probe?.sampleRateHz ?: rendition?.sampleRateHz,
                    verifiedAtMs = clock.nowMs(),
                )
                dao.updateTrackTransferState(tripId, track.position, TravelTrackStatus.READY.name, null, bytes, bytes)
            }
            return TravelTransferResult.COMPLETED
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val result = (error as? TransferStopped)?.result ?: TravelTransferResult.FAILED
            if (result == TravelTransferResult.EXPIRED_OR_CANCELLED) {
                partial?.delete()
                return result
            }
            val failed = result == TravelTransferResult.FAILED
            val retained = partial?.takeIf { !useTrackDownload && it.isFile }
            val bytes = retained?.length() ?: 0L
            dao.updateAssetTransferProgress(
                asset.assetId, if (failed) TravelAssetState.FAILED.name else TravelAssetState.PENDING.name,
                retained?.absolutePath, expected, bytes,
            )
            dao.updateTrackTransferState(
                tripId, track.position, if (failed) TravelTrackStatus.FAILED.name else TravelTrackStatus.PENDING.name,
                error.message, bytes, expected,
            )
            return result
        } finally {
            // The next attempt can resolve to a different recording format or quality.
            if (useTrackDownload) partial?.delete()
        }
    }

    private suspend fun downloadRendition(
        rendition: TravelTransferRendition,
        part: File,
        expected: Long?,
        report: suspend (Long, Long?) -> Unit,
    ) {
        val existing = part.length()
        val request = Request.Builder().url(rendition.downloadUrl).apply {
            if (existing > 0L) header("Range", "bytes=$existing-")
        }.build()
        httpClient.newCall(request).execute().use { response ->
            if (response.code == 416) {
                if (existing > 0L && existing == expected) return
                part.delete()
                throw IOException("Range mismatch (HTTP 416)")
            }
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val append = response.code == 206 && existing > 0L
            val body = response.body ?: throw IOException("Empty response body")
            var written = if (append) existing else 0L
            val total = expected ?: body.contentLength().takeIf { it > 0L }?.plus(written)
            FileOutputStream(part, append).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n <= 0) break
                        out.write(buffer, 0, n)
                        written += n
                        report(written, total)
                    }
                }
            }
        }
    }

    private fun isEndedOrExpired(trip: TravelTripEntity): Boolean =
        trip.status in ENDED_STATUSES || trip.expiresAtMs <= clock.nowMs()

    private fun isDeviceUnmetered(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    companion object {
        private const val BUFFER_SIZE = 8 * 1024
        private const val CHECK_INTERVAL_BYTES = 256L * 1024L
        private const val SAFETY_CHUNK_BYTES = 1024L * 1024L
        private val ENDED_STATUSES = setOf(
            TravelTripStatus.EXPIRED.name,
            TravelTripStatus.CLEANED.name,
            TravelTripStatus.CANCELLED.name,
        )
    }
}
