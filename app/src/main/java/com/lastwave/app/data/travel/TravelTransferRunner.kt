package com.lastwave.app.data.travel

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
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

/**
 * Resumable HTTP downloader for authorized Travel Mode transfers.
 * Stores in-progress bytes in `filesDir/travel_media/<assetId>.<ext>.part`,
 * verifies size/checksum/container before atomic promotion, and checks
 * trip status, expiry, Wi-Fi policy, and storage margin throughout.
 */
@Singleton
class TravelTransferRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: TravelDao,
    private val storage: TravelStorage,
    private val provider: TravelTransferProvider,
    private val httpClient: OkHttpClient,
    private val clock: TravelClock,
) {
    private var unmeteredChecker: () -> Boolean = ::isDeviceUnmetered

    /** Test hook to deterministically simulate metered/unmetered connectivity. */
    internal constructor(
        context: Context,
        dao: TravelDao,
        storage: TravelStorage,
        provider: TravelTransferProvider,
        httpClient: OkHttpClient,
        clock: TravelClock,
        testUnmeteredChecker: () -> Boolean,
    ) : this(context, dao, storage, provider, httpClient, clock) {
        unmeteredChecker = testUnmeteredChecker
    }

    suspend fun runTripTransfers(
        tripId: String,
        onProgress: (TravelTransferProgress) -> Unit = {},
    ): TravelTransferResult = withContext(Dispatchers.IO) {
        var trip = dao.getTripById(tripId) ?: return@withContext TravelTransferResult.EXPIRED_OR_CANCELLED
        if (isEndedOrExpired(trip)) return@withContext TravelTransferResult.EXPIRED_OR_CANCELLED
        if (trip.status == TravelTripStatus.PAUSED.name) return@withContext TravelTransferResult.PAUSED

        val initialRows = dao.getPendingTracksByPriority(tripId)
        if (initialRows.isEmpty()) {
            if (trip.status == TravelTripStatus.PREPARING.name) {
                dao.updateTripStatus(tripId, TravelTripStatus.ACTIVE.name)
            }
            return@withContext TravelTransferResult.COMPLETED
        }

        if (trip.wifiOnly && !unmeteredChecker()) {
            return@withContext TravelTransferResult.WAITING_FOR_WIFI
        }

        var completedCount = 0
        var anyFailed = false
        val totalCount = initialRows.size

        for (row in initialRows) {
            currentCoroutineContext().ensureActive()
            trip = dao.getTripById(tripId) ?: return@withContext TravelTransferResult.EXPIRED_OR_CANCELLED
            if (isEndedOrExpired(trip)) return@withContext TravelTransferResult.EXPIRED_OR_CANCELLED
            if (trip.status == TravelTripStatus.PAUSED.name) return@withContext TravelTransferResult.PAUSED
            if (trip.wifiOnly && !unmeteredChecker()) return@withContext TravelTransferResult.WAITING_FOR_WIFI

            val asset = row.asset ?: continue
            val isOwned = asset.origin == TravelAssetOrigin.TRIP_OWNED.name || asset.origin == TravelAssetOrigin.FIXTURE.name
            if (!isOwned) continue

            // Reuse if another trip already finished downloading this shared asset.
            if (asset.state == TravelAssetState.READY.name && File(asset.localUriOrPath).isFile) {
                dao.updateTrackTransferState(
                    tripId = tripId,
                    position = row.track.position,
                    status = TravelTrackStatus.READY.name,
                    failureReason = null,
                    bytesDownloaded = asset.actualBytes,
                    totalBytes = asset.actualBytes,
                )
                completedCount++
                continue
            }

            val policy = runCatching { TravelQualityPolicy.valueOf(trip.qualityPolicy) }
                .getOrDefault(TravelQualityPolicy.ORIGINAL_BEST)
            val rendition = provider.resolveRenditionForContentKey(asset.contentKey, policy)
            if (rendition == null) {
                dao.markAssetStateOnly(asset.assetId, TravelAssetState.FAILED.name, asset.partialPath)
                dao.updateTrackTransferState(
                    tripId = tripId,
                    position = row.track.position,
                    status = TravelTrackStatus.FAILED.name,
                    failureReason = "Source unavailable or license no longer allows offline download",
                    bytesDownloaded = row.track.bytesDownloaded,
                    totalBytes = row.track.totalBytes,
                )
                anyFailed = true
                continue
            }

            val outcome = downloadSingleAsset(
                trip = trip,
                row = row,
                asset = asset,
                rendition = rendition,
                completedTracks = completedCount,
                totalTracks = totalCount,
                onProgress = onProgress,
            )

            when (outcome) {
                TravelTransferResult.COMPLETED -> completedCount++
                TravelTransferResult.FAILED -> anyFailed = true
                TravelTransferResult.PAUSED,
                TravelTransferResult.WAITING_FOR_WIFI,
                TravelTransferResult.LOW_STORAGE,
                TravelTransferResult.EXPIRED_OR_CANCELLED,
                -> return@withContext outcome
            }
        }

        val latestTrip = dao.getTripById(tripId)
        if (latestTrip != null && !isEndedOrExpired(latestTrip) && latestTrip.status == TravelTripStatus.PREPARING.name) {
            dao.updateTripStatus(tripId, TravelTripStatus.ACTIVE.name)
        }
        if (anyFailed) TravelTransferResult.FAILED else TravelTransferResult.COMPLETED
    }

    private suspend fun downloadSingleAsset(
        trip: TravelTripEntity,
        row: TravelTripTrackWithAsset,
        asset: TravelAssetEntity,
        rendition: TravelTransferRendition,
        completedTracks: Int,
        totalTracks: Int,
        onProgress: (TravelTransferProgress) -> Unit,
    ): TravelTransferResult {
        val targetFile = storage.targetFileFor(asset.assetId, rendition.extension)
        val partFile = storage.partialFileFor(asset.assetId, rendition.extension)
        val expectedBytes = rendition.sizeBytes ?: asset.expectedBytes
        val existingBytes = if (rendition.resumable && partFile.isFile) partFile.length() else 0L

        if (expectedBytes != null) {
            val needed = (expectedBytes - existingBytes).coerceAtLeast(0L)
            if (!storage.hasSufficientSpace(needed)) {
                dao.updateTrackTransferState(
                    tripId = trip.tripId,
                    position = row.track.position,
                    status = TravelTrackStatus.PENDING.name,
                    failureReason = "Paused: not enough free storage above safety margin",
                    bytesDownloaded = existingBytes,
                    totalBytes = expectedBytes,
                )
                return TravelTransferResult.LOW_STORAGE
            }
        }

        dao.updateAssetTransferProgress(
            assetId = asset.assetId,
            state = TravelAssetState.TRANSFERRING.name,
            partialPath = partFile.absolutePath,
            expectedBytes = expectedBytes,
            actualBytes = existingBytes,
        )

        val reqBuilder = Request.Builder().url(rendition.downloadUrl)
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val result = runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { response ->
                val code = response.code
                if (code == 416) {
                    if (expectedBytes != null && partFile.isFile && partFile.length() == expectedBytes) {
                        return@use TravelTransferResult.COMPLETED
                    }
                    partFile.delete()
                    return@use TravelTransferResult.FAILED to "Range mismatch (HTTP 416)"
                }
                if (!response.isSuccessful) {
                    return@use TravelTransferResult.FAILED to "HTTP $code"
                }

                val append = code == 206 && existingBytes > 0L
                val body = response.body ?: return@use TravelTransferResult.FAILED to "Empty response body"
                val contentLen = body.contentLength().takeIf { it > 0L }
                val totalExpected = expectedBytes ?: contentLen?.let { if (append) existingBytes + it else it }
                var written = if (append) existingBytes else 0L
                var lastReportedAt = written

                FileOutputStream(partFile, append).use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n <= 0) break
                            out.write(buffer, 0, n)
                            written += n

                            if (written - lastReportedAt >= CHECK_INTERVAL_BYTES) {
                                lastReportedAt = written
                                val checkTrip = dao.getTripById(trip.tripId)
                                if (checkTrip == null || isEndedOrExpired(checkTrip)) {
                                    out.flush()
                                    partFile.delete()
                                    return@use TravelTransferResult.EXPIRED_OR_CANCELLED
                                }
                                if (checkTrip.status == TravelTripStatus.PAUSED.name) {
                                    out.flush()
                                    dao.updateAssetTransferProgress(
                                        asset.assetId, TravelAssetState.PENDING.name, partFile.absolutePath, totalExpected, written,
                                    )
                                    dao.updateTrackTransferState(
                                        trip.tripId, row.track.position, TravelTrackStatus.PENDING.name, null, written, totalExpected,
                                    )
                                    return@use TravelTransferResult.PAUSED
                                }
                                if (checkTrip.wifiOnly && !unmeteredChecker()) {
                                    out.flush()
                                    dao.updateAssetTransferProgress(
                                        asset.assetId, TravelAssetState.PENDING.name, partFile.absolutePath, totalExpected, written,
                                    )
                                    dao.updateTrackTransferState(
                                        trip.tripId, row.track.position, TravelTrackStatus.PENDING.name, "Waiting for Wi-Fi", written, totalExpected,
                                    )
                                    return@use TravelTransferResult.WAITING_FOR_WIFI
                                }
                                if (!storage.hasSufficientSpace(SAFETY_CHUNK_BYTES)) {
                                    out.flush()
                                    dao.updateAssetTransferProgress(
                                        asset.assetId, TravelAssetState.PENDING.name, partFile.absolutePath, totalExpected, written,
                                    )
                                    dao.updateTrackTransferState(
                                        trip.tripId, row.track.position, TravelTrackStatus.PENDING.name, "Paused: low storage", written, totalExpected,
                                    )
                                    return@use TravelTransferResult.LOW_STORAGE
                                }
                                dao.updateAssetTransferProgress(
                                    asset.assetId, TravelAssetState.TRANSFERRING.name, partFile.absolutePath, totalExpected, written,
                                )
                                dao.updateTrackTransferState(
                                    trip.tripId, row.track.position, TravelTrackStatus.PENDING.name, null, written, totalExpected,
                                )
                                onProgress(
                                    TravelTransferProgress(
                                        tripId = trip.tripId,
                                        tripName = trip.name,
                                        currentTrackTitle = row.track.trackTitle,
                                        completedTracks = completedTracks,
                                        totalTracks = totalTracks,
                                        downloadedBytes = written,
                                        totalBytes = totalExpected,
                                    ),
                                )
                            }
                        }
                        out.flush()
                    }
                }
                TravelTransferResult.COMPLETED
            }
        }.getOrElse { err ->
            TravelTransferResult.FAILED to (err.message ?: err.javaClass.simpleName)
        }

        if (result is Pair<*, *>) {
            val reason = result.second as? String ?: "Download failed"
            dao.updateAssetTransferProgress(
                asset.assetId, TravelAssetState.FAILED.name, partFile.takeIf(File::exists)?.absolutePath, expectedBytes, partFile.length(),
            )
            dao.updateTrackTransferState(
                trip.tripId, row.track.position, TravelTrackStatus.FAILED.name, reason, partFile.length(), expectedBytes,
            )
            return TravelTransferResult.FAILED
        }

        val transferResult = result as TravelTransferResult
        if (transferResult != TravelTransferResult.COMPLETED) {
            return transferResult
        }

        // Re-check trip expiry/status right before committing `.part` -> final file.
        val finalTrip = dao.getTripById(trip.tripId)
        val latestAsset = dao.getAssetById(asset.assetId)
        if (finalTrip == null || (isEndedOrExpired(finalTrip) && latestAsset?.permanentKeep != true)) {
            partFile.delete()
            return TravelTransferResult.EXPIRED_OR_CANCELLED
        }
        if (finalTrip.status == TravelTripStatus.PAUSED.name) {
            return TravelTransferResult.PAUSED
        }

        if (expectedBytes != null && partFile.length() != expectedBytes) {
            dao.updateAssetTransferProgress(
                asset.assetId, TravelAssetState.FAILED.name, partFile.absolutePath, expectedBytes, partFile.length(),
            )
            dao.updateTrackTransferState(
                trip.tripId, row.track.position, TravelTrackStatus.FAILED.name, "Incomplete file size", partFile.length(), expectedBytes,
            )
            return TravelTransferResult.FAILED
        }

        val checksumSpec = rendition.checksumSpec ?: asset.sha256
        if (!storage.verifyChecksum(partFile, checksumSpec)) {
            partFile.delete()
            dao.updateAssetTransferProgress(
                asset.assetId, TravelAssetState.FAILED.name, null, expectedBytes, 0L,
            )
            dao.updateTrackTransferState(
                trip.tripId, row.track.position, TravelTrackStatus.FAILED.name, "Checksum verification failed", 0L, expectedBytes,
            )
            return TravelTransferResult.FAILED
        }

        val committed = storage.commitPartial(partFile, targetFile)
        if (!committed) {
            partFile.delete()
            dao.updateAssetTransferProgress(
                asset.assetId, TravelAssetState.FAILED.name, null, expectedBytes, 0L,
            )
            dao.updateTrackTransferState(
                trip.tripId, row.track.position, TravelTrackStatus.FAILED.name, "Could not finalize downloaded file", 0L, expectedBytes,
            )
            return TravelTransferResult.FAILED
        }

        val probe = storage.probeLocalAudio(targetFile.absolutePath)
        val actualBytes = targetFile.length()
        val computedSha256 = runCatching { storage.sha256Hex(targetFile) }.getOrNull()
        val now = clock.nowMs()
        dao.promoteAssetReady(
            assetId = asset.assetId,
            localUriOrPath = targetFile.absolutePath,
            actualBytes = actualBytes,
            sha256 = computedSha256,
            mimeType = probe?.mimeType ?: rendition.mimeType,
            codec = probe?.codec ?: rendition.codec,
            bitDepth = probe?.bitDepth ?: rendition.bitDepth,
            sampleRateHz = probe?.sampleRateHz ?: rendition.sampleRateHz,
            verifiedAtMs = now,
        )
        dao.updateTrackTransferState(
            tripId = trip.tripId,
            position = row.track.position,
            status = TravelTrackStatus.READY.name,
            failureReason = null,
            bytesDownloaded = actualBytes,
            totalBytes = actualBytes,
        )
        return TravelTransferResult.COMPLETED
    }

    private suspend fun TravelDao.markAssetStateOnly(assetId: String, state: String, partialPath: String?) {
        val current = getAssetById(assetId) ?: return
        updateAssetTransferProgress(assetId, state, partialPath, current.expectedBytes, current.actualBytes)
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
