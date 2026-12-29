package com.lastwave.app.data.travel

import com.lastwave.app.data.generate.GeneratedTrack
import com.lastwave.app.data.generate.youtubeVideoIdOrNull

/** Retain the selected recording across worker restarts without persisting a stream URL. */
internal object TravelTrackDownload {
    const val PROVIDER_ID = "mist"

    fun contentKey(track: GeneratedTrack, policy: TravelQualityPolicy): String {
        val recording = track.youtubeVideoIdOrNull()?.let { "video:$it" } ?: "track:${track.key}"
        return "$PROVIDER_ID:${policy.name}:$recording"
    }

    fun videoId(contentKey: String): String? {
        val recording = contentKey.substringAfter(':').substringAfter(':')
        return recording.removePrefix("video:").takeIf { recording.startsWith("video:") }
    }
}

/**
 * A downloadable audio rendition returned by an authorized Travel Mode provider.
 * Providers must only return tracks the user is legally allowed to download offline.
 */
data class TravelTransferRendition(
    val id: String,
    val downloadUrl: String,
    val extension: String,
    val mimeType: String,
    val codec: String,
    val bitDepth: Int? = null,
    val sampleRateHz: Int? = null,
    val bitrateKbps: Int? = null,
    val sizeBytes: Long? = null,
    /** Plain 64-char SHA-256 hex or `"sha1:<40-char hex>"`. */
    val checksumSpec: String? = null,
    val isLossless: Boolean = false,
    val resumable: Boolean = true,
    val rightsNote: String,
)

data class TravelTransferOffer(
    val providerId: String,
    /** Canonical unique key (for example `"ia:<identifier>/<encodedFileName>"`). */
    val contentKey: String,
    val title: String,
    val artist: String,
    val rightsNote: String,
    val renditions: List<TravelTransferRendition>,
) {
    val hasMultipleRenditions: Boolean get() = renditions.size > 1
    val hasLossless: Boolean get() = renditions.any { it.isLossless }

    fun pickRendition(policy: TravelQualityPolicy): TravelTransferRendition? {
        if (renditions.isEmpty()) return null
        return when (policy) {
            TravelQualityPolicy.ORIGINAL_BEST -> {
                renditions
                    .sortedWith(
                        compareByDescending<TravelTransferRendition> { it.isLossless }
                            .thenByDescending { it.bitDepth ?: 0 }
                            .thenByDescending { it.sampleRateHz ?: 0 }
                            .thenByDescending { it.bitrateKbps ?: 0 }
                            .thenByDescending { it.sizeBytes ?: 0L },
                    )
                    .first()
            }
            TravelQualityPolicy.DATA_SAVER -> {
                renditions
                    .sortedWith(
                        compareBy<TravelTransferRendition> { it.isLossless }
                            .thenBy { it.sizeBytes ?: Long.MAX_VALUE }
                            .thenBy { it.bitrateKbps ?: Int.MAX_VALUE },
                    )
                    .first()
            }
        }
    }
}

interface TravelTransferProvider {
    val providerId: String

    /**
     * Resolves an authorized downloadable offer for [track], or `null` when the
     * track is unsupported, restricted, or does not belong to this provider.
     */
    suspend fun resolveOffer(track: GeneratedTrack): TravelTransferOffer?

    /**
     * Re-resolves a rendition directly from a persisted [contentKey] right before
     * transfer so license status and download URL stay fresh without storing signed URLs.
     */
    suspend fun resolveRenditionForContentKey(
        contentKey: String,
        qualityPolicy: TravelQualityPolicy,
    ): TravelTransferRendition?
}
