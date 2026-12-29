package com.lastwave.app.data.travel

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "travel_trips")
data class TravelTripEntity(
    @PrimaryKey val tripId: String,
    val name: String,
    val sourceKind: String,
    val sourceId: String,
    val status: String,
    val qualityPolicy: String,
    val wifiOnly: Boolean,
    val storageCapBytes: Long,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val displayTimeZoneId: String,
    val extendedCount: Int = 0,
    val lastCleanupSummaryJson: String? = null,
)

@Entity(
    tableName = "travel_assets",
    indices = [Index(value = ["contentKey"], unique = true)],
)
data class TravelAssetEntity(
    @PrimaryKey val assetId: String,
    val contentKey: String,
    val origin: String,
    val providerId: String,
    val localUriOrPath: String,
    val partialPath: String? = null,
    val mimeType: String? = null,
    val codec: String? = null,
    val bitDepth: Int? = null,
    val sampleRateHz: Int? = null,
    val expectedBytes: Long? = null,
    val actualBytes: Long = 0L,
    val sha256: String? = null,
    val rightsNote: String? = null,
    val permanentKeep: Boolean = false,
    val state: String,
    val createdAtMs: Long,
    val lastVerifiedAtMs: Long? = null,
    val deletePending: Boolean = false,
)

@Entity(
    tableName = "travel_trip_tracks",
    primaryKeys = ["tripId", "position"],
    indices = [Index(value = ["assetId"])],
    foreignKeys = [
        ForeignKey(
            entity = TravelTripEntity::class,
            parentColumns = ["tripId"],
            childColumns = ["tripId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class TravelTripTrackEntity(
    val tripId: String,
    val position: Int,
    val trackTitle: String,
    val trackArtist: String,
    val trackAlbum: String?,
    val durationMs: Long?,
    val sourceTrackKey: String,
    val assetId: String?,
    val itemStatus: String,
    val priorityRank: Int = 0,
    val failureReason: String? = null,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long? = null,
    val keptOffline: Boolean = false,
)

data class TravelTripTrackWithAsset(
    @Embedded val track: TravelTripTrackEntity,
    @Relation(parentColumn = "assetId", entityColumn = "assetId")
    val asset: TravelAssetEntity?,
) {
    val isPlayableNow: Boolean
        get() = track.itemStatus == TravelTrackStatus.READY.name &&
            asset?.state == TravelAssetState.READY.name &&
            asset.localUriOrPath.isNotBlank()
}

internal val TRAVEL_MODE_MIGRATION = object : Migration(17, 18) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """CREATE TABLE IF NOT EXISTS `travel_trips` (
                `tripId` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `sourceKind` TEXT NOT NULL,
                `sourceId` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `qualityPolicy` TEXT NOT NULL,
                `wifiOnly` INTEGER NOT NULL,
                `storageCapBytes` INTEGER NOT NULL,
                `createdAtMs` INTEGER NOT NULL,
                `expiresAtMs` INTEGER NOT NULL,
                `displayTimeZoneId` TEXT NOT NULL,
                `extendedCount` INTEGER NOT NULL DEFAULT 0,
                `lastCleanupSummaryJson` TEXT,
                PRIMARY KEY(`tripId`)
            )""".trimIndent(),
        )
        database.execSQL(
            """CREATE TABLE IF NOT EXISTS `travel_assets` (
                `assetId` TEXT NOT NULL,
                `contentKey` TEXT NOT NULL,
                `origin` TEXT NOT NULL,
                `providerId` TEXT NOT NULL,
                `localUriOrPath` TEXT NOT NULL,
                `partialPath` TEXT,
                `mimeType` TEXT,
                `codec` TEXT,
                `bitDepth` INTEGER,
                `sampleRateHz` INTEGER,
                `expectedBytes` INTEGER,
                `actualBytes` INTEGER NOT NULL DEFAULT 0,
                `sha256` TEXT,
                `rightsNote` TEXT,
                `permanentKeep` INTEGER NOT NULL DEFAULT 0,
                `state` TEXT NOT NULL,
                `createdAtMs` INTEGER NOT NULL,
                `lastVerifiedAtMs` INTEGER,
                `deletePending` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`assetId`)
            )""".trimIndent(),
        )
        database.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_travel_assets_contentKey` ON `travel_assets` (`contentKey`)",
        )
        database.execSQL(
            """CREATE TABLE IF NOT EXISTS `travel_trip_tracks` (
                `tripId` TEXT NOT NULL,
                `position` INTEGER NOT NULL,
                `trackTitle` TEXT NOT NULL,
                `trackArtist` TEXT NOT NULL,
                `trackAlbum` TEXT,
                `durationMs` INTEGER,
                `sourceTrackKey` TEXT NOT NULL,
                `assetId` TEXT,
                `itemStatus` TEXT NOT NULL,
                `priorityRank` INTEGER NOT NULL DEFAULT 0,
                `failureReason` TEXT,
                `bytesDownloaded` INTEGER NOT NULL DEFAULT 0,
                `totalBytes` INTEGER,
                `keptOffline` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`tripId`, `position`),
                FOREIGN KEY(`tripId`) REFERENCES `travel_trips`(`tripId`) ON DELETE CASCADE
            )""".trimIndent(),
        )
        database.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_travel_trip_tracks_assetId` ON `travel_trip_tracks` (`assetId`)",
        )
    }
}
