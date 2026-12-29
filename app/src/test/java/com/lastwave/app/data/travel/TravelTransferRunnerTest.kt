package com.lastwave.app.data.travel

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.lastwave.app.data.download.TrackDownloadManager
import com.lastwave.app.data.local.db.AppDatabase
import com.lastwave.app.data.lossless.LosslessMusicApi
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class TravelTransferRunnerTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var storage: TravelStorage
    private lateinit var provider: TravelTransferProvider
    private lateinit var runner: TravelTransferRunner
    private val downloadManager = mockk<TrackDownloadManager>()
    private val files = mutableMapOf<String, ByteArray>()
    private val requestedPaths = CopyOnWriteArrayList<String>()
    private var ignoreRangeHeader = false
    private var isUnmetered = true
    private var hasSpace = true
    private var nowMs = 1_000_000L

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storage = spyk(TravelStorage(context))
        every { storage.hasSufficientSpace(any(), any()) } answers { hasSpace }
        storage.managedDir.listFiles()?.forEach { it.deleteRecursively() }
        requestedPaths.clear()
        ignoreRangeHeader = false
        isUnmetered = true
        hasSpace = true
        nowMs = 1_000_000L

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val name = req.url.encodedPath.removePrefix("/files/")
                requestedPaths += name
                val data = files[name]
                    ?: return@addInterceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                val rangeHeader = if (ignoreRangeHeader) null else req.header("Range")
                if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                    val start = rangeHeader.removePrefix("bytes=").substringBefore('-').toIntOrNull() ?: 0
                    if (start >= data.size) {
                        return@addInterceptor Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(416)
                            .message("Range Not Satisfiable")
                            .body(ByteArray(0).toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    }
                    val slice = data.copyOfRange(start, data.size)
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Content-Range", "bytes $start-${data.size - 1}/${data.size}")
                        .body(slice.toResponseBody("audio/mpeg".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(data.toResponseBody("audio/mpeg".toMediaType()))
                        .build()
                }
            }
            .build()

        provider = mockk(relaxed = true)
        runner = TravelTransferRunner(
            context = context,
            dao = db.travelDao(),
            storage = storage,
            provider = provider,
            httpClient = client,
            clock = TravelClock { nowMs },
            downloadManager = downloadManager,
            testUnmeteredChecker = { isUnmetered },
        )
    }

    @After
    fun tearDown() {
        db.close()
        storage.managedDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    private fun sha1Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun fileUrl(name: String) = "https://archive.org/files/$name"

    private suspend fun insertPendingTrip(
        tripId: String,
        tracks: List<Pair<String, Int>>, // contentKey to priorityRank
        wifiOnly: Boolean = true,
        expiresAtMs: Long = nowMs + 60_000L,
        capBytes: Long = 100L * 1024L * 1024L,
        quality: TravelQualityPolicy = TravelQualityPolicy.ORIGINAL_BEST,
    ) {
        db.travelDao().insertTrip(
            TravelTripEntity(
                tripId = tripId,
                name = "Test Trip",
                sourceKind = TravelSourceKind.SAVED_PLAYLIST.name,
                sourceId = "1",
                status = TravelTripStatus.PREPARING.name,
                qualityPolicy = quality.name,
                wifiOnly = wifiOnly,
                storageCapBytes = capBytes,
                createdAtMs = nowMs,
                expiresAtMs = expiresAtMs,
                displayTimeZoneId = "UTC",
            ),
        )
        val assets = tracks.mapIndexed { idx, (key, _) ->
            val assetId = "asset_${tripId}_$idx"
            TravelAssetEntity(
                assetId = assetId,
                contentKey = key,
                origin = TravelAssetOrigin.TRIP_OWNED.name,
                providerId = key.substringBefore(':'),
                localUriOrPath = storage.targetFileFor(assetId, "mp3").absolutePath,
                state = TravelAssetState.PENDING.name,
                createdAtMs = nowMs,
            )
        }
        val rows = tracks.mapIndexed { idx, (_, priority) ->
            TravelTripTrackEntity(
                tripId = tripId,
                position = idx,
                trackTitle = "Track $idx",
                trackArtist = "Artist",
                trackAlbum = null,
                durationMs = null,
                sourceTrackKey = "k_$idx",
                assetId = "asset_${tripId}_$idx",
                itemStatus = TravelTrackStatus.PENDING.name,
                priorityRank = priority,
            )
        }
        for (a in assets) db.travelDao().insertAssetIfAbsent(a)
        db.travelDao().insertTripTracks(rows)
    }

    @Test
    fun unknownSizeHonorsCumulativeCapAndFailedTrackCanRetry() = runTest {
        val tripId = "saver"
        insertPendingTrip(
            tripId, listOf("mist:DATA_SAVER:track:a" to 0, "mist:DATA_SAVER:track:b" to 0),
            capBytes = 6000L, quality = TravelQualityPolicy.DATA_SAVER,
        )
        var size = 4096
        coEvery {
            downloadManager.downloadTemporaryTrack(any(), "Artist", null, null, null, LosslessMusicApi.QUALITY_DATA_SAVER, any(), any())
        } coAnswers {
            arg<File>(6).writeBytes(ByteArray(size))
            "mp3"
        }
        assertThat(runner.runTripTransfers(tripId)).isEqualTo(TravelTransferResult.FAILED)
        val rows = db.travelDao().getTripTracksWithAssets(tripId)
        assertThat(rows.first().isPlayableNow).isTrue()
        assertThat(rows.last().track.failureReason).contains("storage cap")
        assertThat(storage.managedDir.listFiles()?.size).isEqualTo(1)

        size = 1500
        assertThat(db.travelDao().retryFailedForTripTx(tripId)).isEqualTo(1)
        assertThat(runner.runTripTransfers(tripId)).isEqualTo(TravelTransferResult.COMPLETED)
        assertThat(db.travelDao().readyManagedBytes(tripId)).isEqualTo(5596L)
    }

    @Test
    fun expiryDuringTrackDownloadNeverPublishesTheResult() = runTest {
        insertPendingTrip("expired", listOf("mist:ORIGINAL_BEST:track:a" to 0))
        coEvery {
            downloadManager.downloadTemporaryTrack(any(), any(), any(), any(), any(), any(), any(), any())
        } coAnswers {
            arg<File>(6).writeBytes(ByteArray(4096))
            nowMs += 60_000L
            "flac"
        }
        assertThat(runner.runTripTransfers("expired")).isEqualTo(TravelTransferResult.EXPIRED_OR_CANCELLED)
        assertThat(storage.managedDir.listFiles()).isEmpty()
        assertThat(db.travelDao().getTripTracksWithAssets("expired").single().isPlayableNow).isFalse()
    }

    @Test
    fun resumesFromPartialFileWithRange206AndVerifiesSha1() = runTest {
        val data = ByteArray(8192) { (it % 251).toByte() }
        files["resume.mp3"] = data
        val partFile = storage.partialFileFor("asset_t1_0", "mp3")
        partFile.writeBytes(data.copyOfRange(0, 3000))

        insertPendingTrip("t1", listOf("ia:item/resume.mp3" to 0))
        coEvery { provider.resolveRenditionForContentKey("ia:item/resume.mp3", any()) } returns
            TravelTransferRendition(
                id = "resume.mp3",
                downloadUrl = fileUrl("resume.mp3"),
                extension = "mp3",
                mimeType = "audio/mpeg",
                codec = "MP3",
                sizeBytes = data.size.toLong(),
                checksumSpec = "sha1:${sha1Hex(data)}",
                resumable = true,
                rightsNote = "CC-BY",
            )

        val result = runner.runTripTransfers("t1")
        assertThat(result).isEqualTo(TravelTransferResult.COMPLETED)
        val target = storage.targetFileFor("asset_t1_0", "mp3")
        assertThat(target.readBytes()).isEqualTo(data)
        assertThat(partFile.exists()).isFalse()
        assertThat(db.travelDao().getTripById("t1")?.status).isEqualTo(TravelTripStatus.ACTIVE.name)
    }

    @Test
    fun serverIgnoringRange200_restartsCleanlyAndProducesExactFile() = runTest {
        ignoreRangeHeader = true
        val data = ByteArray(4096) { (it % 97).toByte() }
        files["full.mp3"] = data
        storage.partialFileFor("asset_t5_0", "mp3").writeBytes(ByteArray(1000) { 99 })

        insertPendingTrip("t5", listOf("ia:item/full.mp3" to 0))
        coEvery { provider.resolveRenditionForContentKey("ia:item/full.mp3", any()) } returns
            TravelTransferRendition("full.mp3", fileUrl("full.mp3"), "mp3", "audio/mpeg", "MP3", sizeBytes = 4096L, rightsNote = "PD")

        val result = runner.runTripTransfers("t5")
        assertThat(result).isEqualTo(TravelTransferResult.COMPLETED)
        assertThat(storage.targetFileFor("asset_t5_0", "mp3").readBytes()).isEqualTo(data)
    }

    @Test
    fun checksumMismatch_deletesPartialAndMarksFailed() = runTest {
        val data = ByteArray(4096) { 7 }
        files["corrupt.mp3"] = data

        insertPendingTrip("t2", listOf("ia:item/corrupt.mp3" to 0))
        coEvery { provider.resolveRenditionForContentKey("ia:item/corrupt.mp3", any()) } returns
            TravelTransferRendition(
                id = "corrupt.mp3",
                downloadUrl = fileUrl("corrupt.mp3"),
                extension = "mp3",
                mimeType = "audio/mpeg",
                codec = "MP3",
                sizeBytes = data.size.toLong(),
                checksumSpec = "sha1:${"0".repeat(40)}",
                resumable = true,
                rightsNote = "CC0",
            )

        val result = runner.runTripTransfers("t2")
        assertThat(result).isEqualTo(TravelTransferResult.FAILED)
        assertThat(storage.targetFileFor("asset_t2_0", "mp3").exists()).isFalse()
        assertThat(storage.partialFileFor("asset_t2_0", "mp3").exists()).isFalse()
        val row = db.travelDao().getTripTracksWithAssets("t2").single()
        assertThat(row.track.itemStatus).isEqualTo(TravelTrackStatus.FAILED.name)
        assertThat(row.track.failureReason).contains("Checksum")
    }

    @Test
    fun prioritizesHigherPriorityRankFirst() = runTest {
        files["low.mp3"] = ByteArray(2048) { 1 }
        files["high.mp3"] = ByteArray(2048) { 2 }

        insertPendingTrip("t3", listOf("ia:item/low.mp3" to 0, "ia:item/high.mp3" to 10))
        coEvery { provider.resolveRenditionForContentKey("ia:item/low.mp3", any()) } returns
            TravelTransferRendition("low.mp3", fileUrl("low.mp3"), "mp3", "audio/mpeg", "MP3", sizeBytes = 2048L, rightsNote = "PD")
        coEvery { provider.resolveRenditionForContentKey("ia:item/high.mp3", any()) } returns
            TravelTransferRendition("high.mp3", fileUrl("high.mp3"), "mp3", "audio/mpeg", "MP3", sizeBytes = 2048L, rightsNote = "PD")

        val result = runner.runTripTransfers("t3")
        assertThat(result).isEqualTo(TravelTransferResult.COMPLETED)
        assertThat(requestedPaths).containsExactly("high.mp3", "low.mp3").inOrder()
    }

    @Test
    fun wifiOnlyTrip_waitsWhenMetered() = runTest {
        isUnmetered = false
        insertPendingTrip("t4", listOf("ia:item/a.mp3" to 0), wifiOnly = true)

        val result = runner.runTripTransfers("t4")
        assertThat(result).isEqualTo(TravelTransferResult.WAITING_FOR_WIFI)
        assertThat(requestedPaths).isEmpty()
    }

    @Test
    fun lowStorage_pausesBeforeDownloading() = runTest {
        hasSpace = false
        files["big.mp3"] = ByteArray(2048) { 5 }
        insertPendingTrip("t6", listOf("ia:item/big.mp3" to 0))
        coEvery { provider.resolveRenditionForContentKey("ia:item/big.mp3", any()) } returns
            TravelTransferRendition("big.mp3", fileUrl("big.mp3"), "mp3", "audio/mpeg", "MP3", sizeBytes = 2048L, rightsNote = "PD")

        val result = runner.runTripTransfers("t6")
        assertThat(result).isEqualTo(TravelTransferResult.LOW_STORAGE)
        assertThat(requestedPaths).isEmpty()
    }
}
