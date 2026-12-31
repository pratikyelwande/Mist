package com.lastwave.app.data.rediscover

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.Locale

enum class RediscoverWindow(val days: Int, val label: String) {
    DAYS_30(30, "30d"),
    DAYS_60(60, "60d"),
    DAYS_90(90, "90d"),
    DAYS_180(180, "6m"),
    DAYS_365(365, "1y");

    companion object {
        fun fromDays(days: Int?): RediscoverWindow =
            entries.firstOrNull { it.days == days } ?: DAYS_30
    }
}

enum class RediscoverSort(val label: String) {
    BEST_MATCH("Best match"),
    OLDEST("Oldest"),
    MOST_PLAYED("Most played"),
}

/**
 * Active account ownership scope for Rediscover history queries and cache isolation.
 * Remote scrobble rows are matched strictly against the currently connected account;
 * ambiguous or foreign-account rows are never mixed in.
 */
@Serializable
data class RediscoverAccountScope(
    val includeLocal: Boolean = true,
    val ytAccountScope: String = "",
    val lastfmUser: String = "",
    val listenBrainzAccount: String = "",
    val listenBrainzUser: String = "",
    val listenBrainzDefaultServer: Boolean = false,
    val libreFmAccount: String = "",
    val libreFmUser: String = "",
    val libreFmDefaultServer: Boolean = false,
    val ytTakeoutAccount: String = "",
) {
    val fingerprint: String
        get() = MessageDigest.getInstance("SHA-256")
            .digest(
                listOf(
                    includeLocal.toString(),
                    ytAccountScope.trim().lowercase(Locale.ROOT),
                    lastfmUser.trim().lowercase(Locale.ROOT),
                    listenBrainzAccount.trim().lowercase(Locale.ROOT),
                    libreFmAccount.trim().lowercase(Locale.ROOT),
                    ytTakeoutAccount.trim().lowercase(Locale.ROOT),
                ).joinToString("\u0000").toByteArray(Charsets.UTF_8),
            )
            .take(12)
            .joinToString("") { "%02x".format(it) }
}

data class RediscoverCandidate(
    val title: String,
    val artist: String,
    val album: String = "",
    val videoId: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long = 0L,
    val playCount: Long = 0L,
    val distinctDays: Long = 0L,
    val totalPlayTimeMs: Long = 0L,
    val firstPlayedAtMillis: Long = 0L,
    val lastPlayedAtMillis: Long = 0L,
    val isLiked: Boolean = false,
    val isPodcast: Boolean = false,
    val isPlayableOffline: Boolean = false,
    val offlinePath: String? = null,
    val isOnThisDay: Boolean = false,
)

@Serializable
data class RediscoverTrack(
    val id: String,
    val identityKey: String,
    val exclusionKey: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val videoId: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long = 0L,
    val playCount: Long = 0L,
    val distinctDays: Long = 0L,
    val lastPlayedAtMillis: Long = 0L,
    val isLiked: Boolean = false,
    val isPlayableOffline: Boolean = false,
    val offlinePath: String? = null,
    val score: Double = 0.0,
    val reason: String = "",
    val daysSinceLastListen: Int = 0,
    val isOnThisDay: Boolean = false,
)

@Serializable
data class RediscoverSnapshot(
    val dayEpoch: Long,
    val accountFingerprint: String,
    val windowDays: Int,
    val includeLocal: Boolean,
    val generatedAtMillis: Long,
    val shelf: List<RediscoverTrack> = emptyList(),
    val allRanked: List<RediscoverTrack> = emptyList(),
    val forgottenFavorites: List<RediscoverTrack> = emptyList(),
    val oldRegulars: List<RediscoverTrack> = emptyList(),
    val onThisDay: List<RediscoverTrack> = emptyList(),
    val unplayedFavorites: List<RediscoverTrack> = emptyList(),
)

sealed interface RediscoverUiState {
    val window: RediscoverWindow
    val includeLocalHistory: Boolean
    val isOnline: Boolean
    val isRefreshing: Boolean

    data class Loading(
        override val window: RediscoverWindow = RediscoverWindow.DAYS_30,
        override val includeLocalHistory: Boolean = true,
        override val isOnline: Boolean = true,
        override val isRefreshing: Boolean = true,
    ) : RediscoverUiState

    data class Ready(
        val snapshot: RediscoverSnapshot,
        override val window: RediscoverWindow,
        override val includeLocalHistory: Boolean,
        override val isOnline: Boolean,
        override val isRefreshing: Boolean = false,
        val statusMessage: String? = null,
    ) : RediscoverUiState

    data class Empty(
        val unplayedFavorites: List<RediscoverTrack> = emptyList(),
        override val window: RediscoverWindow,
        override val includeLocalHistory: Boolean,
        override val isOnline: Boolean,
        override val isRefreshing: Boolean = false,
        val reason: String = "Keep listening for a while and songs you haven't played in a month will show up here.",
    ) : RediscoverUiState

    data class Error(
        val message: String,
        val cachedSnapshot: RediscoverSnapshot? = null,
        override val window: RediscoverWindow = RediscoverWindow.DAYS_30,
        override val includeLocalHistory: Boolean = true,
        override val isOnline: Boolean = true,
        override val isRefreshing: Boolean = false,
    ) : RediscoverUiState
}
