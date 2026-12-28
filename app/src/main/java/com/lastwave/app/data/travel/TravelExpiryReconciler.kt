package com.lastwave.app.data.travel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Idempotent expiry and safe-cleanup orchestrator for Travel Mode.
 * Never deletes user library files, permanent downloads, kept-offline tracks,
 * assets referenced by another active trip, or the currently playing track.
 */
@Singleton
class TravelExpiryReconciler @Inject constructor(
    private val dao: TravelDao,
    private val storage: TravelStorage,
    private val scheduler: TravelExpiryScheduler,
    private val clock: TravelClock,
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val mutex = Mutex()

    suspend fun reconcileNow(scheduleNext: Boolean = true): TravelCleanupSummary =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val now = clock.nowMs()
                val newlyExpired = dao.getTripsDueForExpiry(now)
                for (trip in newlyExpired) {
                    dao.updateTripStatus(trip.tripId, TravelTripStatus.EXPIRED.name)
                }

                var removed = 0
                var freedBytes = 0L
                var deferredInUse = 0
                var missingAlready = 0
                val touchedAssets = mutableSetOf<String>()

                val candidates = dao.getCandidateAssetsForCleanup()
                for (asset in candidates) {
                    if (!touchedAssets.add(asset.assetId)) continue
                    val isOwned = asset.origin == TravelAssetOrigin.TRIP_OWNED.name ||
                        asset.origin == TravelAssetOrigin.FIXTURE.name
                    if (!isOwned || asset.permanentKeep || asset.state == TravelAssetState.DELETED.name) continue

                    val activeRefs = dao.countActiveOrKeptReferences(asset.assetId, now)
                    if (activeRefs > 0) {
                        if (asset.deletePending) {
                            dao.updateAssetState(asset.assetId, asset.state, deletePending = false, verifiedAtMs = asset.lastVerifiedAtMs)
                        }
                        continue
                    }

                    if (TravelPlaybackLease.isInUse(asset.assetId)) {
                        dao.updateAssetState(asset.assetId, asset.state, deletePending = true, verifiedAtMs = asset.lastVerifiedAtMs)
                        deferredInUse++
                        continue
                    }

                    var assetFreed = 0L
                    var anyDeleted = false
                    var anyMissing = false
                    var anyFailed = false

                    asset.partialPath?.takeIf(String::isNotBlank)?.let { part ->
                        val outcome = storage.deleteOwnedFile(part)
                        if (outcome.status == TravelStorage.DeleteOutcome.Status.DELETED) {
                            assetFreed += outcome.freedBytes
                        } else if (outcome.status == TravelStorage.DeleteOutcome.Status.FAILED) {
                            anyFailed = true
                        }
                    }
                    val outcome = storage.deleteOwnedFile(asset.localUriOrPath)
                    when (outcome.status) {
                        TravelStorage.DeleteOutcome.Status.DELETED -> {
                            anyDeleted = true
                            assetFreed += outcome.freedBytes
                        }
                        TravelStorage.DeleteOutcome.Status.MISSING -> anyMissing = true
                        TravelStorage.DeleteOutcome.Status.FAILED -> anyFailed = true
                        TravelStorage.DeleteOutcome.Status.REFUSED -> anyFailed = true
                    }

                    if (anyFailed) {
                        dao.updateAssetState(asset.assetId, asset.state, deletePending = true, verifiedAtMs = asset.lastVerifiedAtMs)
                    } else {
                        dao.updateAssetState(asset.assetId, TravelAssetState.DELETED.name, deletePending = false, verifiedAtMs = now)
                        if (anyDeleted) {
                            removed++
                            freedBytes += assetFreed
                        } else if (anyMissing) {
                            missingAlready++
                        }
                    }
                }

                val summary = TravelCleanupSummary(
                    removedAssets = removed,
                    freedBytes = freedBytes,
                    deferredInUseAssets = deferredInUse,
                    missingAlreadyCount = missingAlready,
                    ranAtMs = now,
                )
                val summaryJson = json.encodeToString(summary)

                val newlyExpiredIds = newlyExpired.mapTo(hashSetOf()) { it.tripId }
                for (trip in dao.getEndedTrips()) {
                    val pendingForTrip = dao.countPendingDeleteAssetsForTrip(trip.tripId)
                    val shouldUpdate = trip.tripId in newlyExpiredIds ||
                        removed > 0 ||
                        deferredInUse > 0 ||
                        (trip.status == TravelTripStatus.EXPIRED.name && pendingForTrip == 0)
                    if (!shouldUpdate) continue
                    val nextStatus = if (trip.status == TravelTripStatus.CANCELLED.name) {
                        TravelTripStatus.CANCELLED.name
                    } else if (pendingForTrip == 0) {
                        TravelTripStatus.CLEANED.name
                    } else {
                        TravelTripStatus.EXPIRED.name
                    }
                    dao.updateTripCleanup(trip.tripId, nextStatus, summaryJson)
                }

                if (scheduleNext) {
                    val nextExpiryMs = dao.getNextActiveExpiryMs(now)
                    scheduler.scheduleNextExpiry(nextExpiryMs, now)
                }
                summary
            }
        }
}
