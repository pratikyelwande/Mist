package com.lastwave.app.data.travel

import com.lastwave.app.data.generate.GeneratedTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keyless Travel Mode adapter for Creative Commons and Public Domain items on
 * the Internet Archive. Explicitly refuses missing/unclear licenses and any
 * non-Archive host (YouTube, Spotify, Apple Music, Bandcamp, etc.).
 */
@Singleton
class InternetArchiveTravelProvider @Inject constructor(
    private val httpClient: OkHttpClient,
) : TravelTransferProvider {

    override val providerId: String = PROVIDER_ID

    private var baseUrl: String = DEFAULT_BASE_URL

    /** Test hook for pointing requests at an isolated local HTTP server. */
    internal constructor(httpClient: OkHttpClient, testBaseUrl: String) : this(httpClient) {
        baseUrl = testBaseUrl.trimEnd('/')
    }

    override suspend fun resolveOffer(track: GeneratedTrack): TravelTransferOffer? =
        withContext(Dispatchers.IO) {
            val ref = parseArchiveReference(track.url) ?: return@withContext null
            fetchOffer(ref.identifier, ref.preferredFileName, fallbackTitle = track.name, fallbackArtist = track.artist)
        }

    override suspend fun resolveRenditionForContentKey(
        contentKey: String,
        qualityPolicy: TravelQualityPolicy,
    ): TravelTransferRendition? = withContext(Dispatchers.IO) {
        val parsed = parseContentKey(contentKey) ?: return@withContext null
        val offer = fetchOffer(
            identifier = parsed.identifier,
            preferredFileName = parsed.preferredFileName,
            fallbackTitle = parsed.preferredFileName.orEmpty(),
            fallbackArtist = "",
        ) ?: return@withContext null
        if (parsed.preferredFileName != null) {
            offer.renditions.firstOrNull {
                it.id.equals(parsed.preferredFileName, ignoreCase = true)
            } ?: offer.pickRendition(qualityPolicy)
        } else {
            offer.pickRendition(qualityPolicy)
        }
    }

    private fun fetchOffer(
        identifier: String,
        preferredFileName: String?,
        fallbackTitle: String,
        fallbackArtist: String,
    ): TravelTransferOffer? {
        val request = Request.Builder()
            .url("$baseUrl/metadata/$identifier")
            .header("Accept", "application/json")
            .build()
        val bodyText = runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string()
            }
        }.getOrNull() ?: return null

        val root = runCatching { JSONObject(bodyText) }.getOrNull() ?: return null
        val metadata = root.optJSONObject("metadata") ?: return null
        val licenseNote = extractApprovedLicenseNote(metadata) ?: return null
        val files = root.optJSONArray("files") ?: return null

        val renditions = parseRenditions(identifier, files, preferredFileName, licenseNote)
        if (renditions.isEmpty()) return null

        val title = metadata.optString("title").ifBlank { fallbackTitle.ifBlank { identifier } }
        val artist = extractCreator(metadata).ifBlank { fallbackArtist.ifBlank { "Internet Archive" } }
        val defaultKey = buildContentKey(identifier, preferredFileName ?: renditions.first().id)

        return TravelTransferOffer(
            providerId = PROVIDER_ID,
            contentKey = defaultKey,
            title = title,
            artist = artist,
            rightsNote = licenseNote,
            renditions = renditions,
        )
    }

    private fun parseRenditions(
        identifier: String,
        files: JSONArray,
        preferredFileName: String?,
        licenseNote: String,
    ): List<TravelTransferRendition> {
        val candidates = mutableListOf<TravelTransferRendition>()
        for (i in 0 until files.length()) {
            val file = files.optJSONObject(i) ?: continue
            val name = file.optString("name").trim()
            if (name.isEmpty()) continue
            val ext = TravelStorage.guessExtension(name) ?: continue
            if (ext !in ALLOWED_AUDIO_EXTENSIONS) continue
            if (preferredFileName != null && !sameLogicalTrack(name, preferredFileName)) continue

            val mime = TravelStorage.mimeForExtension(ext) ?: continue
            val sizeBytes = file.optString("size").toLongOrNull()?.takeIf { it > 0L }
                ?: file.optLong("size", 0L).takeIf { it > 0L }
            val sha1 = file.optString("sha1").trim().takeIf { it.length == 40 }
            val bitrateKbps = file.optString("bitrate").toIntOrNull()?.takeIf { it > 0 }
                ?: file.optInt("bitrate", 0).takeIf { it > 0 }
            val encodedPath = encodePathSegments(name)
            val isLossless = ext in LOSSLESS_EXTENSIONS

            candidates += TravelTransferRendition(
                id = name,
                downloadUrl = "$baseUrl/download/$identifier/$encodedPath",
                extension = ext,
                mimeType = mime,
                codec = ext.uppercase(),
                bitrateKbps = bitrateKbps,
                sizeBytes = sizeBytes,
                checksumSpec = sha1?.let { "sha1:$it" },
                isLossless = isLossless,
                resumable = true,
                rightsNote = licenseNote,
            )
        }
        return if (preferredFileName != null && candidates.none { it.id.equals(preferredFileName, ignoreCase = true) }) {
            candidates
        } else {
            // Keep exact file first if requested, otherwise deduplicate by extension preferring largest file.
            candidates
                .groupBy { it.extension }
                .values
                .map { group ->
                    group.firstOrNull { preferredFileName != null && it.id.equals(preferredFileName, ignoreCase = true) }
                        ?: group.maxByOrNull { it.sizeBytes ?: 0L }!!
                }
        }
    }

    private fun sameLogicalTrack(fileName: String, preferredFileName: String): Boolean {
        if (fileName.equals(preferredFileName, ignoreCase = true)) return true
        val targetStem = preferredFileName.substringBeforeLast('.').lowercase()
        val fileStem = fileName.substringBeforeLast('.').lowercase()
        return targetStem.isNotBlank() && fileStem == targetStem
    }

    private fun extractCreator(metadata: JSONObject): String {
        val raw = metadata.opt("creator") ?: return ""
        return when (raw) {
            is String -> raw.trim()
            is JSONArray -> buildList {
                for (i in 0 until raw.length()) {
                    raw.optString(i).trim().takeIf(String::isNotEmpty)?.let(this::add)
                }
            }.joinToString(", ")
            else -> ""
        }
    }

    internal data class ArchiveRef(val identifier: String, val preferredFileName: String?)

    companion object {
        const val PROVIDER_ID = "ia"
        const val DEFAULT_BASE_URL = "https://archive.org"
        private val IDENTIFIER_REGEX = Regex("^[A-Za-z0-9._-]+$")
        private val ALLOWED_AUDIO_EXTENSIONS = setOf("flac", "wav", "m4a", "mp3", "ogg", "opus", "aac")
        private val LOSSLESS_EXTENSIONS = setOf("flac", "wav")

        fun buildContentKey(identifier: String, fileName: String?): String =
            if (fileName.isNullOrBlank()) "$PROVIDER_ID:$identifier"
            else "$PROVIDER_ID:$identifier/${URLEncoder.encode(fileName, "UTF-8")}"

        internal fun parseContentKey(contentKey: String): ArchiveRef? {
            if (!contentKey.startsWith("$PROVIDER_ID:")) return null
            val rest = contentKey.removePrefix("$PROVIDER_ID:")
            val slash = rest.indexOf('/')
            val id = (if (slash >= 0) rest.substring(0, slash) else rest).trim()
            if (!IDENTIFIER_REGEX.matches(id)) return null
            val fileName = if (slash >= 0) {
                runCatching { URLDecoder.decode(rest.substring(slash + 1), "UTF-8") }.getOrNull()
                    ?.takeIf(String::isNotBlank)
            } else null
            return ArchiveRef(id, fileName)
        }

        internal fun parseArchiveReference(rawUrl: String?): ArchiveRef? {
            val trimmed = rawUrl?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("$PROVIDER_ID:")) {
                return parseContentKey(trimmed)
            }
            val withoutQuery = trimmed.substringBefore('?').substringBefore('#')
            val lower = withoutQuery.lowercase()
            val prefix = when {
                lower.startsWith("https://archive.org/details/") -> withoutQuery.substringAfter("/details/")
                lower.startsWith("https://www.archive.org/details/") -> withoutQuery.substringAfter("/details/")
                lower.startsWith("https://archive.org/download/") -> withoutQuery.substringAfter("/download/")
                lower.startsWith("https://www.archive.org/download/") -> withoutQuery.substringAfter("/download/")
                else -> return null
            }
            val slash = prefix.indexOf('/')
            val id = (if (slash >= 0) prefix.substring(0, slash) else prefix).trim()
            if (!IDENTIFIER_REGEX.matches(id)) return null
            val file = if (slash >= 0) {
                val rawFile = prefix.substring(slash + 1).trim()
                runCatching { URLDecoder.decode(rawFile, "UTF-8") }.getOrNull()
                    ?.takeIf(String::isNotBlank)
            } else null
            return ArchiveRef(id, file)
        }

        /**
         * Accepts only items explicitly licensed under Creative Commons or Public Domain.
         * Ambiguous, restricted, or unlicensed metadata returns `null`.
         */
        internal fun extractApprovedLicenseNote(metadata: JSONObject): String? {
            val licenseUrl = metadata.optString("licenseurl").trim()
            val licenseLower = licenseUrl.lowercase()
            if (licenseLower.contains("creativecommons.org/publicdomain/") ||
                licenseLower.contains("creativecommons.org/licenses/")
            ) {
                return licenseUrl
            }
            val rights = metadata.optString("rights").trim()
            val rightsLower = rights.lowercase()
            if (rightsLower.contains("public domain") ||
                rightsLower.contains("creative commons") ||
                rightsLower.contains("cc0")
            ) {
                return rights
            }
            return null
        }

        private fun encodePathSegments(path: String): String =
            path.split('/').joinToString("/") { segment ->
                URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
            }
    }
}
