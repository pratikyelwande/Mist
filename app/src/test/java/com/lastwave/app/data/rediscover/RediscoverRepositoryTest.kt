package com.lastwave.app.data.rediscover

import android.app.Application
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.lastwave.app.data.local.db.AppDatabase
import com.lastwave.app.data.local.db.ListeningHistoryEntity
import com.lastwave.app.data.local.db.SongPlayStatsEntity
import com.lastwave.app.data.local.db.scrobbleListen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
class RediscoverRepositoryTest {

    private lateinit var db: AppDatabase
    private val zone = ZoneOffset.UTC
    private val nowMs = LocalDate.of(2026, 12, 30).atStartOfDay(zone).toInstant().toEpochMilli()
    private val day = RediscoverRanker.DAY_MS

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After fun teardown() {
        db.close()
    }

    @Test fun sqlAggregationIsolatesAccountsExcludesAmbiguousAndRecentAndDedupsDuplicates() { runBlocking {
        val dao = db.listeningHistoryDao()
        val rows = listOf(
            // Local track played 4 distinct days > 60d ago + 1 duplicate same second
            scrobbleListen("local", "", "Local Gem", "Artist 1", "Alb 1", nowMs - 65 * day),
            scrobbleListen("local", "", "Local Gem", "Artist 1", "Alb 1", nowMs - 65 * day + 200),
            scrobbleListen("local", "", "Local Gem", "Artist 1", "Alb 1", nowMs - 70 * day),
            scrobbleListen("local", "", "Local Gem", "Artist 1", "Alb 1", nowMs - 80 * day),
            // Foreign account row (must never leak!)
            scrobbleListen("lastfm", "other_user", "Foreign Secret", "Artist 2", "", nowMs - 90 * day),
            scrobbleListen("lastfm", "other_user", "Foreign Secret", "Artist 2", "", nowMs - 91 * day),
            scrobbleListen("lastfm", "other_user", "Foreign Secret", "Artist 2", "", nowMs - 92 * day),
            // Ambiguous remote row with blank sourceAccount (must never leak!)
            scrobbleListen("lastfm", "", "Ambiguous", "Artist 3", "", nowMs - 90 * day),
            // Active Last.fm user track
            scrobbleListen("lastfm", "alice", "Alice Classic", "Artist 4", "", nowMs - 90 * day),
            scrobbleListen("lastfm", "alice", "Alice Classic", "Artist 4", "", nowMs - 92 * day),
            scrobbleListen("lastfm", "alice", "Alice Classic", "Artist 4", "", nowMs - 95 * day),
            // Track played old AND recently -> HAVING MAX excludes it
            scrobbleListen("local", "", "Replayed", "Artist 5", "", nowMs - 90 * day),
            scrobbleListen("local", "", "Replayed", "Artist 5", "", nowMs - 91 * day),
            scrobbleListen("local", "", "Replayed", "Artist 5", "", nowMs - 92 * day),
            scrobbleListen("local", "", "Replayed", "Artist 5", "", nowMs - 5 * day),
            // YouTube Takeout rows scoped to acctA vs acctB
            scrobbleListen("youtube_takeout", "accta", "YT Old", "Artist 6", "", nowMs - 90 * day),
            scrobbleListen("youtube_takeout", "accta", "YT Old", "Artist 6", "", nowMs - 91 * day),
            scrobbleListen("youtube_takeout", "accta", "YT Old", "Artist 6", "", nowMs - 92 * day),
            scrobbleListen("youtube_takeout", "acctb", "Foreign YT", "Artist 7", "", nowMs - 90 * day),
        )
        dao.insert(rows)

        val result = dao.getRediscoverCandidates(
            includeLocal = 1,
            lastfmAccount = "alice",
            listenBrainzAccount = "",
            listenBrainzUser = "",
            listenBrainzDefaultServer = 0,
            libreFmAccount = "",
            libreFmUser = "",
            libreFmDefaultServer = 0,
            ytTakeoutAccount = "accta",
            maxLastPlayedMs = nowMs - 30 * day,
            limit = 100,
        )
        assertThat(result.map { it.title }).containsExactly("Local Gem", "Alice Classic", "YT Old")
        val gem = result.single { it.title == "Local Gem" }
        assertThat(gem.playCount).isEqualTo(3L)
        assertThat(gem.distinctDays).isEqualTo(3L)

        // Switching off local & signing out Last.fm leaves zero rows
        val loggedOut = dao.getRediscoverCandidates(
            includeLocal = 0,
            lastfmAccount = "",
            listenBrainzAccount = "",
            listenBrainzUser = "",
            listenBrainzDefaultServer = 0,
            libreFmAccount = "",
            libreFmUser = "",
            libreFmDefaultServer = 0,
            ytTakeoutAccount = "",
            maxLastPlayedMs = nowMs - 30 * day,
            limit = 100,
        )
        assertThat(loggedOut).isEmpty()

        // History deletion clears immediately
        dao.clearAll()
        assertThat(
            dao.getRediscoverCandidates(1, "alice", "", "", 0, "", "", 0, "", nowMs - 30 * day, 100),
        ).isEmpty()
    } }

    @Test fun onThisDayReturnsOnlyPreviousYearsSameMonthDay() { runBlocking {
        val dao = db.listeningHistoryDao()
        val prevYear = LocalDate.of(2025, 12, 30).atStartOfDay(zone).plusHours(12).toInstant().toEpochMilli()
        val thisYear = LocalDate.of(2026, 12, 30).atStartOfDay(zone).plusHours(12).toInstant().toEpochMilli()
        dao.insert(
            listOf(
                scrobbleListen("local", "", "Throwback", "A", "", prevYear),
                scrobbleListen("local", "", "Today Only", "B", "", thisYear),
            ),
        )
        val beforeYearStart = LocalDate.of(2026, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val hits = dao.getOnThisDayCandidates(1, "", "", "", 0, "", "", 0, "", "12-30", beforeYearStart, 40)
        assertThat(hits.map { it.title }).containsExactly("Throwback")
    } }

    @Test fun largeHistoryBoundedQueryAndRankingBenchmark() { runBlocking {
        val dao = db.listeningHistoryDao()
        val statsDao = db.songPlayStatsDao()
        val batch = ArrayList<ListeningHistoryEntity>(10_000)
        for (i in 0 until 10_000) {
            val trackIdx = i % 1_000
            val ts = nowMs - (35L + (i % 400)) * day - (i % 60) * 1_000L
            batch += scrobbleListen("local", "", "Track $trackIdx", "Artist ${trackIdx % 120}", "Album ${trackIdx % 40}", ts)
        }
        dao.insert(batch)
        statsDao.upsert(SongPlayStatsEntity("track 1|artist 1", "Track 1", "Artist 1", "vid1", playCount = 9, lastPlayedAtMillis = nowMs - 80 * day))

        val startMs = System.nanoTime()
        val rows = dao.getRediscoverCandidates(1, "", "", "", 0, "", "", 0, "", nowMs - 30 * day, 400)
        val ranked = RediscoverRanker.rank(
            candidates = rows.map {
                RediscoverCandidate(
                    title = it.title,
                    artist = it.artist,
                    album = it.album,
                    playCount = it.playCount,
                    distinctDays = it.distinctDays,
                    lastPlayedAtMillis = it.lastPlayedAtMillis,
                )
            },
            window = RediscoverWindow.DAYS_30,
            nowMillis = nowMs,
            accountFingerprint = "bench",
            zoneId = zone,
        )
        val elapsedMs = (System.nanoTime() - startMs) / 1_000_000L
        println("REDISCOVER_BENCH: rows=${rows.size} shelf=${ranked.shelf.size} elapsedMs=$elapsedMs")
        assertThat(rows.size).isEqualTo(400)
        assertThat(ranked.shelf.size).isEqualTo(20)
        assertThat(elapsedMs).isLessThan(5_000L)
    } }
}
