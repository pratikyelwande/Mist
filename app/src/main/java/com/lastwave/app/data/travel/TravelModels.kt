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
) {
    val totalTracks: Int get() = tracks.size
    val playableNowCount: Int get() = tracks.count { it.status == TravelTrackStatus.READY }
    val fitsCap: Boolean get() = estimatedManagedBytes <= storageCapBytes
    val fitsFreeSpace: Boolean get() = freeBytes - estimatedManagedBytes >= safetyMarginBytes
    val canStart: Boolean get() = playableNowCount > 0 && fitsCap && fitsFreeSpace
}

data class TravelTripDetail(
    val trip: TravelTripEntity,
    val tracks: List<TravelTripTrackWithAsset>,
) {
    val playableNowCount: Int
        get() = tracks.count { it.isPlayableNow }

    val totalManagedBytes: Long
        get() = tracks
            .mapNotNull { it.asset }
            .distinctBy { it.assetId }
            .filter { it.origin == TravelAssetOrigin.TRIP_OWNED.name || it.origin == TravelAssetOrigin.FIXTURE.name }
            .sumOf { it.actualBytes }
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
