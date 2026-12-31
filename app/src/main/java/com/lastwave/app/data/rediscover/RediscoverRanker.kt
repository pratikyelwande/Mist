package com.lastwave.app.data.rediscover

import com.lastwave.app.util.ArtistHelper
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ln

/**
 * Deterministic, explainable on-device scorer for Rediscover.
 *
 * Weights (normalized, sum = 1.0):
 * - 40% engagement: log-scaled qualified play count so repeat loops cannot dominate
 * - 25% liked status
 * - 25% time since last listen, capped at 365 days
 * - 10% listening consistency across distinct days
 */
object RediscoverRanker {
    const val DAY_MS = 86_400_000L
    const val SNOOZE_DURATION_MS = 30L * DAY_MS
    const val MIN_SHELF_SIZE = 10
    const val MAX_SHELF_SIZE = 20
    const val MIN_QUALIFIED_PLAYS = 3L

    const val WEIGHT_ENGAGEMENT = 0.40
    const val WEIGHT_LIKED = 0.25
    const val WEIGHT_RECENCY = 0.25
    const val WEIGHT_CONSISTENCY = 0.10

    private const val ENGAGEMENT_SATURATION = 50.0
    private const val CONSISTENCY_SATURATION = 10.0
    private const val RECENCY_CAP_DAYS = 365.0
    private const val DAILY_JITTER_AMPLITUDE = 0.02
    private const val MAX_PER_ARTIST_IN_SHELF = 2
    private const val MIN_ON_THIS_DAY_ITEMS = 2

    private val topicSuffix by lazy { Regex("""(?i)\s*-\s*topic$""") }
    private val vevoSuffix by lazy { Regex("""(?i)\s*vevo$""") }
    private val cosmeticVideoSuffix by lazy {
        Regex("""(?i)\s*[\(\[](official\s*(music\s*)?video|official\s*audio|visualizer|lyric\s*video|lyrics|hd|4k|hq)[\)\]]""")
    }
    private val collapseSpaces by lazy { Regex("""\s+""") }
    private val versionMarker by lazy {
        Regex("""(?i)\b(live|acoustic|remix|unplugged|demo|instrumental|karaoke|slowed|reverb|sped\s*up|mono|stereo|radio\s*edit|extended|deluxe|remaster(?:ed)?|version|edit|cover|session)\b""")
    }

    /**
     * Conservative identity key used for deduplication and matching.
     * Strips only cosmetic upload tags (Topic/VEVO/Official Video/Lyrics) and keeps
     * recording qualifiers like `(Live)`, `(Acoustic)`, `(Remix)`, or `(Demo)` intact
     * so different recordings are never collapsed together.
     */
    fun identityKey(title: String, artist: String): String {
        val cleanTitle = title.trim()
            .replace(cosmeticVideoSuffix, "")
            .replace(collapseSpaces, " ")
            .trim()
            .ifBlank { title.trim() }
            .lowercase(Locale.ROOT)
        val cleanArtist = artist.trim()
            .replace(topicSuffix, "")
            .replace(vevoSuffix, "")
            .replace(collapseSpaces, " ")
            .trim()
            .ifBlank { artist.trim() }
            .lowercase(Locale.ROOT)
        return "$cleanTitle|$cleanArtist"
    }

    /** Validates that a provider search hit does not swap e.g. a studio track for a live version. */
    fun isCompatibleVersion(expectedTitle: String, candidateTitle: String): Boolean {
        val expectedMarkers = versionMarker.findAll(expectedTitle).map { it.value.lowercase(Locale.ROOT) }.toSet()
        val candidateMarkers = versionMarker.findAll(candidateTitle).map { it.value.lowercase(Locale.ROOT) }.toSet()
        return expectedMarkers == candidateMarkers
    }

    fun isPodcastCandidate(title: String, artist: String, explicitPodcast: Boolean): Boolean {
        if (explicitPodcast) return true
        val lowerArtist = artist.trim().lowercase(Locale.ROOT)
        if (lowerArtist == "podcast" || lowerArtist.contains("podcast")) return true
        return false
    }

    fun scoreCandidate(
        playCount: Long,
        distinctDays: Long,
        isLiked: Boolean,
        daysSinceLastListen: Int,
        dayEpoch: Long = 0L,
        accountFingerprint: String = "",
        idKey: String = "",
    ): Double {
        val engagement = (ln(1.0 + playCount.coerceAtLeast(0L).toDouble()) / ln(1.0 + ENGAGEMENT_SATURATION))
            .coerceIn(0.0, 1.0)
        val liked = if (isLiked) 1.0 else 0.0
        val recency = (daysSinceLastListen.coerceAtLeast(0).toDouble() / RECENCY_CAP_DAYS)
            .coerceIn(0.0, 1.0)
        val consistency = (ln(1.0 + distinctDays.coerceAtLeast(0L).toDouble()) / ln(1.0 + CONSISTENCY_SATURATION))
            .coerceIn(0.0, 1.0)
        val base = WEIGHT_ENGAGEMENT * engagement +
            WEIGHT_LIKED * liked +
            WEIGHT_RECENCY * recency +
            WEIGHT_CONSISTENCY * consistency
        val jitter = if (idKey.isBlank()) 0.0 else dailyJitter(dayEpoch, accountFingerprint, idKey)
        return (base + jitter).coerceIn(0.0, 1.02)
    }

    private fun dailyJitter(dayEpoch: Long, accountFingerprint: String, idKey: String): Double {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$dayEpoch\u0000$accountFingerprint\u0000$idKey".toByteArray(Charsets.UTF_8))
        val raw = ((digest[0].toInt() and 0xFF) shl 8) or (digest[1].toInt() and 0xFF)
        val normalized = raw / 65535.0 // 0..1
        return (normalized * 2.0 - 1.0) * DAILY_JITTER_AMPLITUDE
    }

    fun reasonFor(
        playCount: Long,
        distinctDays: Long,
        isLiked: Boolean,
        lastPlayedAtMillis: Long,
        daysSinceLastListen: Int,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        if (lastPlayedAtMillis <= 0L) {
            return if (isLiked) "Saved favourite — not played yet" else "Saved track"
        }
        if (isLiked && daysSinceLastListen >= 90) {
            val month = Instant.ofEpochMilli(lastPlayedAtMillis)
                .atZone(zoneId)
                .month
                .getDisplayName(TextStyle.FULL, Locale.getDefault())
            return "A favourite from $month"
        }
        if (playCount >= 8 && distinctDays >= 3) {
            return "Played $playCount times"
        }
        return "Last played $daysSinceLastListen days ago"
    }

    fun rank(
        candidates: List<RediscoverCandidate>,
        window: RediscoverWindow,
        nowMillis: Long,
        accountFingerprint: String,
        currentVideoId: String? = null,
        currentTrackKey: String? = null,
        recentTrackKeys: Set<String> = emptySet(),
        excludedKeys: Set<String> = emptySet(),
        activeSnoozes: Map<String, Long> = emptyMap(),
        unavailableIds: Set<String> = emptySet(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): RediscoverSnapshot {
        val dayEpoch = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate().toEpochDay()
        val cutoffMillis = nowMillis - window.days * DAY_MS
        val activeCurrentVid = currentVideoId?.takeIf { it.isNotBlank() }
        val activeCurrentKey = currentTrackKey?.takeIf { it.isNotBlank() }?.let { it.lowercase(Locale.ROOT) }
        val normalizedRecent = recentTrackKeys.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }

        val deduped = mergeCandidates(candidates)

        val eligible = ArrayList<RediscoverTrack>()
        val unplayedFavs = ArrayList<RediscoverTrack>()

        for (candidate in deduped) {
            if (candidate.title.isBlank()) continue
            if (isPodcastCandidate(candidate.title, candidate.artist, candidate.isPodcast)) continue
            val idKey = identityKey(candidate.title, candidate.artist)
            val exclusionKey = "${candidate.title.trim()}|${candidate.artist.trim()}".lowercase(Locale.ROOT)
            val stableId = candidate.videoId?.takeIf { it.isNotBlank() }?.let { "vid:$it" } ?: "key:$idKey"

            if (activeCurrentVid != null && candidate.videoId == activeCurrentVid) continue
            if (activeCurrentKey != null && (idKey == activeCurrentKey || exclusionKey == activeCurrentKey)) continue
            if (exclusionKey in excludedKeys || idKey in excludedKeys) continue
            if ((activeSnoozes[exclusionKey] ?: 0L) > nowMillis || (activeSnoozes[idKey] ?: 0L) > nowMillis) continue
            if (stableId in unavailableIds || idKey in unavailableIds) continue

            // Liked song with zero historical listens belongs in Unplayed favourites, never remembered listens.
            if (candidate.lastPlayedAtMillis <= 0L) {
                if (candidate.isLiked && candidate.playCount <= 0L && idKey !in normalizedRecent) {
                    unplayedFavs += RediscoverTrack(
                        id = stableId,
                        identityKey = idKey,
                        exclusionKey = exclusionKey,
                        title = candidate.title.trim(),
                        artist = candidate.artist.trim(),
                        album = candidate.album.trim(),
                        videoId = candidate.videoId?.takeIf(String::isNotBlank),
                        artworkUrl = candidate.artworkUrl?.takeIf(String::isNotBlank),
                        durationMs = candidate.durationMs,
                        playCount = 0L,
                        distinctDays = 0L,
                        lastPlayedAtMillis = 0L,
                        isLiked = true,
                        isPlayableOffline = candidate.isPlayableOffline,
                        offlinePath = candidate.offlinePath,
                        score = 0.0,
                        reason = "Saved favourite — not played yet",
                        daysSinceLastListen = 0,
                        isOnThisDay = false,
                    )
                }
                continue
            }

            if (idKey in normalizedRecent || exclusionKey in normalizedRecent) continue
            if (candidate.lastPlayedAtMillis > cutoffMillis) continue
            if (!candidate.isLiked && candidate.playCount < MIN_QUALIFIED_PLAYS) continue

            val daysAgo = ((nowMillis - candidate.lastPlayedAtMillis) / DAY_MS).toInt().coerceAtLeast(window.days)
            val score = scoreCandidate(
                playCount = candidate.playCount,
                distinctDays = candidate.distinctDays.coerceAtLeast(1L),
                isLiked = candidate.isLiked,
                daysSinceLastListen = daysAgo,
                dayEpoch = dayEpoch,
                accountFingerprint = accountFingerprint,
                idKey = idKey,
            )
            eligible += RediscoverTrack(
                id = stableId,
                identityKey = idKey,
                exclusionKey = exclusionKey,
                title = candidate.title.trim(),
                artist = candidate.artist.trim(),
                album = candidate.album.trim(),
                videoId = candidate.videoId?.takeIf(String::isNotBlank),
                artworkUrl = candidate.artworkUrl?.takeIf(String::isNotBlank),
                durationMs = candidate.durationMs,
                playCount = candidate.playCount,
                distinctDays = candidate.distinctDays.coerceAtLeast(1L),
                lastPlayedAtMillis = candidate.lastPlayedAtMillis,
                isLiked = candidate.isLiked,
                isPlayableOffline = candidate.isPlayableOffline,
                offlinePath = candidate.offlinePath,
                score = score,
                reason = reasonFor(
                    playCount = candidate.playCount,
                    distinctDays = candidate.distinctDays.coerceAtLeast(1L),
                    isLiked = candidate.isLiked,
                    lastPlayedAtMillis = candidate.lastPlayedAtMillis,
                    daysSinceLastListen = daysAgo,
                    zoneId = zoneId,
                ),
                daysSinceLastListen = daysAgo,
                isOnThisDay = candidate.isOnThisDay,
            )
        }

        val sorted = eligible.sortedWith(
            compareByDescending<RediscoverTrack> { it.score }
                .thenBy { it.lastPlayedAtMillis }
                .thenByDescending { it.distinctDays }
                .thenByDescending { it.playCount }
                .thenBy { it.identityKey },
        )

        val shelf = selectDiverseShelf(sorted, MAX_SHELF_SIZE)
        val forgottenFavorites = sorted.filter { it.isLiked }
        val oldRegulars = sorted.filter { it.playCount >= 5L && it.distinctDays >= 2L }
        val onThisDay = sorted.filter { it.isOnThisDay }.takeIf { it.size >= MIN_ON_THIS_DAY_ITEMS }.orEmpty()
        val sortedUnplayed = unplayedFavs.sortedBy { it.identityKey }

        return RediscoverSnapshot(
            dayEpoch = dayEpoch,
            accountFingerprint = accountFingerprint,
            windowDays = window.days,
            includeLocal = true,
            generatedAtMillis = nowMillis,
            shelf = shelf,
            allRanked = sorted,
            forgottenFavorites = forgottenFavorites,
            oldRegulars = oldRegulars,
            onThisDay = onThisDay,
            unplayedFavorites = sortedUnplayed,
        )
    }

    /**
     * Merges history and local play-stats rows cleanly:
     * - Two entries with distinct non-blank videoIds stay separate (never merges live vs studio).
     * - Same videoId merges.
     * - Same conservative identityKey merges only when at least one side lacks a videoId.
     */
    private fun mergeCandidates(raw: List<RediscoverCandidate>): List<RediscoverCandidate> {
        val byVid = LinkedHashMap<String, RediscoverCandidate>()
        val noVidByKey = LinkedHashMap<String, RediscoverCandidate>()

        fun combine(a: RediscoverCandidate, b: RediscoverCandidate): RediscoverCandidate = RediscoverCandidate(
            title = if (a.title.isNotBlank()) a.title else b.title,
            artist = if (a.artist.isNotBlank()) a.artist else b.artist,
            album = a.album.ifBlank { b.album },
            videoId = a.videoId?.takeIf(String::isNotBlank) ?: b.videoId?.takeIf(String::isNotBlank),
            artworkUrl = a.artworkUrl?.takeIf(String::isNotBlank) ?: b.artworkUrl?.takeIf(String::isNotBlank),
            durationMs = maxOf(a.durationMs, b.durationMs),
            playCount = maxOf(a.playCount, b.playCount),
            distinctDays = maxOf(a.distinctDays, b.distinctDays),
            totalPlayTimeMs = maxOf(a.totalPlayTimeMs, b.totalPlayTimeMs),
            firstPlayedAtMillis = listOf(a.firstPlayedAtMillis, b.firstPlayedAtMillis).filter { it > 0L }.minOrNull() ?: 0L,
            lastPlayedAtMillis = maxOf(a.lastPlayedAtMillis, b.lastPlayedAtMillis),
            isLiked = a.isLiked || b.isLiked,
            isPodcast = a.isPodcast || b.isPodcast,
            isPlayableOffline = a.isPlayableOffline || b.isPlayableOffline,
            offlinePath = a.offlinePath ?: b.offlinePath,
            isOnThisDay = a.isOnThisDay || b.isOnThisDay,
        )

        for (c in raw) {
            val vid = c.videoId?.takeIf { it.isNotBlank() }
            if (vid != null) {
                byVid[vid] = byVid[vid]?.let { combine(it, c) } ?: c
            } else {
                val key = identityKey(c.title, c.artist)
                noVidByKey[key] = noVidByKey[key]?.let { combine(it, c) } ?: c
            }
        }

        val out = ArrayList<RediscoverCandidate>(byVid.size + noVidByKey.size)
        val mergedKeys = HashSet<String>()
        for (entry in byVid.values) {
            val key = identityKey(entry.title, entry.artist)
            val supplement = noVidByKey[key]
            if (supplement != null && key !in mergedKeys) {
                mergedKeys += key
                out += combine(entry, supplement)
            } else {
                out += entry
            }
        }
        for ((key, entry) in noVidByKey) {
            if (key !in mergedKeys) out += entry
        }
        return out
    }

    /** Caps primary artists at 2 and prefers distinct albums on the first pass. */
    private fun selectDiverseShelf(sorted: List<RediscoverTrack>, maxSize: Int): List<RediscoverTrack> {
        if (sorted.isEmpty()) return emptyList()
        val picked = ArrayList<RediscoverTrack>(minOf(sorted.size, maxSize))
        val artistCounts = HashMap<String, Int>()
        val seenAlbums = HashSet<String>()
        val deferredAlbum = ArrayList<RediscoverTrack>()

        for (track in sorted) {
            if (picked.size >= maxSize) break
            val primaryArtist = ArtistHelper.primaryArtist(track.artist).ifBlank { track.artist }.lowercase(Locale.ROOT)
            val count = artistCounts[primaryArtist] ?: 0
            if (count >= MAX_PER_ARTIST_IN_SHELF) continue
            val albumKey = track.album.trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() }
                ?.let { "$primaryArtist|$it" }
            if (albumKey != null && albumKey in seenAlbums) {
                deferredAlbum += track
                continue
            }
            picked += track
            artistCounts[primaryArtist] = count + 1
            if (albumKey != null) seenAlbums += albumKey
        }
        // Fill remaining slots up to maxSize while keeping the 2-per-artist limit.
        for (track in deferredAlbum) {
            if (picked.size >= maxSize) break
            val primaryArtist = ArtistHelper.primaryArtist(track.artist).ifBlank { track.artist }.lowercase(Locale.ROOT)
            val count = artistCounts[primaryArtist] ?: 0
            if (count >= MAX_PER_ARTIST_IN_SHELF) continue
            picked += track
            artistCounts[primaryArtist] = count + 1
        }
        return picked
    }

    /** Immediately removes newly excluded, snoozed, played, or unavailable tracks from a cached snapshot. */
    fun filterSnapshot(
        snapshot: RediscoverSnapshot,
        nowMillis: Long,
        currentVideoId: String?,
        currentTrackKey: String?,
        recentTrackKeys: Set<String>,
        excludedKeys: Set<String>,
        activeSnoozes: Map<String, Long>,
        unavailableIds: Set<String>,
        offlineKeys: Set<String>?,
    ): RediscoverSnapshot {
        val activeVid = currentVideoId?.takeIf { it.isNotBlank() }
        val activeKey = currentTrackKey?.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT)
        val normRecent = recentTrackKeys.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }

        fun keep(t: RediscoverTrack): Boolean {
            if (activeVid != null && t.videoId == activeVid) return false
            if (activeKey != null && (t.identityKey == activeKey || t.exclusionKey == activeKey)) return false
            if (t.exclusionKey in excludedKeys || t.identityKey in excludedKeys) return false
            if ((activeSnoozes[t.exclusionKey] ?: 0L) > nowMillis || (activeSnoozes[t.identityKey] ?: 0L) > nowMillis) return false
            if (t.id in unavailableIds || t.identityKey in unavailableIds) return false
            if (t.lastPlayedAtMillis > 0L && (t.identityKey in normRecent || t.exclusionKey in normRecent)) return false
            return true
        }

        fun updateOffline(t: RediscoverTrack): RediscoverTrack =
            if (offlineKeys == null) t else t.copy(isPlayableOffline = t.identityKey in offlineKeys || t.exclusionKey in offlineKeys)

        return snapshot.copy(
            shelf = snapshot.shelf.filter(::keep).map(::updateOffline),
            allRanked = snapshot.allRanked.filter(::keep).map(::updateOffline),
            forgottenFavorites = snapshot.forgottenFavorites.filter(::keep).map(::updateOffline),
            oldRegulars = snapshot.oldRegulars.filter(::keep).map(::updateOffline),
            onThisDay = snapshot.onThisDay.filter(::keep).map(::updateOffline),
            unplayedFavorites = snapshot.unplayedFavorites.filter(::keep).map(::updateOffline),
        )
    }

    fun sortTracks(tracks: List<RediscoverTrack>, sort: RediscoverSort): List<RediscoverTrack> = when (sort) {
        RediscoverSort.BEST_MATCH -> tracks
        RediscoverSort.OLDEST -> tracks.sortedWith(
            compareBy<RediscoverTrack> { it.lastPlayedAtMillis }
                .thenByDescending { it.score }
                .thenBy { it.identityKey },
        )
        RediscoverSort.MOST_PLAYED -> tracks.sortedWith(
            compareByDescending<RediscoverTrack> { it.playCount }
                .thenByDescending { it.distinctDays }
                .thenByDescending { it.score }
                .thenBy { it.identityKey },
        )
    }
}
