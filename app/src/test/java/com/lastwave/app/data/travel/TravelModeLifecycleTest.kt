package com.lastwave.app.data.travel

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.lastwave.app.data.download.TrackDownloadManager
import com.lastwave.app.data.generate.GeneratedTrack
import com.lastwave.app.data.local.MiscSettings
import com.lastwave.app.data.local.SettingsPreferences
import com.lastwave.app.data.local.db.DownloadedTrackEntity
import com.lastwave.app.data.lossless.LosslessAudioStream
import com.lastwave.app.data.lossless.LosslessMusicApi
import com.lastwave.app.data.music.InnerTubeMusicApi
import com.lastwave.app.data.music.YouTubeMusicTrack
import com.lastwave.app.data.local.db.AppDatabase
import com.lastwave.app.data.localmusic.LocalOfflineRepository
import com.lastwave.app.data.playlist.LIKED_SONGS_MODE
import com.lastwave.app.data.playlist.PlaylistRepository
import com.lastwave.app.data.playlist.SavedPlaylist
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class TravelModeLifecycleTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var storage: TravelStorage
    private lateinit var scheduler: TravelExpiryScheduler
    private lateinit var transferProvider: TravelTransferProvider
    private lateinit var transferScheduler: TravelTransferScheduler
    private lateinit var playlistRepo: PlaylistRepository
    private lateinit var offlineRepo: LocalOfflineRepository
    private lateinit var reconciler: TravelExpiryReconciler
    private lateinit var repository: TravelRepository
    private lateinit var tempRoot: File

    private var fakeNowMs: Long = 0L
    private val fakeClock = TravelClock { fakeNowMs }
    private val zone = ZoneId.of("Asia/Kolkata")

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        TravelPlaybackLease.clearForTest()
        fakeNowMs = ZonedDateTime.of(2026, 12, 28, 14, 30, 0, 0, zone).toInstant().toEpochMilli()
        tempRoot = File(context.cacheDir, "travel_test_${System.nanoTime()}").apply { mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storage = spyk(TravelStorage(context))
        every { storage.freeBytes() } returns 8L * 1024 * 1024 * 1024
        storage.managedDir.listFiles()?.forEach { it.deleteRecursively() }
        scheduler = mockk(relaxed = true)
        transferProvider = mockk(relaxed = true)
        coEvery { transferProvider.resolveOffer(any()) } returns null
        transferScheduler = mockk(relaxed = true)
        playlistRepo = mockk(relaxed = true)
        offlineRepo = mockk(relaxed = true)
        coEvery { offlineRepo.awaitLoaded() } returns Unit

        reconciler = TravelExpiryReconciler(db.travelDao(), storage, scheduler, fakeClock)
        repository = TravelRepository(
            dao = db.travelDao(),
            storage = storage,
            playlistRepository = playlistRepo,
            localOfflineRepository = offlineRepo,
            downloadedTrackDao = db.downloadedTrackDao(),
            reconciler = reconciler,
            scheduler = scheduler,
            transferProvider = transferProvider,
            transferScheduler = transferScheduler,
            clock = fakeClock,
        )
    }

    @After
    fun tearDown() {
        TravelPlaybackLease.clearForTest()
        db.close()
        storage.managedDir.listFiles()?.forEach { it.deleteRecursively() }
        tempRoot.deleteRecursively()
    }

    private fun createDummyAudio(name: String, bytes: Int = 4096): File =
        File(tempRoot, name).apply { writeBytes(ByteArray(bytes) { (it % 127).toByte() }) }

    @Test
    fun keyAcceptance_threeDayFixtureTrip_playsOfflineThenDeletesOnlyOwnedCopyOnExpiry() = runTest {
        val originalFixture = createDummyAudio("original_song.flac", bytes = 8192)
        val expiresAt = TravelExpiryCalculator.computePresetExpiresAtMs(
            startMs = fakeNowMs,
            days = 3,
            endTime = LocalTime.of(22, 0),
            zoneId = zone,
        )

        val trip = repository.createTripFromManagedFixtures(
            name = "Weekend Flight",
            fixtures = listOf(Triple("Drift", "Mist Artist", originalFixture)),
            expiresAtMs = expiresAt,
            displayTimeZoneId = zone.id,
        )

        val queueBefore = repository.buildPlayableQueue(trip.tripId)
        assertThat(queueBefore).hasSize(1)
        val managedCopy = File(queueBefore.first().playbackUrl!!)
        assertThat(managedCopy.exists()).isTrue()
        assertThat(storage.isOwnedManagedPath(managedCopy.absolutePath)).isTrue()
        assertThat(queueBefore.first().travelAssetId).isNotNull()

        // Just before end time on day 3 -> still playable.
        fakeNowMs = expiresAt - 1_000L
        assertThat(reconciler.reconcileNow(scheduleNext = false).removedAssets).isEqualTo(0)
        assertThat(repository.buildPlayableQueue(trip.tripId)).hasSize(1)
        assertThat(managedCopy.exists()).isTrue()

        // At deadline -> hidden from playback, managed copy deleted, original untouched.
        fakeNowMs = expiresAt
        val summary = reconciler.reconcileNow(scheduleNext = false)
        assertThat(summary.removedAssets).isEqualTo(1)
        assertThat(summary.freedBytes).isEqualTo(8192L)
        assertThat(repository.buildPlayableQueue(trip.tripId)).isEmpty()
        assertThat(managedCopy.exists()).isFalse()
        assertThat(originalFixture.exists()).isTrue()
        assertThat(db.travelDao().getTripById(trip.tripId)?.status).isEqualTo(TravelTripStatus.CLEANED.name)
    }

    @Test
    fun localReferencesAndFavouritesSnapshot_neverDuplicatedOrDeletedOnExpiry() = runTest {
        val localFile = createDummyAudio("liked_track.flac", bytes = 6144)
        val playlist = SavedPlaylist(
            id = 42L,
            title = "Liked Songs",
            subtitle = "",
            mode = LIKED_SONGS_MODE,
            tracks = listOf(
                GeneratedTrack(name = "Local FLAC", artist = "Artist A", url = localFile.absolutePath),
                GeneratedTrack(name = "Cloud Only", artist = "Artist B", url = ""),
            ),
            createdAtMillis = fakeNowMs,
        )
        coEvery { playlistRepo.getById(42L) } returns playlist

        val preview = repository.buildPreviewForSavedPlaylist(42L)!!
        assertThat(preview.alreadyLocalRefCount).isEqualTo(1)
        assertThat(preview.unavailableCount).isEqualTo(0)
        assertThat(preview.eligibleManagedCount).isEqualTo(1)
        assertThat(preview.estimatedManagedBytes).isEqualTo(0L)

        val trip = repository.createTrip(
            preview = preview,
            name = "Liked Trip",
            expiresAtMs = fakeNowMs + 60_000L,
            displayTimeZoneId = zone.id,
        )
        // Pending tracks keep their playlist position but cannot stream in an offline queue.
        val rows = db.travelDao().getTripTracksWithAssets(trip.tripId)
        assertThat(rows.map { it.track.trackTitle }).containsExactly("Local FLAC", "Cloud Only").inOrder()
        assertThat(repository.buildPlayableQueue(trip.tripId)).hasSize(1)

        // Mutating source playlist later does not mutate snapshot.
        coEvery { playlistRepo.getById(42L) } returns playlist.copy(tracks = emptyList())
        assertThat(db.travelDao().getTripTracksWithAssets(trip.tripId)).hasSize(2)

        // Expiring never deletes the referenced user file.
        fakeNowMs += 120_000L
        val summary = reconciler.reconcileNow(scheduleNext = false)
        assertThat(summary.removedAssets).isEqualTo(0)
        assertThat(localFile.exists()).isTrue()
        assertThat(db.travelDao().getTripById(trip.tripId)?.status).isEqualTo(TravelTripStatus.CLEANED.name)
    }

    @Test
    fun quickPickUsesHiResDownloadAndOnlySavesATemporaryCopy() = runTest {
        val id = "fixture0001"
        val track = GeneratedTrack("Fixture", "Test Artist", album = "Album", durationMs = 90000L,
            url = "https://music.youtube.com/watch?v=$id")
        val preview = repository.buildPreviewForSingleTrack(track)
        assertThat(preview.canStart).isTrue()
        assertThat(preview.playableNowCount).isEqualTo(0)
        assertThat(preview.eligibleManagedCount).isEqualTo(1)
        assertThat(preview.hasUnknownDownloadSize).isTrue()
        assertThat(preview.tracks.single().contentKey).doesNotContain("https://")
        val trip = repository.createTrip(preview, "Flight", fakeNowMs + 60_000L, zone.id)
        verify { transferScheduler.enqueueTransfer(trip.tripId, true, 0L) }
        assertThat(repository.buildPlayableQueue(trip.tripId)).isEmpty()

        val bytes = ByteArray(8192).apply { "fLaC".toByteArray().copyInto(this) }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(bytes.toResponseBody("audio/flac".toMediaType())).build()
        }.build()
        val settings = mockk<SettingsPreferences>()
        every { settings.settings } returns flowOf(MiscSettings(downloadQuality = LosslessMusicApi.QUALITY_DATA_SAVER))
        val innerTube = mockk<InnerTubeMusicApi>()
        coEvery { innerTube.fetchSongDetails(id) } returns YouTubeMusicTrack(id, track.name, track.artist)
        val api = mockk<LosslessMusicApi>()
        every { api.isCoolingDown } returns false
        coEvery {
            api.resolveStream(track.name, track.artist, 90, "Album", LosslessMusicApi.QUALITY_MAX_HI_RES, isDownload = true)
        } returns LosslessAudioStream("https://fixture.invalid/audio.flac", "audio/flac", durationSeconds = 90)
        val manager = TrackDownloadManager(
            context = context, innerTube = innerTube, artworkRepository = mockk(), iTunesSearchClient = mockk(),
            lyricsRepository = mockk(), audioTagWriter = mockk(), okHttpClient = client,
            downloadedTrackDao = db.downloadedTrackDao(), settingsPreferences = settings, applicationScope = this,
            moduleResolver = mockk(), segBridge = mockk(), offlineLicense = mockk(), moduleManager = mockk(),
            flacTranscoder = mockk(), losslessMusicApi = api, cachedPlaybackProvider = null,
        )
        val runner = TravelTransferRunner(context, db.travelDao(), storage, transferProvider, client, fakeClock, manager) { true }
        try {
            assertThat(runner.runTripTransfers(trip.tripId)).isEqualTo(TravelTransferResult.COMPLETED)
            coVerify(exactly = 1) { innerTube.fetchSongDetails(id) }
            coVerify(exactly = 1) {
                api.resolveStream(track.name, track.artist, 90, "Album", LosslessMusicApi.QUALITY_MAX_HI_RES, isDownload = true)
            }
            val saved = File(repository.buildPlayableQueue(trip.tripId).single().playbackUrl!!)
            assertThat(saved.readBytes()).isEqualTo(bytes)
            assertThat(saved.extension).isEqualTo("flac")
            assertThat(storage.isOwnedManagedPath(saved.path)).isTrue()
            assertThat(db.downloadedTrackDao().getAllList()).isEmpty()
            assertThat(manager.downloads.value).isEmpty()
            assertThat(repository.buildPreviewForSingleTrack(track).playableNowCount).isEqualTo(1)
            val saver = repository.buildPreviewForSingleTrack(track, qualityPolicy = TravelQualityPolicy.DATA_SAVER)
            assertThat(saver.eligibleManagedCount).isEqualTo(1)
            repository.endTripEarly(trip.tripId)
            assertThat(saved.exists()).isFalse()
        } finally {
            manager.downloadClient.dispatcher.executorService.shutdown()
            manager.downloadClient.connectionPool.evictAll()
        }
    }

    @Test
    fun permanentDownloadIsReusedAndMissingCopyCanBeDownloadedAgain() = runTest {
        val track = GeneratedTrack("Fixture", "Artist")
        val file = createDummyAudio("permanent.flac")
        db.downloadedTrackDao().insert(DownloadedTrackEntity(
            trackKey = TrackDownloadManager.makeDownloadKey(track.name, track.artist),
            title = track.name, artist = track.artist, filePath = file.path,
        ))
        val preview = repository.buildPreviewForSingleTrack(track)
        assertThat(preview.tracks.single().origin).isEqualTo(TravelAssetOrigin.PERMANENT_DOWNLOAD_REF)
        assertThat(preview.eligibleManagedCount).isEqualTo(0)
        val trip = repository.createTrip(preview, "Flight", fakeNowMs + 60_000L, zone.id)
        repository.endTripEarly(trip.tripId)
        assertThat(file.exists()).isTrue()
        file.delete()
        assertThat(repository.buildPreviewForSingleTrack(track).eligibleManagedCount).isEqualTo(1)
    }

    @Test
    fun missingDeviceFileAndRejectedArchiveItemNeverFallBackToTitleSearch() = runTest {
        for (url in listOf("/missing/song.mp3", "https://archive.org/details/unlicensed")) {
            val preview = repository.buildPreviewForSingleTrack(GeneratedTrack("Fixture", "Artist", url = url))
            assertThat(preview.canStart).isFalse()
            assertThat(preview.unavailableCount).isEqualTo(1)
        }
    }

    @Test
    fun sharedManagedAsset_retainedUntilAllActiveTripsExpire() = runTest {
        val sharedFixture = createDummyAudio("shared.flac", bytes = 4096)
        val tripA = repository.createTripFromManagedFixtures(
            name = "Trip A",
            fixtures = listOf(Triple("Shared", "Artist", sharedFixture)),
            expiresAtMs = fakeNowMs + 10_000L,
            displayTimeZoneId = zone.id,
        )
        val tripB = repository.createTripFromManagedFixtures(
            name = "Trip B",
            fixtures = listOf(Triple("Shared", "Artist", sharedFixture)),
            expiresAtMs = fakeNowMs + 50_000L,
            displayTimeZoneId = zone.id,
        )
        val managedFile = File(repository.buildPlayableQueue(tripA.tripId).first().playbackUrl!!)

        fakeNowMs += 15_000L
        assertThat(reconciler.reconcileNow(scheduleNext = false).removedAssets).isEqualTo(0)
        assertThat(managedFile.exists()).isTrue()
        assertThat(repository.buildPlayableQueue(tripB.tripId)).hasSize(1)

        fakeNowMs += 50_000L
        assertThat(reconciler.reconcileNow(scheduleNext = false).removedAssets).isEqualTo(1)
        assertThat(managedFile.exists()).isFalse()
    }

    @Test
    fun expiryDuringActivePlayback_defersDeleteUntilLeaseReleased() = runTest {
        val fixture = createDummyAudio("playing_now.flac", bytes = 5000)
        val trip = repository.createTripFromManagedFixtures(
            name = "Active Playback Trip",
            fixtures = listOf(Triple("Now Playing", "Artist", fixture)),
            expiresAtMs = fakeNowMs + 10_000L,
            displayTimeZoneId = zone.id,
        )
        val item = repository.buildPlayableQueue(trip.tripId).first()
        val managedFile = File(item.playbackUrl!!)
        TravelPlaybackLease.setActiveAsset(item.travelAssetId)

        fakeNowMs += 20_000L
        val firstPass = reconciler.reconcileNow(scheduleNext = false)
        assertThat(firstPass.deferredInUseAssets).isEqualTo(1)
        assertThat(firstPass.removedAssets).isEqualTo(0)
        assertThat(managedFile.exists()).isTrue()
        assertThat(db.travelDao().getTripById(trip.tripId)?.status).isEqualTo(TravelTripStatus.EXPIRED.name)
        assertThat(repository.buildPlayableQueue(trip.tripId)).isEmpty()

        // Release playback lease -> next reconcile removes file cleanly.
        TravelPlaybackLease.setActiveAsset(null)
        val secondPass = reconciler.reconcileNow(scheduleNext = false)
        assertThat(secondPass.removedAssets).isEqualTo(1)
        assertThat(secondPass.freedBytes).isEqualTo(5000L)
        assertThat(managedFile.exists()).isFalse()
        assertThat(db.travelDao().getTripById(trip.tripId)?.status).isEqualTo(TravelTripStatus.CLEANED.name)
    }

    @Test
    fun extendAndKeepOffline_preserveManagedAssetPastOriginalDeadline() = runTest {
        val fixtureKeep = createDummyAudio("keep.flac", bytes = 3000)
        val fixtureExt = createDummyAudio("extend.flac", bytes = 3000)
        val tripKeep = repository.createTripFromManagedFixtures(
            name = "Keep Trip",
            fixtures = listOf(Triple("Keep Song", "Artist", fixtureKeep)),
            expiresAtMs = fakeNowMs + 10_000L,
            displayTimeZoneId = zone.id,
        )
        val keepFile = File(repository.buildPlayableQueue(tripKeep.tripId).first().playbackUrl!!)
        assertThat(repository.keepTrackOffline(tripKeep.tripId, 0)).isTrue()

        val tripExt = repository.createTripFromManagedFixtures(
            name = "Extend Trip",
            fixtures = listOf(Triple("Ext Song", "Artist", fixtureExt)),
            expiresAtMs = fakeNowMs + 10_000L,
            displayTimeZoneId = zone.id,
        )
        val extFile = File(repository.buildPlayableQueue(tripExt.tripId).first().playbackUrl!!)
        assertThat(repository.extendTrip(tripExt.tripId, fakeNowMs + 100_000L)).isTrue()

        fakeNowMs += 20_000L
        assertThat(reconciler.reconcileNow(scheduleNext = false).removedAssets).isEqualTo(0)
        assertThat(keepFile.exists()).isTrue()
        assertThat(extFile.exists()).isTrue()
        assertThat(repository.buildPlayableQueue(tripExt.tripId)).hasSize(1)
    }

    @Test
    fun canonicalPathGuard_refusesDeletionOutsideManagedDir() {
        val outside = createDummyAudio("outside.flac", bytes = 2048)
        val traversal = File(storage.managedDir, "../outside.flac").path
        assertThat(storage.isOwnedManagedPath(outside.absolutePath)).isFalse()
        assertThat(storage.isOwnedManagedPath(traversal)).isFalse()
        assertThat(storage.deleteOwnedFile(outside.absolutePath).status)
            .isEqualTo(TravelStorage.DeleteOutcome.Status.REFUSED)
        assertThat(outside.exists()).isTrue()
    }

    @Test
    fun storageMargin_enforces512MbOrTenPercent() {
        val mb = 1024L * 1024L
        assertThat(storage.safetyMarginBytes(freeBytes = 2_000L * mb)).isEqualTo(512L * mb)
        assertThat(storage.safetyMarginBytes(freeBytes = 10_000L * mb)).isEqualTo(1_000L * mb)
        assertThat(storage.hasSufficientSpace(requiredBytes = 100L * mb, freeBytes = 550L * mb)).isFalse()
        assertThat(storage.hasSufficientSpace(requiredBytes = 100L * mb, freeBytes = 700L * mb)).isTrue()
    }

    @Test
    fun migration17To18_preservesExistingRowsAndCreatesTravelTables() {
        val dbFile = File(tempRoot, "migration_test.db")
        val sqlDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlDb.execSQL(
            """CREATE TABLE `saved_playlists` (
                `id` INTEGER NOT NULL,
                `title` TEXT NOT NULL,
                `subtitle` TEXT NOT NULL,
                `mode` TEXT NOT NULL,
                `tracksJson` TEXT NOT NULL,
                `createdAtMillis` INTEGER NOT NULL,
                `discoverSignature` TEXT,
                `customCoverUri` TEXT,
                `isPinned` INTEGER NOT NULL DEFAULT 0,
                `companionId` TEXT,
                PRIMARY KEY(`id`)
            )""",
        )
        sqlDb.execSQL(
            "INSERT INTO saved_playlists (id, title, subtitle, mode, tracksJson, createdAtMillis, isPinned) " +
                "VALUES (1, 'Roadtrip', '', 'custom', '[]', 1000, 0)",
        )
        sqlDb.close()

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(18) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        val supportDb = helper.writableDatabase
        TRAVEL_MODE_MIGRATION.migrate(supportDb)

        supportDb.query("SELECT title FROM saved_playlists WHERE id = 1").use { c ->
            assertThat(c.moveToFirst()).isTrue()
            assertThat(c.getString(0)).isEqualTo("Roadtrip")
        }
        val tables = mutableSetOf<String>()
        supportDb.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { c ->
            while (c.moveToNext()) tables += c.getString(0)
        }
        assertThat(tables).containsAtLeast("travel_trips", "travel_assets", "travel_trip_tracks")
        helper.close()
    }

    @Test
    fun perTripCleanupSummary_doesNotOverwriteEarlierCleanedTrip() = runTest {
        val fileA = createDummyAudio("trip_a.flac", bytes = 8000)
        val fileB = createDummyAudio("trip_b.flac", bytes = 2048)

        val tripA = repository.createTripFromManagedFixtures(
            name = "Trip A",
            fixtures = listOf(Triple("A", "Artist", fileA)),
            expiresAtMs = fakeNowMs + 10_000L,
            displayTimeZoneId = zone.id,
        )
        val tripB = repository.createTripFromManagedFixtures(
            name = "Trip B",
            fixtures = listOf(Triple("B", "Artist", fileB)),
            expiresAtMs = fakeNowMs + 50_000L,
            displayTimeZoneId = zone.id,
        )

        fakeNowMs += 15_000L
        reconciler.reconcileNow(scheduleNext = false)
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val summaryAAfterFirst = json.decodeFromString<TravelCleanupSummary>(
            db.travelDao().getTripById(tripA.tripId)!!.lastCleanupSummaryJson!!,
        )
        assertThat(summaryAAfterFirst.freedBytes).isEqualTo(8000L)

        fakeNowMs += 50_000L
        reconciler.reconcileNow(scheduleNext = false)
        val summaryAAfterSecond = json.decodeFromString<TravelCleanupSummary>(
            db.travelDao().getTripById(tripA.tripId)!!.lastCleanupSummaryJson!!,
        )
        val summaryB = json.decodeFromString<TravelCleanupSummary>(
            db.travelDao().getTripById(tripB.tripId)!!.lastCleanupSummaryJson!!,
        )
        assertThat(summaryAAfterSecond.freedBytes).isEqualTo(8000L)
        assertThat(summaryB.freedBytes).isEqualTo(2048L)
    }

    @Test
    fun reSavingPreviouslyDeletedFixtureKey_restoresAssetCleanly() = runTest {
        val fixture = createDummyAudio("repeat.flac", bytes = 4096)
        val first = repository.createTripFromManagedFixtures(
            name = "First",
            fixtures = listOf(Triple("Repeat", "Artist", fixture)),
            expiresAtMs = fakeNowMs + 10_000L,
            displayTimeZoneId = zone.id,
        )
        fakeNowMs += 20_000L
        reconciler.reconcileNow(scheduleNext = false)
        assertThat(db.travelDao().getTripById(first.tripId)?.status).isEqualTo(TravelTripStatus.CLEANED.name)

        val second = repository.createTripFromManagedFixtures(
            name = "Second",
            fixtures = listOf(Triple("Repeat", "Artist", fixture)),
            expiresAtMs = fakeNowMs + 20_000L,
            displayTimeZoneId = zone.id,
        )
        val queue = repository.buildPlayableQueue(second.tripId)
        assertThat(queue).hasSize(1)
        assertThat(File(queue.first().playbackUrl!!).exists()).isTrue()
    }

    @Test
    fun singleTrackSnapshot_referencesLocalFileWithoutDuplicatingOrDeleting() = runTest {
        val localFile = createDummyAudio("single_track.flac", bytes = 4096)
        val preview = repository.buildPreviewForSingleTrack(
            GeneratedTrack(name = "Solo Song", artist = "Solo Artist", url = localFile.absolutePath),
        )
        assertThat(preview.sourceKind).isEqualTo(TravelSourceKind.SINGLE_TRACK)
        assertThat(preview.alreadyLocalRefCount).isEqualTo(1)
        assertThat(preview.estimatedManagedBytes).isEqualTo(0L)

        val trip = repository.createTrip(
            preview = preview,
            name = "Solo Trip",
            expiresAtMs = fakeNowMs + 60_000L,
            displayTimeZoneId = zone.id,
        )
        assertThat(repository.buildPlayableQueue(trip.tripId)).hasSize(1)

        fakeNowMs += 120_000L
        val summary = reconciler.reconcileNow(scheduleNext = false)
        assertThat(summary.removedAssets).isEqualTo(0)
        assertThat(localFile.exists()).isTrue()
    }
}
