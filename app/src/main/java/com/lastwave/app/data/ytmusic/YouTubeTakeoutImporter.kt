package com.lastwave.app.data.ytmusic

import android.content.Context
import android.net.Uri
import com.lastwave.app.data.local.db.ListeningHistoryDao
import com.lastwave.app.data.local.db.ListeningHistoryEntity
import com.lastwave.app.data.local.db.SourceCoverageRow
import com.lastwave.app.data.local.db.insertNewListens
import com.lastwave.app.data.local.db.listeningEventId
import com.lastwave.app.data.local.db.listeningTrackKey
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

const val SOURCE_YOUTUBE_TAKEOUT = "youtube_takeout"

data class TakeoutParseResult(
    val events: List<ListeningHistoryEntity>,
    val skippedNonMusic: Int = 0,
    val skippedInvalid: Int = 0,
    val skippedDuplicateInFile: Int = 0,
    val oldestMs: Long = 0L,
    val newestMs: Long = 0L,
)

data class TakeoutPreview(
    val uri: Uri,
    val fileNameHint: String = "",
    val accountScope: String,
    val accountLabel: String,
    val recognizedCount: Int,
    val skippedNonMusic: Int,
    val skippedInvalid: Int,
    val skippedDuplicateInFile: Int,
    val oldestMs: Long,
    val newestMs: Long,
)

data class TakeoutImportSummary(
    val inserted: Int,
    val alreadyPresentOrMatched: Int,
    val skippedNonMusic: Int,
    val skippedInvalid: Int,
)

/**
 * Pure streaming parser for Google Takeout YouTube Music `watch-history.json` / `MyActivity.json`
 * (plain JSON or ZIP archive).
 *
 * Privacy & security guarantees:
 * - Rejects Zip-Slip path traversal entries (`..`, leading `/`, `\`).
 * - Bounds decompressed bytes (`MAX_JSON_BYTES`) and row count (`MAX_ENTRIES`).
 * - Keeps only YouTube Music watch events; drops regular YouTube videos, searches, ads, and
 *   deleted videos.
 * - Discards URLs, IP addresses, product arrays, and all other private fields.
 * - Never fabricates listened duration (`durationMs` is always `0L`).
 */
object YouTubeTakeoutParser {
    const val MAX_JSON_BYTES = 64L * 1024L * 1024L
    const val MAX_ENTRIES = 100_000
    private val json = Json { ignoreUnknownKeys = true }
    private val watchedPrefix = Regex("""(?i)^watched\s+""")
    private val topicSuffix = Regex("""(?i)\s*-\s*topic$""")

    fun parse(
        input: InputStream,
        fileNameHint: String = "",
        accountScope: String = "default",
        nowMillis: Long = System.currentTimeMillis(),
    ): TakeoutParseResult {
        val buffered = BufferedInputStream(input)
        val isZip = fileNameHint.endsWith(".zip", ignoreCase = true) || sniffZip(buffered)
        return if (isZip) {
            parseZip(buffered, accountScope, nowMillis)
        } else {
            parseJsonArray(BoundedInputStream(buffered, MAX_JSON_BYTES), accountScope, nowMillis)
        }
    }

    private fun sniffZip(input: BufferedInputStream): Boolean {
        input.mark(4)
        val header = ByteArray(4)
        val read = input.read(header)
        input.reset()
        return read == 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
    }

    private fun parseZip(input: InputStream, accountScope: String, nowMillis: Long): TakeoutParseResult {
        val zip = ZipInputStream(input)
        var bestResult: TakeoutParseResult? = null
        var sawSafeJson = false
        while (true) {
            val entry = zip.nextEntry ?: break
            val name = entry.name
            if (!isSafeZipPath(name)) throw IOException("Unsafe archive path rejected")
            if (entry.isDirectory) {
                zip.closeEntry()
                continue
            }
            val lower = name.lowercase(Locale.ROOT)
            val isHistoryJson = lower.endsWith("/watch-history.json") || lower == "watch-history.json" ||
                lower.endsWith("/myactivity.json") || lower == "myactivity.json"
            val prefersMusic = "youtube" in lower
            if (isHistoryJson && (prefersMusic || !sawSafeJson)) {
                sawSafeJson = true
                val parsed = parseJsonArray(BoundedInputStream(zip, MAX_JSON_BYTES), accountScope, nowMillis)
                if (bestResult == null || parsed.events.size > bestResult.events.size) {
                    bestResult = parsed
                }
            }
            zip.closeEntry()
        }
        return bestResult ?: throw IOException("No YouTube Music watch-history.json found in archive")
    }

    internal fun isSafeZipPath(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.startsWith("\\") || '\u0000' in name) return false
        if ('\\' in name) return false
        return name.split('/').none { it == ".." }
    }

    /**
     * Streams top-level JSON objects out of `[ { ... }, { ... } ]` without loading the whole file
     * into memory, so 100k-record Takeout exports stay well within mobile RAM limits.
     */
    fun parseJsonArray(
        input: InputStream,
        accountScope: String = "default",
        nowMillis: Long = System.currentTimeMillis(),
    ): TakeoutParseResult {
        val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
        val events = ArrayList<ListeningHistoryEntity>()
        val seenIds = HashSet<String>()
        var skippedNonMusic = 0
        var skippedInvalid = 0
        var skippedDup = 0
        var oldest = Long.MAX_VALUE
        var newest = 0L
        var totalObjects = 0
        val maxFutureMs = nowMillis + 86_400_000L
        val cleanAccount = accountScope.trim().lowercase(Locale.ROOT).ifBlank { "default" }

        skipWhitespace(reader)
        val first = reader.read()
        if (first != '['.code) throw IOException("Expected a JSON array export")

        val objectBuf = StringBuilder(512)
        while (true) {
            skipWhitespace(reader)
            val c = reader.read()
            if (c == -1) throw IOException("Truncated JSON array")
            if (c == ']'.code) break
            if (c == ','.code) continue
            if (c != '{'.code) throw IOException("Unexpected token in history array")
            if (++totalObjects > MAX_ENTRIES) throw IOException("Archive exceeds $MAX_ENTRIES record limit")

            objectBuf.setLength(0)
            objectBuf.append('{')
            readJsonObject(reader, objectBuf)

            val obj = runCatching { json.parseToJsonElement(objectBuf.toString()).jsonObject }.getOrNull()
            if (obj == null) {
                skippedInvalid++
                continue
            }

            when (val parsed = parseRecord(obj, cleanAccount, maxFutureMs)) {
                is RecordOutcome.Music -> {
                    val entity = parsed.entity
                    if (!seenIds.add(entity.eventId)) {
                        skippedDup++
                    } else {
                        events += entity
                        if (entity.listenedAtMillis < oldest) oldest = entity.listenedAtMillis
                        if (entity.listenedAtMillis > newest) newest = entity.listenedAtMillis
                    }
                }
                RecordOutcome.NonMusic -> skippedNonMusic++
                RecordOutcome.Invalid -> skippedInvalid++
            }
        }
        return TakeoutParseResult(
            events = events,
            skippedNonMusic = skippedNonMusic,
            skippedInvalid = skippedInvalid,
            skippedDuplicateInFile = skippedDup,
            oldestMs = if (events.isEmpty()) 0L else oldest,
            newestMs = if (events.isEmpty()) 0L else newest,
        )
    }

    private sealed interface RecordOutcome {
        data class Music(val entity: ListeningHistoryEntity) : RecordOutcome
        data object NonMusic : RecordOutcome
        data object Invalid : RecordOutcome
    }

    private fun parseRecord(obj: JsonObject, account: String, maxFutureMs: Long): RecordOutcome {
        val header = obj["header"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val titleUrl = obj["titleUrl"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val rawTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (rawTitle.isBlank()) return RecordOutcome.Invalid

        if (rawTitle.startsWith("Searched for ", ignoreCase = true) ||
            rawTitle.equals("Watched a video that has been removed", ignoreCase = true) ||
            rawTitle.equals("Visited YouTube Music", ignoreCase = true)
        ) return RecordOutcome.NonMusic

        val isFromAds = (obj["details"] as? JsonArray)?.any { detail ->
            (detail as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
                ?.contains("Google Ads", ignoreCase = true) == true
        } == true
        if (isFromAds) return RecordOutcome.NonMusic

        val isMusic = header.equals("YouTube Music", ignoreCase = true) ||
            titleUrl.startsWith("https://music.youtube.com/", ignoreCase = true)
        if (!isMusic) return RecordOutcome.NonMusic

        val timeText = obj["time"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val listenedAtMs = parseIsoTimestamp(timeText) ?: return RecordOutcome.Invalid
        if (listenedAtMs <= 0L || listenedAtMs > maxFutureMs) return RecordOutcome.Invalid

        val title = rawTitle.replace(watchedPrefix, "").trim()
        if (title.isBlank()) return RecordOutcome.Invalid

        val rawArtist = (obj["subtitles"] as? JsonArray)?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.get("name")?.jsonPrimitive?.contentOrNull
            ?.trim().orEmpty()
        val artist = rawArtist.replace(topicSuffix, "").trim()
        val trackKey = listeningTrackKey(title, artist)
        val eventId = listeningEventId(SOURCE_YOUTUBE_TAKEOUT, account, listenedAtMs, trackKey)

        return RecordOutcome.Music(
            ListeningHistoryEntity(
                eventId = eventId,
                trackKey = trackKey,
                title = title,
                artist = artist,
                album = "",
                listenedAtMillis = listenedAtMs,
                // Google Takeout does not expose actual listened duration; never fabricate one.
                durationMs = 0L,
                source = SOURCE_YOUTUBE_TAKEOUT,
                sourceAccount = account,
            ),
        )
    }

    private fun parseIsoTimestamp(raw: String): Long? {
        if (raw.isBlank()) return null
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrElse {
            runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
        }
    }

    private fun skipWhitespace(reader: BufferedReader) {
        while (true) {
            reader.mark(1)
            val c = reader.read()
            if (c == -1 || !c.toChar().isWhitespace()) {
                if (c != -1) reader.reset()
                return
            }
        }
    }

    private fun readJsonObject(reader: BufferedReader, out: StringBuilder) {
        var depth = 1
        var inString = false
        var escaped = false
        while (depth > 0) {
            val c = reader.read()
            if (c == -1) throw IOException("Truncated JSON object")
            val ch = c.toChar()
            out.append(ch)
            if (out.length > 262_144) throw IOException("Oversized JSON object")
            if (inString) {
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> depth--
                }
            }
        }
    }

    private class BoundedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
        private var readTotal = 0L
        override fun read(): Int {
            val b = super.read()
            if (b != -1 && ++readTotal > limit) throw IOException("Input exceeds $limit byte limit")
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) {
                readTotal += n
                if (readTotal > limit) throw IOException("Input exceeds $limit byte limit")
            }
            return n
        }
    }
}

@Singleton
class YouTubeTakeoutImporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: ListeningHistoryDao,
    private val ytAuth: YtMusicAuthManager,
) {
    fun currentAccountScope(): Pair<String, String> {
        val conn = ytAuth.connection.value
        val scope = conn.accountScopeKey().trim().lowercase(Locale.ROOT).ifBlank { "default" }
        val label = conn.accountName.takeIf { it.isNotBlank() } ?: "This device (local)"
        return scope to label
    }

    suspend fun preview(uri: Uri, fileNameHint: String = ""): TakeoutPreview = withContext(Dispatchers.IO) {
        val (scope, label) = currentAccountScope()
        val parsed = context.contentResolver.openInputStream(uri)?.use { stream ->
            YouTubeTakeoutParser.parse(stream, fileNameHint, scope)
        } ?: throw IOException("Could not open selected file")
        currentCoroutineContext().ensureActive()
        TakeoutPreview(
            uri = uri,
            fileNameHint = fileNameHint,
            accountScope = scope,
            accountLabel = label,
            recognizedCount = parsed.events.size,
            skippedNonMusic = parsed.skippedNonMusic,
            skippedInvalid = parsed.skippedInvalid,
            skippedDuplicateInFile = parsed.skippedDuplicateInFile,
            oldestMs = parsed.oldestMs,
            newestMs = parsed.newestMs,
        )
    }

    suspend fun import(preview: TakeoutPreview): TakeoutImportSummary =
        withContext(Dispatchers.IO) {
            val parsed = context.contentResolver.openInputStream(preview.uri)?.use { stream ->
                YouTubeTakeoutParser.parse(stream, preview.fileNameHint, preview.accountScope)
            } ?: throw IOException("Could not reopen selected file")
            currentCoroutineContext().ensureActive()
            val inserted = dao.insertNewListens(parsed.events)
            TakeoutImportSummary(
                inserted = inserted,
                alreadyPresentOrMatched = (parsed.events.size - inserted).coerceAtLeast(0),
                skippedNonMusic = parsed.skippedNonMusic,
                skippedInvalid = parsed.skippedInvalid,
            )
        }

    suspend fun removeCurrentAccountHistory(): Int = withContext(Dispatchers.IO) {
        val (scope, _) = currentAccountScope()
        dao.deleteBySourceAndAccount(SOURCE_YOUTUBE_TAKEOUT, scope)
    }

    suspend fun coverage(): List<SourceCoverageRow> = withContext(Dispatchers.IO) {
        dao.getSourceCoverage()
    }
}
