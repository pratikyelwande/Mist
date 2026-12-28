package com.lastwave.app.data.travel

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class AudioProbeResult(
    val mimeType: String?,
    val codec: String?,
    val bitDepth: Int?,
    val sampleRateHz: Int?,
    val sizeBytes: Long,
    val playable: Boolean,
)

@Singleton
class TravelStorage @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /** Persistent app-specific storage (excluded from Android backup rules, never cacheDir). */
    val managedDir: File
        get() = File(context.filesDir, MANAGED_DIR_NAME).apply { mkdirs() }

    fun freeBytes(): Long = runCatching {
        val stat = StatFs(managedDir.absolutePath)
        stat.availableBytes
    }.getOrDefault(0L)

    fun safetyMarginBytes(freeBytes: Long = freeBytes()): Long =
        maxOf(SAFETY_MARGIN_FLOOR_BYTES, (freeBytes * SAFETY_MARGIN_FREE_FRACTION).toLong())

    fun hasSufficientSpace(requiredBytes: Long, freeBytes: Long = freeBytes()): Boolean {
        val margin = safetyMarginBytes(freeBytes)
        return freeBytes - requiredBytes >= margin
    }

    /** Rejects any path outside `filesDir/travel_media/` so cleanup can never touch user files. */
    fun isOwnedManagedPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return runCatching {
            val root = managedDir.canonicalPath + File.separator
            File(path).canonicalPath.startsWith(root)
        }.getOrDefault(false)
    }

    /** Deletes a Mist-owned managed file or `.part` file; returns freed bytes (0 if absent/refused). */
    fun deleteOwnedFile(path: String?): DeleteOutcome {
        if (path.isNullOrBlank() || !isOwnedManagedPath(path)) return DeleteOutcome.REFUSED
        val file = File(path)
        if (!file.exists()) return DeleteOutcome.MISSING
        val bytes = file.length().coerceAtLeast(0L)
        return if (file.delete()) DeleteOutcome.deleted(bytes) else DeleteOutcome.FAILED
    }

    /** Atomically moves a completed `.part` file into its final managed path. */
    fun commitPartial(partFile: File, targetFile: File): Boolean {
        if (!isOwnedManagedPath(partFile.absolutePath) || !isOwnedManagedPath(targetFile.absolutePath)) return false
        if (!partFile.exists() || partFile.length() < MIN_AUDIO_BYTES) return false
        if (targetFile.exists()) targetFile.delete()
        return partFile.renameTo(targetFile) || runCatching {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
            true
        }.getOrDefault(false)
    }

    /** Copies an original fixture or test file into `filesDir/travel_media/` via `.part` staging. */
    fun copyIntoManagedStorage(source: File, assetId: String, extension: String): File? {
        if (!source.isFile || source.length() < MIN_AUDIO_BYTES) return null
        val target = targetFileFor(assetId, extension)
        val part = partialFileFor(assetId, extension)
        return runCatching {
            source.inputStream().use { input ->
                part.outputStream().use { output -> input.copyTo(output) }
            }
            if (commitPartial(part, target)) target else {
                part.delete()
                null
            }
        }.onFailure { part.delete() }.getOrNull()
    }

    fun safeExtension(extension: String?): String =
        extension.orEmpty()
            .trim()
            .lowercase()
            .removePrefix(".")
            .filter(Char::isLetterOrDigit)
            .ifBlank { "bin" }

    fun targetFileFor(assetId: String, extension: String?): File =
        File(managedDir, "$assetId.${safeExtension(extension)}")

    fun partialFileFor(assetId: String, extension: String?): File =
        File(managedDir, "$assetId.${safeExtension(extension)}.part")

    fun probeLocalAudio(uriOrPath: String): AudioProbeResult? {
        val (sizeBytes, readable) = inspectSizeAndReadability(uriOrPath)
        if (!readable || sizeBytes < MIN_AUDIO_BYTES) return null
        val guessedExt = guessExtension(uriOrPath)
        if (guessedExt != null && guessedExt !in SUPPORTED_EXTENSIONS) {
            return AudioProbeResult(
                mimeType = mimeForExtension(guessedExt),
                codec = guessedExt.uppercase(),
                bitDepth = null,
                sampleRateHz = null,
                sizeBytes = sizeBytes,
                playable = false,
            )
        }
        val probed = probeWithExtractor(uriOrPath)
        return AudioProbeResult(
            mimeType = probed?.mimeType ?: guessedExt?.let(::mimeForExtension),
            codec = probed?.codec ?: guessedExt?.uppercase(),
            bitDepth = probed?.bitDepth,
            sampleRateHz = probed?.sampleRateHz,
            sizeBytes = sizeBytes,
            playable = probed?.playable ?: (guessedExt in SUPPORTED_EXTENSIONS),
        )
    }

    private fun inspectSizeAndReadability(uriOrPath: String): Pair<Long, Boolean> = runCatching {
        if (uriOrPath.startsWith("content://")) {
            val uri = Uri.parse(uriOrPath)
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                val len = afd.length.takeIf { it > 0L } ?: afd.parcelFileDescriptor.statSize.takeIf { it > 0L } ?: 0L
                len to true
            } ?: (0L to false)
        } else {
            val path = if (uriOrPath.startsWith("file://")) Uri.parse(uriOrPath).path.orEmpty() else uriOrPath
            val file = File(path)
            if (file.isFile && file.canRead()) file.length() to true else 0L to false
        }
    }.getOrDefault(0L to false)

    private fun probeWithExtractor(uriOrPath: String): AudioProbeResult? = runCatching {
        val extractor = MediaExtractor()
        try {
            if (uriOrPath.startsWith("content://")) {
                extractor.setDataSource(context, Uri.parse(uriOrPath), null)
            } else {
                val path = if (uriOrPath.startsWith("file://")) Uri.parse(uriOrPath).path.orEmpty() else uriOrPath
                extractor.setDataSource(path)
            }
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("audio/")) continue
                val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else null
                val bitDepth = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                    format.containsKey(MediaFormat.KEY_PCM_ENCODING)
                ) {
                    when (format.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                        android.media.AudioFormat.ENCODING_PCM_8BIT -> 8
                        android.media.AudioFormat.ENCODING_PCM_16BIT -> 16
                        android.media.AudioFormat.ENCODING_PCM_FLOAT -> 32
                        else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            when (format.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                                android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
                                android.media.AudioFormat.ENCODING_PCM_32BIT -> 32
                                else -> null
                            }
                        } else null
                    }
                } else null
                return AudioProbeResult(
                    mimeType = mime,
                    codec = mime.substringAfter("audio/").uppercase(),
                    bitDepth = bitDepth,
                    sampleRateHz = sampleRate,
                    sizeBytes = 0L,
                    playable = true,
                )
            }
            null
        } finally {
            runCatching { extractor.release() }
        }
    }.getOrNull()

    fun sha256Hex(file: File): String = digestHex(file, "SHA-256")

    fun sha1Hex(file: File): String = digestHex(file, "SHA-1")

    /**
     * Verifies either a plain SHA-256 hex digest or a `"sha1:<hex>"` spec.
     * Returns `true` when no expected checksum was supplied by the provider.
     */
    fun verifyChecksum(file: File, expectedSpec: String?): Boolean {
        val raw = expectedSpec?.trim().orEmpty()
        if (raw.isEmpty()) return true
        return if (raw.startsWith("sha1:", ignoreCase = true)) {
            sha1Hex(file).equals(raw.substringAfter(':').trim(), ignoreCase = true)
        } else {
            sha256Hex(file).equals(raw, ignoreCase = true)
        }
    }

    private fun digestHex(file: File, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    data class DeleteOutcome(val status: Status, val freedBytes: Long = 0L) {
        enum class Status { DELETED, MISSING, REFUSED, FAILED }

        companion object {
            val MISSING = DeleteOutcome(Status.MISSING)
            val REFUSED = DeleteOutcome(Status.REFUSED)
            val FAILED = DeleteOutcome(Status.FAILED)
            fun deleted(bytes: Long) = DeleteOutcome(Status.DELETED, bytes)
        }
    }

    companion object {
        const val MANAGED_DIR_NAME = "travel_media"
        const val SAFETY_MARGIN_FLOOR_BYTES = 512L * 1024 * 1024
        const val SAFETY_MARGIN_FREE_FRACTION = 0.10
        const val MIN_AUDIO_BYTES = 1_024L
        val SUPPORTED_EXTENSIONS = setOf("flac", "m4a", "mp3", "opus", "ogg", "webm", "wav", "aac")

        fun guessExtension(uriOrPath: String): String? {
            val cleaned = uriOrPath.substringBefore('?').substringBefore('#')
            val name = cleaned.substringAfterLast('/')
            val dot = name.lastIndexOf('.')
            if (dot <= 0 || dot == name.lastIndex) return null
            return name.substring(dot + 1).lowercase().takeIf { it.all(Char::isLetterOrDigit) }
        }

        fun mimeForExtension(ext: String): String? = when (ext.lowercase()) {
            "flac" -> "audio/flac"
            "m4a" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "opus" -> "audio/opus"
            "ogg" -> "audio/ogg"
            "webm" -> "audio/webm"
            "wav" -> "audio/wav"
            "aac" -> "audio/aac"
            else -> null
        }
    }
}
