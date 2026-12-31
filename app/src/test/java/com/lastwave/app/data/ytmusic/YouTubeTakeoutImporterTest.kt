package com.lastwave.app.data.ytmusic

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.lastwave.app.data.local.db.AppDatabase
import com.lastwave.app.data.local.db.ListeningHistoryEntity
import com.lastwave.app.data.local.db.insertNewListens
import com.lastwave.app.data.local.db.listeningEventId
import com.lastwave.app.data.local.db.listeningTrackKey
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class YouTubeTakeoutImporterTest {

    private fun sampleJson(): String = """
        [
          {
            "header": "YouTube Music",
            "title": "Watched Midnight City",
            "titleUrl": "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
            "subtitles": [{"name": "M83 - Topic", "url": "https://music.youtube.com/channel/UC123"}],
            "time": "2026-01-15T10:00:00.000Z"
          },
          {
            "header": "YouTube",
            "title": "Watched Cooking Tutorial",
            "titleUrl": "https://www.youtube.com/watch?v=abc",
            "subtitles": [{"name": "Chef"}],
            "time": "2026-01-15T10:05:00.000Z"
          },
          {
            "header": "YouTube Music",
            "title": "Searched for synthwave",
            "time": "2026-01-15T10:06:00.000Z"
          },
          {
            "header": "YouTube Music",
            "title": "Watched Ad Video",
            "titleUrl": "https://music.youtube.com/watch?v=ad1",
            "details": [{"name": "From Google Ads"}],
            "time": "2026-01-15T10:07:00.000Z"
          },
          {
            "header": "YouTube Music",
            "title": "Watched a video that has been removed",
            "time": "2026-01-15T10:08:00.000Z"
          },
          {
            "header": "YouTube",
            "title": "Watched Starboy",
            "titleUrl": "https://music.youtube.com/watch?v=star123",
            "subtitles": [{"name": "The Weeknd"}],
            "time": "2026-01-15T10:12:00.000Z"
          },
          {
            "header": "YouTube Music",
            "title": "Watched Bad Timestamp",
            "time": "not-a-date"
          }
        ]
    """.trimIndent()

    @Test fun parsesOnlyYouTubeMusicRowsAndNeverFabricatesDuration() {
        val result = YouTubeTakeoutParser.parseJsonArray(
            ByteArrayInputStream(sampleJson().toByteArray(Charsets.UTF_8)),
            accountScope = "acctA",
        )
        assertThat(result.events).hasSize(2)
        assertThat(result.skippedNonMusic).isEqualTo(4)
        assertThat(result.skippedInvalid).isEqualTo(1)
        val first = result.events[0]
        assertThat(first.title).isEqualTo("Midnight City")
        assertThat(first.artist).isEqualTo("M83")
        assertThat(first.source).isEqualTo(SOURCE_YOUTUBE_TAKEOUT)
        assertThat(first.sourceAccount).isEqualTo("accta")
        assertThat(first.durationMs).isEqualTo(0L)
        assertThat(first.album).isEmpty()
    }

    @Test fun zipImportWorksAndRejectsPathTraversal() {
        val goodZip = ByteArrayOutputStream().use { out ->
            ZipOutputStream(out).use { zos ->
                zos.putNextEntry(ZipEntry("Takeout/YouTube and YouTube Music/history/watch-history.json"))
                zos.write(sampleJson().toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            out.toByteArray()
        }
        val parsed = YouTubeTakeoutParser.parse(ByteArrayInputStream(goodZip), "takeout.zip", "acctA")
        assertThat(parsed.events).hasSize(2)

        val evilZip = ByteArrayOutputStream().use { out ->
            ZipOutputStream(out).use { zos ->
                zos.putNextEntry(ZipEntry("../evil/watch-history.json"))
                zos.write(sampleJson().toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            out.toByteArray()
        }
        assertThrows(IOException::class.java) {
            YouTubeTakeoutParser.parse(ByteArrayInputStream(evilZip), "evil.zip", "acctA")
        }
    }

    @Test fun overlapDedupPreservesTenPlusFiveMinusTwoEqualsThirteenAndMeasuredTimeOnly() {
        runBlocking {
            val ctx = RuntimeEnvironment.getApplication()
            val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
            try {
                val dao = db.listeningHistoryDao()
                val baseMs = 1_735_689_600_000L // 2025-01-01T00:00:00Z
                val takeout = (0 until 10).map { i ->
                    val ts = baseMs + i * 600_000L
                    val key = listeningTrackKey("Song $i", "Artist $i")
                    ListeningHistoryEntity(
                        eventId = listeningEventId(SOURCE_YOUTUBE_TAKEOUT, "acct", ts, key),
                        trackKey = key,
                        title = "Song $i",
                        artist = "Artist $i",
                        listenedAtMillis = ts,
                        durationMs = 0L,
                        source = SOURCE_YOUTUBE_TAKEOUT,
                        sourceAccount = "acct",
                    )
                }
                assertThat(dao.insertNewListens(takeout)).isEqualTo(10)
                // Re-import twice -> zero new rows.
                assertThat(dao.insertNewListens(takeout)).isEqualTo(0)

                val local = buildList {
                    // 2 overlapping plays (within 180 s of takeout Song 0 and Song 1) with measured duration.
                    repeat(2) { i ->
                        val ts = baseMs + i * 600_000L + 30_000L
                        val key = listeningTrackKey("Song $i", "Artist $i")
                        add(
                            ListeningHistoryEntity(
                                eventId = listeningEventId("local", "", ts, key),
                                trackKey = key,
                                title = "Song $i",
                                artist = "Artist $i",
                                listenedAtMillis = ts,
                                durationMs = 180_000L,
                                source = "local",
                                sourceAccount = "",
                            ),
                        )
                    }
                    // 3 distinct local plays with measured duration.
                    repeat(3) { i ->
                        val idx = 100 + i
                        val ts = baseMs + idx * 600_000L
                        val key = listeningTrackKey("Local $i", "Artist $i")
                        add(
                            ListeningHistoryEntity(
                                eventId = listeningEventId("local", "", ts, key),
                                trackKey = key,
                                title = "Local $i",
                                artist = "Artist $i",
                                listenedAtMillis = ts,
                                durationMs = 200_000L,
                                source = "local",
                                sourceAccount = "",
                            ),
                        )
                    }
                }
                assertThat(dao.insertNewListens(local)).isEqualTo(3)
                assertThat(dao.getAll()).hasSize(13)
                // Unknown duration rows from Takeout never inflate getListeningTimeMs() with 210_000L!
                assertThat(dao.getListeningTimeMs()).isEqualTo(3L * 200_000L)

                val coverage = dao.getSourceCoverage()
                assertThat(coverage.first { it.source == SOURCE_YOUTUBE_TAKEOUT }.unknownDurationCount).isEqualTo(10L)
                // Delete Takeout only -> local rows remain intact.
                assertThat(dao.deleteBySourceAndAccount(SOURCE_YOUTUBE_TAKEOUT, "acct")).isEqualTo(10)
                assertThat(dao.getAll()).hasSize(3)
            } finally {
                db.close()
            }
        }
    }

    @Test fun benchmarkStreamingParseOneHundredThousandRecords() {
        val sb = StringBuilder(14_000_000)
        sb.append('[')
        for (i in 0 until 100_000) {
            if (i > 0) sb.append(',')
            val day = 1 + (i % 28)
            val month = 1 + ((i / 28) % 12)
            val year = 2020 + (i / 336) % 6
            val sec = i % 60
            val min = (i / 60) % 60
            sb.append(
                """{"header":"YouTube Music","title":"Watched Track $i","titleUrl":"https://music.youtube.com/watch?v=x$i","subtitles":[{"name":"Artist ${i % 200} - Topic"}],"time":"%04d-%02d-%02dT00:%02d:%02d.000Z"}"""
                    .format(year, month, day, min, sec),
            )
        }
        sb.append(']')
        val bytes = sb.toString().toByteArray(Charsets.UTF_8)
        val t0 = System.nanoTime()
        val parsed = YouTubeTakeoutParser.parseJsonArray(ByteArrayInputStream(bytes), "bench")
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        println("TAKEOUT_BENCH_100K: events=${parsed.events.size} bytes=${bytes.size} elapsedMs=$elapsedMs")
        assertThat(parsed.events).hasSize(100_000)
        assertThat(parsed.events.first().durationMs).isEqualTo(0L)
    }
}
