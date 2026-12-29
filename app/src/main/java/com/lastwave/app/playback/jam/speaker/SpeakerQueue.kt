package com.lastwave.app.playback.jam.speaker

import android.content.Context
import android.net.Uri
import com.lastwave.app.data.generate.LocalAudioFormats
import com.lastwave.app.data.jam.speaker.MAX_TRACKS
import com.lastwave.app.data.jam.speaker.Recording
import com.lastwave.app.data.local.db.DownloadedTrackDao
import com.lastwave.app.data.playlist.PlaylistRepository
import com.lastwave.app.playback.PlayableTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import javax.inject.Inject

internal class QueueIssue(message: String) : Exception(message)

internal suspend fun InputStream.recordingId(): Pair<String, Long> {
    val context = currentCoroutineContext()
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(128 * 1024)
    var size = 0L
    while (true) {
        context.ensureActive()
        val count = read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
        size += count
    }
    return digest.digest().joinToString("") { "%02x".format(it) } to size
}

internal class SpeakerQueue @Inject constructor(
    @ApplicationContext context: Context,
    private val playlists: PlaylistRepository,
    private val downloads: DownloadedTrackDao,
) {
    private val resolver = context.contentResolver

    private fun localUri(url: String?): Uri? {
        val path = LocalAudioFormats.importedPathOrNull(url) ?: return null
        return if (url != null && url.startsWith("/")) Uri.fromFile(File(path)) else Uri.parse(url)
    }

    private suspend fun identity(uri: Uri, sizes: Set<Long>? = null): Pair<String, Long>? {
        try {
            resolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                val length = descriptor.length
                if (length <= 0 || (sizes != null && length !in sizes)) return null
                return descriptor.createInputStream().use { it.recordingId() }.takeIf { it.second == length }
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
        }
        return null
    }

    suspend fun manifest(
        tracks: List<PlayableTrack>, online: Boolean, files: MutableMap<String, Uri>, progress: (String) -> Unit,
    ): List<Recording> = withContext(Dispatchers.IO) {
        if (tracks.size !in 1..MAX_TRACKS) throw QueueIssue("Queue 1 to $MAX_TRACKS songs in Mist first.")
        val checked = mutableMapOf<Uri, Pair<String, Long>>()
        tracks.mapIndexed { index, track ->
            progress("Checking ${index + 1} of ${tracks.size} · ${track.title}")
            // Leave space for the hash and multi-byte text in one Nearby payload.
            val title = track.title.take(60).filterNot(Char::isISOControl)
            val artist = track.artist.take(40).filterNot(Char::isISOControl)
            if (online) {
                val item = Recording(title, artist, track.videoId.orEmpty())
                if (!item.valid(true)) throw QueueIssue("No exact streaming ID for $title")
                item
            } else {
                val uri = localUri(track.playbackUrl) ?: throw QueueIssue("Queue $title from Local songs or Downloads.")
                val (id, bytes) = checked.getOrPut(uri) { identity(uri) ?: throw QueueIssue("Cannot read all of $title") }
                files[id] = uri
                Recording(title, artist, id, bytes)
            }
        }
    }

    suspend fun match(
        tracks: List<Recording>, local: List<PlayableTrack>, progress: (String) -> Unit,
    ): Map<String, Uri> = withContext(Dispatchers.IO) {
        val candidates = buildSet {
            local.forEach { add(it.playbackUrl) }
            downloads.getAll().first().forEach {
                add(it.mediaStoreUri)
                add(it.filePath)
            }
            playlists.getLocalSongs()?.tracks?.forEach { add(it.url) }
        }.mapNotNull(::localUri).distinct()
        val missing = tracks.associateBy { it.id }.toMutableMap()
        val found = mutableMapOf<String, Uri>()
        var sizes = missing.values.mapTo(mutableSetOf()) { it.bytes }
        for (uri in candidates) {
            currentCoroutineContext().ensureActive()
            val (id, bytes) = identity(uri, sizes) ?: continue
            if (missing[id]?.bytes != bytes) continue
            found[id] = uri
            missing.remove(id)
            if (missing.isEmpty()) break
            sizes = missing.values.mapTo(mutableSetOf()) { it.bytes }
            progress("Matched ${found.size} · Checking ${missing.values.first().title}")
        }
        if (missing.isNotEmpty()) throw QueueIssue("Missing or different · " + missing.values.joinToString { it.title }.take(115))
        found
    }
}
