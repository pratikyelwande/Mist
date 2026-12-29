package com.lastwave.app.data.travel

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface TravelDao {

    @Query("SELECT * FROM travel_trips ORDER BY createdAtMs DESC")
    fun observeTrips(): Flow<List<TravelTripEntity>>

    @Query("SELECT * FROM travel_trips WHERE tripId = :tripId LIMIT 1")
    fun observeTrip(tripId: String): Flow<TravelTripEntity?>

    @Transaction
    @Query("SELECT * FROM travel_trip_tracks WHERE tripId = :tripId ORDER BY position ASC")
    fun observeTripTracks(tripId: String): Flow<List<TravelTripTrackWithAsset>>

    @Query("SELECT * FROM travel_trips ORDER BY createdAtMs DESC")
    suspend fun getAllTrips(): List<TravelTripEntity>

    @Query("SELECT * FROM travel_trips WHERE tripId = :tripId LIMIT 1")
    suspend fun getTripById(tripId: String): TravelTripEntity?

    @Transaction
    @Query("SELECT * FROM travel_trip_tracks WHERE tripId = :tripId ORDER BY position ASC")
    suspend fun getTripTracksWithAssets(tripId: String): List<TravelTripTrackWithAsset>

    @Transaction
    @Query(
        """SELECT * FROM travel_trip_tracks
           WHERE tripId = :tripId AND assetId IS NOT NULL AND itemStatus = 'PENDING'
           ORDER BY priorityRank DESC, position ASC""",
    )
    suspend fun getPendingTracksByPriority(tripId: String): List<TravelTripTrackWithAsset>

    @Query(
        """SELECT COALESCE(SUM(actualBytes), 0) FROM travel_assets
           WHERE origin = 'TRIP_OWNED' AND state = 'READY'
             AND assetId IN (SELECT assetId FROM travel_trip_tracks WHERE tripId = :tripId)""",
    )
    suspend fun readyManagedBytes(tripId: String): Long

    @Query("SELECT DISTINCT tripId FROM travel_trip_tracks WHERE assetId = :assetId")
    suspend fun getTripIdsForAsset(assetId: String): List<String>

    @Query("SELECT * FROM travel_trips WHERE status IN ('PREPARING', 'ACTIVE', 'PAUSED') AND expiresAtMs <= :nowMs")
    suspend fun getTripsDueForExpiry(nowMs: Long): List<TravelTripEntity>

    @Query("SELECT * FROM travel_trips WHERE status IN ('EXPIRED', 'CANCELLED')")
    suspend fun getEndedTrips(): List<TravelTripEntity>

    @Query("SELECT MIN(expiresAtMs) FROM travel_trips WHERE status IN ('PREPARING', 'ACTIVE', 'PAUSED') AND expiresAtMs > :nowMs")
    suspend fun getNextActiveExpiryMs(nowMs: Long): Long?

    @Query("SELECT * FROM travel_assets WHERE contentKey = :contentKey LIMIT 1")
    suspend fun findAssetByContentKey(contentKey: String): TravelAssetEntity?

    @Query("SELECT * FROM travel_assets WHERE assetId = :assetId LIMIT 1")
    suspend fun getAssetById(assetId: String): TravelAssetEntity?

    @Query(
        """SELECT DISTINCT a.* FROM travel_assets a
           LEFT JOIN travel_trip_tracks tt ON tt.assetId = a.assetId
           LEFT JOIN travel_trips t ON t.tripId = tt.tripId
           WHERE a.origin IN ('TRIP_OWNED', 'FIXTURE')
             AND a.permanentKeep = 0
             AND a.state != 'DELETED'
             AND (a.deletePending = 1 OR t.status IN ('EXPIRED', 'CLEANED', 'CANCELLED'))""",
    )
    suspend fun getCandidateAssetsForCleanup(): List<TravelAssetEntity>

    @Query(
        """SELECT COUNT(*) FROM travel_trip_tracks tt
           INNER JOIN travel_trips t ON t.tripId = tt.tripId
           WHERE tt.assetId = :assetId
             AND (
                 tt.keptOffline = 1
                 OR (t.status IN ('PREPARING', 'ACTIVE', 'PAUSED') AND t.expiresAtMs > :nowMs)
             )""",
    )
    suspend fun countActiveOrKeptReferences(assetId: String, nowMs: Long): Int

    @Query("SELECT COUNT(*) FROM travel_trip_tracks WHERE tripId = :tripId AND assetId = :assetId")
    suspend fun countReferencesInTrip(tripId: String, assetId: String): Int

    @Query(
        """SELECT COUNT(*) FROM travel_trip_tracks tt
           INNER JOIN travel_assets a ON a.assetId = tt.assetId
           WHERE tt.tripId = :tripId AND a.deletePending = 1 AND a.state != 'DELETED'""",
    )
    suspend fun countPendingDeleteAssetsForTrip(tripId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTrip(trip: TravelTripEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAssetIfAbsent(asset: TravelAssetEntity): Long

    @Query(
        """UPDATE travel_assets
           SET origin = :origin,
               providerId = :providerId,
               localUriOrPath = :localUriOrPath,
               partialPath = :partialPath,
               mimeType = :mimeType,
               codec = :codec,
               bitDepth = :bitDepth,
               sampleRateHz = :sampleRateHz,
               expectedBytes = :expectedBytes,
               actualBytes = :actualBytes,
               sha256 = :sha256,
               rightsNote = :rightsNote,
               permanentKeep = :permanentKeep,
               state = :state,
               createdAtMs = :createdAtMs,
               lastVerifiedAtMs = :lastVerifiedAtMs,
               deletePending = 0
           WHERE assetId = :assetId""",
    )
    suspend fun resetAssetForReuse(
        assetId: String,
        origin: String,
        providerId: String,
        localUriOrPath: String,
        partialPath: String?,
        mimeType: String?,
        codec: String?,
        bitDepth: Int?,
        sampleRateHz: Int?,
        expectedBytes: Long?,
        actualBytes: Long,
        sha256: String?,
        rightsNote: String?,
        permanentKeep: Boolean,
        state: String,
        createdAtMs: Long,
        lastVerifiedAtMs: Long?,
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTripTracks(tracks: List<TravelTripTrackEntity>)

    @Query("UPDATE travel_trips SET status = :status WHERE tripId = :tripId")
    suspend fun updateTripStatus(tripId: String, status: String)

    @Query(
        """UPDATE travel_trips
           SET expiresAtMs = :newExpiresAtMs,
               extendedCount = extendedCount + 1,
               status = CASE WHEN status = 'EXPIRED' THEN 'ACTIVE' ELSE status END
           WHERE tripId = :tripId AND status IN ('PREPARING', 'ACTIVE', 'PAUSED', 'EXPIRED')""",
    )
    suspend fun extendTrip(tripId: String, newExpiresAtMs: Long): Int

    @Query("UPDATE travel_trips SET status = :status, lastCleanupSummaryJson = :summaryJson WHERE tripId = :tripId")
    suspend fun updateTripCleanup(tripId: String, status: String, summaryJson: String)

    @Query("UPDATE travel_assets SET state = :state, deletePending = :deletePending, lastVerifiedAtMs = :verifiedAtMs WHERE assetId = :assetId")
    suspend fun updateAssetState(assetId: String, state: String, deletePending: Boolean, verifiedAtMs: Long?)

    @Query("UPDATE travel_assets SET permanentKeep = 1, deletePending = 0 WHERE assetId = :assetId")
    suspend fun markAssetPermanentKeep(assetId: String)

    @Query("UPDATE travel_assets SET state = 'READY', actualBytes = :actualBytes, lastVerifiedAtMs = :verifiedAtMs, partialPath = NULL WHERE assetId = :assetId")
    suspend fun markAssetReady(assetId: String, actualBytes: Long, verifiedAtMs: Long)

    @Query(
        """UPDATE travel_assets
           SET state = :state,
               partialPath = :partialPath,
               expectedBytes = COALESCE(:expectedBytes, expectedBytes),
               actualBytes = :actualBytes
           WHERE assetId = :assetId""",
    )
    suspend fun updateAssetTransferProgress(
        assetId: String,
        state: String,
        partialPath: String?,
        expectedBytes: Long?,
        actualBytes: Long,
    )

    @Query(
        """UPDATE travel_assets
           SET state = 'READY',
               localUriOrPath = :localUriOrPath,
               partialPath = NULL,
               actualBytes = :actualBytes,
               sha256 = COALESCE(:sha256, sha256),
               mimeType = COALESCE(:mimeType, mimeType),
               codec = COALESCE(:codec, codec),
               bitDepth = COALESCE(:bitDepth, bitDepth),
               sampleRateHz = COALESCE(:sampleRateHz, sampleRateHz),
               lastVerifiedAtMs = :verifiedAtMs,
               deletePending = 0
           WHERE assetId = :assetId""",
    )
    suspend fun promoteAssetReady(
        assetId: String,
        localUriOrPath: String,
        actualBytes: Long,
        sha256: String?,
        mimeType: String?,
        codec: String?,
        bitDepth: Int?,
        sampleRateHz: Int?,
        verifiedAtMs: Long,
    )

    @Query(
        """UPDATE travel_trip_tracks
           SET itemStatus = :status,
               failureReason = :failureReason,
               bytesDownloaded = :bytesDownloaded,
               totalBytes = COALESCE(:totalBytes, totalBytes)
           WHERE tripId = :tripId AND position = :position""",
    )
    suspend fun updateTrackTransferState(
        tripId: String,
        position: Int,
        status: String,
        failureReason: String?,
        bytesDownloaded: Long,
        totalBytes: Long?,
    )

    @Query(
        """UPDATE travel_trip_tracks
           SET itemStatus = 'PENDING', failureReason = NULL
           WHERE tripId = :tripId AND itemStatus = 'FAILED' AND assetId IS NOT NULL""",
    )
    suspend fun resetFailedTracksToPending(tripId: String): Int

    @Query(
        """UPDATE travel_assets
           SET state = 'PENDING', deletePending = 0
           WHERE state = 'FAILED'
             AND assetId IN (SELECT assetId FROM travel_trip_tracks WHERE tripId = :tripId AND assetId IS NOT NULL)""",
    )
    suspend fun resetFailedAssetsForTrip(tripId: String)

    @Query("SELECT COUNT(*) FROM travel_trip_tracks WHERE tripId = :tripId AND itemStatus = 'PENDING' AND assetId IS NOT NULL")
    suspend fun countPendingManagedTracks(tripId: String): Int

    @Query("DELETE FROM travel_trips WHERE tripId = :tripId")
    suspend fun deleteTripById(tripId: String)

    @Query("UPDATE travel_trip_tracks SET keptOffline = 1 WHERE tripId = :tripId AND position = :position")
    suspend fun markTrackKeptOffline(tripId: String, position: Int)

    @Query("UPDATE travel_trip_tracks SET keptOffline = 1 WHERE tripId = :tripId AND assetId IS NOT NULL")
    suspend fun markAllTripTracksKeptOffline(tripId: String)

    @Query("UPDATE travel_trip_tracks SET priorityRank = :priorityRank WHERE tripId = :tripId AND position = :position")
    suspend fun updateTrackPriority(tripId: String, position: Int, priorityRank: Int)

    @Query("SELECT COALESCE(MAX(priorityRank), 0) FROM travel_trip_tracks WHERE tripId = :tripId")
    suspend fun getMaxPriorityRank(tripId: String): Int

    @Query("SELECT assetId FROM travel_trip_tracks WHERE tripId = :tripId AND assetId IS NOT NULL")
    suspend fun getAssetIdsForTrip(tripId: String): List<String>

    @Transaction
    suspend fun createTripSnapshot(
        trip: TravelTripEntity,
        assets: List<TravelAssetEntity>,
        tracks: List<TravelTripTrackEntity>,
        reusedAssets: List<TravelAssetEntity> = emptyList(),
    ) {
        insertTrip(trip)
        for (asset in assets) {
            insertAssetIfAbsent(asset)
        }
        for (asset in reusedAssets) {
            resetAssetForReuse(
                assetId = asset.assetId,
                origin = asset.origin,
                providerId = asset.providerId,
                localUriOrPath = asset.localUriOrPath,
                partialPath = asset.partialPath,
                mimeType = asset.mimeType,
                codec = asset.codec,
                bitDepth = asset.bitDepth,
                sampleRateHz = asset.sampleRateHz,
                expectedBytes = asset.expectedBytes,
                actualBytes = asset.actualBytes,
                sha256 = asset.sha256,
                rightsNote = asset.rightsNote,
                permanentKeep = asset.permanentKeep,
                state = asset.state,
                createdAtMs = asset.createdAtMs,
                lastVerifiedAtMs = asset.lastVerifiedAtMs,
            )
        }
        insertTripTracks(tracks)
    }

    @Transaction
    suspend fun retryFailedForTripTx(tripId: String): Int {
        resetFailedAssetsForTrip(tripId)
        return resetFailedTracksToPending(tripId)
    }

    @Transaction
    suspend fun keepTrackOfflineTx(tripId: String, position: Int): Boolean {
        val tracks = getTripTracksWithAssets(tripId)
        val match = tracks.firstOrNull { it.track.position == position } ?: return false
        val assetId = match.track.assetId ?: return false
        markTrackKeptOffline(tripId, position)
        markAssetPermanentKeep(assetId)
        return true
    }

    @Transaction
    suspend fun keepTripOfflineTx(tripId: String): Int {
        val assetIds = getAssetIdsForTrip(tripId).distinct()
        markAllTripTracksKeptOffline(tripId)
        for (assetId in assetIds) {
            markAssetPermanentKeep(assetId)
        }
        return assetIds.size
    }
}
