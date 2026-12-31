package com.lastwave.app.data.rediscover

import com.google.common.truth.Truth.assertThat
import com.lastwave.app.data.scrobbler.LibreFmClient
import com.lastwave.app.data.scrobbler.ListenBrainzClient
import com.lastwave.app.data.scrobbler.ScrobblerAccount
import com.lastwave.app.data.ytmusic.YtConnection
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class RediscoverRankerTest {

    private val zone = ZoneOffset.UTC
    private val nowMs = LocalDate.of(2026, 12, 30).atStartOfDay(zone).toInstant().toEpochMilli()
    private val day = RediscoverRanker.DAY_MS

    private fun cand(
        title: String,
        artist: String,
        daysAgo: Int,
        plays: Long = 5,
        distinctDays: Long = 3,
        liked: Boolean = false,
        videoId: String? = null,
        album: String = "",
        podcast: Boolean = false,
        offline: Boolean = false,
        onThisDay: Boolean = false,
    ) = RediscoverCandidate(
        title = title,
        artist = artist,
        album = album,
        videoId = videoId,
        playCount = plays,
        distinctDays = distinctDays,
        lastPlayedAtMillis = if (daysAgo < 0) 0L else nowMs - daysAgo * day,
        isLiked = liked,
        isPodcast = podcast,
        isPlayableOffline = offline,
        isOnThisDay = onThisDay,
    )

    @Test
    fun emptyAndSparseHistory_produceEmptyShelfAndSeparateUnplayedFavorites() {
        val empty = RediscoverRanker.rank(emptyList(), RediscoverWindow.DAYS_30, nowMs, "acct")
        assertThat(empty.shelf).isEmpty()
        assertThat(empty.allRanked).isEmpty()
        assertThat(empty.unplayedFavorites).isEmpty()

        val sparse = RediscoverRanker.rank(
            listOf(
                cand("New Fav", "Artist A", daysAgo = -1, plays = 0, liked = true),
                cand("Only Once", "Artist B", daysAgo = 90, plays = 1, liked = false),
                cand("Twice Only", "Artist C", daysAgo = 90, plays = 2, liked = false),
            ),
            RediscoverWindow.DAYS_30,
            nowMs,
            "acct",
        )
        assertThat(sparse.shelf).isEmpty()
        assertThat(sparse.unplayedFavorites.map { it.title }).containsExactly("New Fav")
        assertThat(sparse.unplayedFavorites.single().reason).contains("not played yet")
    }

    @Test
    fun exactThresholdsAt30_60_90_DaysAreRespected() {
        val candidates = listOf(
            cand("Day29", "A", daysAgo = 29, plays = 5),
            cand("Day30", "B", daysAgo = 30, plays = 5),
            cand("Day59", "C", daysAgo = 59, plays = 5),
            cand("Day60", "D", daysAgo = 60, plays = 5),
            cand("Day89", "E", daysAgo = 89, plays = 5),
            cand("Day90", "F", daysAgo = 90, plays = 5),
        )
        assertThat(
            RediscoverRanker.rank(candidates, RediscoverWindow.DAYS_30, nowMs, "a").allRanked.map { it.title },
        ).containsExactly("Day30", "Day59", "Day60", "Day89", "Day90")
        assertThat(
            RediscoverRanker.rank(candidates, RediscoverWindow.DAYS_60, nowMs, "a").allRanked.map { it.title },
        ).containsExactly("Day60", "Day89", "Day90")
        assertThat(
            RediscoverRanker.rank(candidates, RediscoverWindow.DAYS_90, nowMs, "a").allRanked.map { it.title },
        ).containsExactly("Day90")
    }

    @Test
    fun distinctRecordingsWithSimilarTitlesAndVideoIdsStaySeparate() {
        val studio = cand("Everlong", "Foo Fighters", daysAgo = 100, plays = 10, videoId = "vidStudio")
        val live = cand("Everlong (Live)", "Foo Fighters", daysAgo = 100, plays = 6, videoId = "vidLive")
        val acoustic = cand("Everlong (Acoustic)", "Foo Fighters", daysAgo = 100, plays = 4)

        val snap = RediscoverRanker.rank(listOf(studio, live, acoustic), RediscoverWindow.DAYS_30, nowMs, "a")
        assertThat(snap.allRanked).hasSize(3)
        assertThat(RediscoverRanker.isCompatibleVersion("Everlong", "Everlong (Official Video)")).isTrue()
        assertThat(RediscoverRanker.isCompatibleVersion("Everlong", "Everlong (Live)")).isFalse()
        assertThat(RediscoverRanker.isCompatibleVersion("Everlong (Live)", "Everlong (Acoustic)")).isFalse()
    }

    @Test
    fun excludesCurrentRecentPodcastsExcludedSnoozedAndHonorsSnoozeExpiry() {
        val snap = RediscoverRanker.rank(
            candidates = listOf(
                cand("Current", "A", daysAgo = 90, plays = 10, videoId = "curVid"),
                cand("Recent", "B", daysAgo = 90, plays = 10),
                cand("Podcast Ep", "Podcast", daysAgo = 90, plays = 10),
                cand("Excluded", "C", daysAgo = 90, plays = 10),
                cand("Snoozed Active", "D", daysAgo = 90, plays = 10),
                cand("Snoozed Expired", "E", daysAgo = 90, plays = 10),
                cand("Valid", "F", daysAgo = 82, plays = 5, distinctDays = 2),
            ),
            window = RediscoverWindow.DAYS_30,
            nowMillis = nowMs,
            accountFingerprint = "a",
            currentVideoId = "curVid",
            recentTrackKeys = setOf("recent|b"),
            excludedKeys = setOf("excluded|c"),
            activeSnoozes = mapOf(
                "snoozed active|d" to nowMs + day,
                "snoozed expired|e" to nowMs - 1L,
            ),
            zoneId = zone,
        )
        assertThat(snap.allRanked.map { it.title }).containsExactly("Snoozed Expired", "Valid")
        val valid = snap.allRanked.single { it.title == "Valid" }
        assertThat(valid.reason).isEqualTo("Last played 82 days ago")
    }

    @Test
    fun logScaledEngagementAndConsistencyPreventRepeatLoopDomination() {
        val looped = RediscoverRanker.scoreCandidate(playCount = 200, distinctDays = 1, isLiked = false, daysSinceLastListen = 60)
        val steadyFav = RediscoverRanker.scoreCandidate(playCount = 20, distinctDays = 10, isLiked = true, daysSinceLastListen = 180)
        assertThat(steadyFav).isGreaterThan(looped)
    }

    @Test
    fun artistDiversityAndAlbumSpreadAndStableDailyRanking() {
        val candidates = buildList {
            repeat(5) { i -> add(cand("Song $i", "Same Artist", daysAgo = 120 + i, plays = 20, album = "Album X")) }
            repeat(10) { i -> add(cand("Other $i", "Artist $i", daysAgo = 100 + i, plays = 10, album = "Alb $i")) }
        }
        val first = RediscoverRanker.rank(candidates, RediscoverWindow.DAYS_30, nowMs, "acct", zoneId = zone)
        val second = RediscoverRanker.rank(candidates, RediscoverWindow.DAYS_30, nowMs, "acct", zoneId = zone)
        assertThat(first.shelf.map { it.id }).isEqualTo(second.shelf.map { it.id })
        assertThat(first.shelf.count { it.artist == "Same Artist" }).isAtMost(2)
        assertThat(first.shelf).hasSize(12)
    }

    @Test
    fun reasonsAreTruthfulForFavoritesHeavyPlaysAndRecency() {
        val oct = LocalDate.of(2026, 10, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        assertThat(
            RediscoverRanker.reasonFor(playCount = 4, distinctDays = 2, isLiked = true, lastPlayedAtMillis = oct, daysSinceLastListen = 90, zoneId = zone),
        ).isEqualTo("A favourite from October")
        assertThat(
            RediscoverRanker.reasonFor(playCount = 18, distinctDays = 5, isLiked = false, lastPlayedAtMillis = oct, daysSinceLastListen = 60, zoneId = zone),
        ).isEqualTo("Played 18 times")
        assertThat(
            RediscoverRanker.reasonFor(playCount = 4, distinctDays = 2, isLiked = false, lastPlayedAtMillis = oct, daysSinceLastListen = 82, zoneId = zone),
        ).isEqualTo("Last played 82 days ago")
    }

    @Test
    fun accountScopeIsolatesCustomServersAndLogout() {
        val publicLb = buildRediscoverAccountScope(
            includeLocal = false,
            ytConnection = YtConnection.DISCONNECTED,
            lastfmUsername = "Alice",
            listenBrainz = ScrobblerAccount("tok", "alice", ""),
            libreFm = ScrobblerAccount(),
        )
        val customLb = buildRediscoverAccountScope(
            includeLocal = false,
            ytConnection = YtConnection.DISCONNECTED,
            lastfmUsername = "Alice",
            listenBrainz = ScrobblerAccount("tok", "alice", "https://lb.example.org"),
            libreFm = ScrobblerAccount(),
        )
        assertThat(publicLb.listenBrainzDefaultServer).isTrue()
        assertThat(publicLb.listenBrainzUser).isEqualTo("alice")
        assertThat(customLb.listenBrainzDefaultServer).isFalse()
        assertThat(customLb.listenBrainzUser).isEmpty()
        assertThat(publicLb.fingerprint).isNotEqualTo(customLb.fingerprint)
        assertThat(publicLb.listenBrainzAccount).isEqualTo("${ListenBrainzClient.DEFAULT_SERVER}|alice")
        assertThat(
            buildRediscoverAccountScope(true, YtConnection.DISCONNECTED, "", ScrobblerAccount(), ScrobblerAccount("t", "bob", "")).libreFmAccount,
        ).isEqualTo("${LibreFmClient.DEFAULT_SERVER}|bob")
        val guestScope = buildRediscoverAccountScope(true, YtConnection.DISCONNECTED, "", ScrobblerAccount(), ScrobblerAccount())
        val noLocalScope = buildRediscoverAccountScope(false, YtConnection.DISCONNECTED, "", ScrobblerAccount(), ScrobblerAccount())
        assertThat(guestScope.ytTakeoutAccount).isEqualTo("default")
        assertThat(noLocalScope.ytTakeoutAccount).isEmpty()
    }

    @Test
    fun filterSnapshotImmediatelyRemovesNewlyPlayedAndUpdatesOfflineState() {
        val snap = RediscoverRanker.rank(
            listOf(
                cand("Keep", "A", daysAgo = 90, plays = 5),
                cand("Replay", "B", daysAgo = 90, plays = 5),
            ),
            RediscoverWindow.DAYS_30,
            nowMs,
            "acct",
        )
        val filtered = RediscoverRanker.filterSnapshot(
            snapshot = snap,
            nowMillis = nowMs,
            currentVideoId = null,
            currentTrackKey = null,
            recentTrackKeys = setOf("replay|b"),
            excludedKeys = emptySet(),
            activeSnoozes = emptyMap(),
            unavailableIds = emptySet(),
            offlineKeys = setOf("keep|a"),
        )
        assertThat(filtered.shelf.map { it.title }).containsExactly("Keep")
        assertThat(filtered.shelf.single().isPlayableOffline).isTrue()
    }

    @Test
    fun sortTracksReordersByBestMatchOldestAndMostPlayed() {
        val snap = RediscoverRanker.rank(
            listOf(
                cand("Recent Heavy", "A", daysAgo = 40, plays = 30, distinctDays = 6, liked = true),
                cand("Ancient Light", "B", daysAgo = 400, plays = 4, distinctDays = 2),
                cand("Mid Steady", "C", daysAgo = 120, plays = 12, distinctDays = 5, liked = true),
            ),
            RediscoverWindow.DAYS_30,
            nowMs,
            "acct",
            zoneId = zone,
        )
        val best = RediscoverRanker.sortTracks(snap.allRanked, RediscoverSort.BEST_MATCH).map { it.title }
        val oldest = RediscoverRanker.sortTracks(snap.allRanked, RediscoverSort.OLDEST).map { it.title }
        val mostPlayed = RediscoverRanker.sortTracks(snap.allRanked, RediscoverSort.MOST_PLAYED).map { it.title }

        assertThat(oldest).containsExactly("Ancient Light", "Mid Steady", "Recent Heavy").inOrder()
        assertThat(mostPlayed).containsExactly("Recent Heavy", "Mid Steady", "Ancient Light").inOrder()
        assertThat(best).isEqualTo(snap.allRanked.map { it.title })
    }
}
