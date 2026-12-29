package com.lastwave.app.data.travel

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

fun interface TravelClock {
    fun nowMs(): Long
}

object SystemTravelClock : TravelClock {
    override fun nowMs(): Long = System.currentTimeMillis()
}

enum class TravelSourceKind {
    SAVED_PLAYLIST,
    LIKED,
    LOCAL_OFFLINE_PLAYLIST,
    SINGLE_TRACK,
}

enum class TravelTripStatus {
    PREPARING,
    ACTIVE,
    PAUSED,
    EXPIRED,
    CLEANED,
    CANCELLED,
}

enum class TravelAssetOrigin {
    TRIP_OWNED,
    LOCAL_REFERENCE,
    PERMANENT_DOWNLOAD_REF,
    FIXTURE,
}

enum class TravelAssetState {
    PENDING,
    TRANSFERRING,
    READY,
    FAILED,
    DELETED,
}

enum class TravelTrackStatus {
    PENDING,
    READY,
    FAILED,
    UNAVAILABLE,
    UNSUPPORTED,
    SKIPPED,
}

enum class TravelQualityPolicy(val label: String) {
    ORIGINAL_BEST("Original / Best available"),
    DATA_SAVER("Data saver"),
}

@Serializable
data class TravelCleanupSummary(
    val removedAssets: Int = 0,
    val freedBytes: Long = 0L,
    val deferredInUseAssets: Int = 0,
    val missingAlreadyCount: Int = 0,
    val ranAtMs: Long = 0L,
)

data class TravelPreviewTrack(
    val position: Int,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val sourceTrackKey: String,
    val origin: TravelAssetOrigin?,
    val providerId: String?,
    val localUriOrPath: String?,
    val contentKey: String?,
    val mimeType: String?,
    val codec: String?,
    val bitDepth: Int?,
    val sampleRateHz: Int?,
    val estimatedBytes: Long,
    val status: TravelTrackStatus,
    val statusReason: String? = null,
    val expectedChecksum: String? = null,
    val rightsNote: String? = null,
    val losslessUnavailable: Boolean = false,
    val hasMultipleRenditions: Boolean = false,
    val extension: String? = null,
)

data class TravelTripPreview(
    val sourceKind: TravelSourceKind,
    val sourceId: String,
    val sourceTitle: String,
    val tracks: List<TravelPreviewTrack>,
    val alreadyLocalRefCount: Int,
    val eligibleManagedCount: Int,
    val unavailableCount: Int,
    val unsupportedCount: Int,
    val estimatedManagedBytes: Long,
    val freeBytes: Long,
    val safetyMarginBytes: Long,
    val storageCapBytes: Long,
    val hasMultipleQualities: Boolean = false,
    val losslessUnavailableCount: Int = 0,
    val qualityPolicy: TravelQualityPolicy = TravelQualityPolicy.ORIGINAL_BEST,
) {
    val totalTracks: Int get() = tracks.size
    val playableNowCount: Int get() = tracks.count { it.status == TravelTrackStatus.READY }
    val hasUnknownDownloadSize: Boolean
        get() = tracks.any { it.status == TravelTrackStatus.PENDING && it.estimatedBytes == 0L }
    val fitsCap: Boolean get() = estimatedManagedBytes <= storageCapBytes
    val fitsFreeSpace: Boolean get() = freeBytes - estimatedManagedBytes >= safetyMarginBytes
    val canStart: Boolean get() = (playableNowCount + eligibleManagedCount) > 0 && fitsCap && fitsFreeSpace
}

data class TravelTripDetail(
    val trip: TravelTripEntity,
    val tracks: List<TravelTripTrackWithAsset>,
) {
    val playableNowCount: Int
        get() = tracks.count { it.isPlayableNow }

    val pendingDownloadCount: Int
        get() = tracks.count {
            it.track.assetId != null && it.track.itemStatus == TravelTrackStatus.PENDING.name
        }

    val failedDownloadCount: Int
        get() = tracks.count { it.track.itemStatus == TravelTrackStatus.FAILED.name }

    val unavailableCount: Int
        get() = tracks.count {
            it.track.itemStatus == TravelTrackStatus.UNAVAILABLE.name ||
                it.track.itemStatus == TravelTrackStatus.UNSUPPORTED.name
        }

    val keptOfflineCount: Int
        get() = tracks.count { it.track.keptOffline || it.asset?.permanentKeep == true }

    val localRefCount: Int
        get() = tracks.count {
            val origin = it.asset?.origin
            origin == TravelAssetOrigin.LOCAL_REFERENCE.name ||
                origin == TravelAssetOrigin.PERMANENT_DOWNLOAD_REF.name
        }

    val totalManagedBytes: Long
        get() = tracks
            .mapNotNull { it.asset }
            .distinctBy { it.assetId }
            .filter { it.origin == TravelAssetOrigin.TRIP_OWNED.name || it.origin == TravelAssetOrigin.FIXTURE.name }
            .sumOf { it.actualBytes }

    val totalExpectedTransferBytes: Long
        get() = tracks
            .filter { it.track.assetId != null && it.track.totalBytes != null }
            .sumOf { it.track.totalBytes ?: 0L }

    val totalDownloadedBytes: Long
        get() = tracks
            .filter { it.track.assetId != null && it.track.totalBytes != null }
            .sumOf { it.track.bytesDownloaded.coerceAtMost(it.track.totalBytes ?: Long.MAX_VALUE) }

    val remainingTransferBytes: Long
        get() = tracks
            .filter {
                it.track.assetId != null &&
                    (it.track.itemStatus == TravelTrackStatus.PENDING.name ||
                        it.track.itemStatus == TravelTrackStatus.FAILED.name)
            }
            .sumOf { ((it.track.totalBytes ?: 0L) - it.track.bytesDownloaded).coerceAtLeast(0L) }

    val transferProgressFraction: Float?
        get() {
            val tracked = tracks.filter {
                it.asset?.origin == TravelAssetOrigin.TRIP_OWNED.name ||
                    it.asset?.origin == TravelAssetOrigin.FIXTURE.name
            }
            if (tracked.isEmpty()) return null
            val expected = tracked.sumOf { it.track.totalBytes ?: 0L }
            if (expected > 0L) {
                val done = tracked.sumOf {
                    if (it.isPlayableNow) (it.track.totalBytes ?: it.track.bytesDownloaded)
                    else it.track.bytesDownloaded.coerceAtMost(it.track.totalBytes ?: Long.MAX_VALUE)
                }
                return (done.toFloat() / expected.toFloat()).coerceIn(0f, 1f)
            }
            return (tracked.count { it.isPlayableNow }.toFloat() / tracked.size.toFloat()).coerceIn(0f, 1f)
        }
}

object TravelExpiryCalculator {
    /**
     * Keeps a [days]-day trip alive through [endTime] on day [days] (never midnight at day start).
     * If start is Mon 14:30 with 3 days and end time 22:00, expiry is Thu 22:00 local time.
     */
    fun computePresetExpiresAtMs(
        startMs: Long,
        days: Int = 3,
        endTime: LocalTime,
        zoneId: ZoneId,
    ): Long {
        require(days >= 1) { "Trip duration must be at least 1 day" }
        val startDate = Instant.ofEpochMilli(startMs).atZone(zoneId).toLocalDate()
        return computeExplicitExpiresAtMs(startDate.plusDays(days.toLong()), endTime, zoneId)
    }

    fun computeExplicitExpiresAtMs(
        endDate: LocalDate,
        endTime: LocalTime,
        zoneId: ZoneId,
    ): Long = ZonedDateTime.of(endDate, endTime, zoneId).toInstant().toEpochMilli()

    fun formatDeadline(
        expiresAtMs: Long,
        zoneIdString: String,
        locale: Locale = Locale.getDefault(),
    ): String {
        val zone = runCatching { ZoneId.of(zoneIdString) }.getOrElse { ZoneId.systemDefault() }
        val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(locale)
        return Instant.ofEpochMilli(expiresAtMs).atZone(zone).format(formatter)
    }
}
