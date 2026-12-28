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
    ) {
        insertTrip(trip)
        for (asset in assets) {
            insertAssetIfAbsent(asset)
        }
        insertTripTracks(tracks)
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
