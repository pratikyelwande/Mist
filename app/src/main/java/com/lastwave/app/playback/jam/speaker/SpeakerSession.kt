@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.lastwave.app.playback.jam.speaker

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.lastwave.app.data.jam.speaker.*
import com.lastwave.app.playback.InternalRoute
import com.lastwave.app.playback.MusicPlayer
import com.lastwave.app.playback.PlayableTrack
import com.lastwave.app.playback.awaitReady
import com.lastwave.app.playback.toMediaItem
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import javax.inject.Inject

internal class SpeakerSession @Inject constructor(
    private val music: MusicPlayer,
    private val library: SpeakerQueue,
) : RoomOutput, Player.Listener {
    private val context = music.appContext
    private val audio = context.getSystemService(AudioManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val files = mutableMapOf<String, Uri>()
    private var deck: ExoPlayer? = null
    private var index = -1
    private var upcoming: Pair<Int, ExoPlayer>? = null
    private var load: Job? = null
    private var checked = false
    private var closed = false
    val problem = MutableStateFlow<String?>(null)
    val progress = MutableStateFlow("")
    lateinit var room: SpeakerRoom
        private set
    lateinit var link: SpeakerLink
        private set
    override val position get() = deck?.currentPosition ?: 0L

    private fun speaker(): AudioDeviceInfo? {
        val output = music.internalDirectOutput
        if (music.state.value.isCasting || output.isAndroidAutoActive() ||
            output.currentRoute().first != InternalRoute.SPEAKER) return null
        return audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        }
    }

    fun start(host: Boolean, nearby: Boolean, online: Boolean, display: String) {
        val name = display.trim().ifBlank { Build.MODEL }.take(24)
        room = SpeakerRoom(host, name, this, SystemClock::elapsedRealtime, online)
        link = if (nearby) NearbySpeakerLink(context, scope, room, name, ::fail)
            else WifiSpeakerLink(context, scope, room, name, ::fail)
        scope.launch {
            music.internalDirectOutput.deviceChanges.first { speaker() == null }
            fail("Disconnect external audio and use this phone’s speaker.")
        }
        if (closed) return
        val snapshot = music.state.value
        val tracks = snapshot.queue.ifEmpty { listOfNotNull(snapshot.current) }
        music.holdQueueForWrapped()
        scope.launch {
            music.state.dropWhile { it.isPlaying }.first { it.isPlaying || it.isCasting }
            fail("Another player took over audio.")
        }
        scope.launch {
            try {
                if (host) {
                    val manifest = library.manifest(tracks, online, files) { progress.value = it }
                    progress.value = ""
                    room.open(manifest)
                }
                link.start()
                while (isActive) {
                    room.tick()
                    delay(room.tickDelay())
                }
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                fail((error as? QueueIssue)?.message ?: "Could not open this room. Check the queue and connection.")
            }
        }
    }

    override fun prepare(queue: Signal.Queue, cue: Signal.Cue) {
        load?.cancel()
        deck?.removeListener(this)
        // Keep the stream and its buffered data across pause, resume and seeks.
        if (index != cue.index || deck?.playbackState != Player.STATE_READY) {
            deck?.release()
            deck = null
        }
        index = cue.index
        if (upcoming?.first != index + 1) {
            val next = upcoming
            upcoming = null
            if (next?.first == index && next.second.playbackState == Player.STATE_READY) deck = next.second
            else next?.second?.release()
        }
        load = scope.launch {
            var title = queue.tracks[cue.index].title
            try {
                if (!queue.online && !checked) {
                    if (!room.host) {
                        room.report("Checking queue")
                        files.putAll(library.match(queue.tracks, music.state.value.queue) { progress.value = it })
                        progress.value = ""
                    }
                    // Opening every distinct file catches unsupported codecs before the first countdown.
                    val otherTracks = queue.tracks.distinctBy { it.id }.filter { it.id != queue.tracks[cue.index].id }
                    for ((i, item) in otherTracks.withIndex()) {
                        title = item.title
                        room.report("Checking ${i + 1} of ${otherTracks.size + 1} · $title")
                        open(item, false, 0).release()
                    }
                }
                title = queue.tracks[cue.index].title
                room.report("Preparing · $title")
                val current = deck?.also {
                    if (it.currentPosition != cue.position) it.seekTo(cue.position)
                    withTimeout(30_000) { it.awaitReady() }
                    check(it.duration > cue.position)
                } ?: open(queue.tracks[cue.index], queue.online, cue.position)
                deck = current
                checked = true
                current.setAudioAttributes(AudioAttributes.DEFAULT, true)
                current.volume = 1f
                current.addListener(this@SpeakerSession)
                room.prepared(cue.round, current.duration)
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                progress.value = ""
                room.report((error as? QueueIssue)?.message ?: "Cannot play · $title")
                return@launch
            }
            val following = queue.tracks.getOrNull(cue.index + 1) ?: return@launch
            if (queue.online && upcoming == null) {
                try {
                    upcoming = cue.index + 1 to open(following, true, 0)
                } catch (_: Exception) {
                    currentCoroutineContext().ensureActive()
                    // A prefetch miss retries at the next track's readiness check.
                }
            }
        }
    }

    private suspend fun open(item: Recording, online: Boolean, position: Long): ExoPlayer {
        val source = if (online) withTimeout(45_000) {
            withContext(Dispatchers.IO) {
                val track = PlayableTrack(title = item.title, artist = item.artist, videoId = item.id)
                val stream = music.resolveYoutubeTrackAudioStream(track, item.id, claimPlayback = false)
                check(stream.youtubeCandidate?.videoId == item.id)
                music.auditionSources(stream).createMediaSource(track.toMediaItem(stream))
            }
        } else {
            // A local playlist or manifest must never pull segments from a network.
            val uri = files.getValue(item.id)
            val data = DataSource.Factory { if (uri.scheme == "content") ContentDataSource(context) else FileDataSource() }
            ProgressiveMediaSource.Factory(data).createMediaSource(MediaItem.fromUri(uri))
        }
        val player = music.buildSilentPlayer()
        try {
            player.setPreferredAudioDevice(checkNotNull(speaker()))
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
            player.setMediaSource(source, position)
            player.prepare()
            withTimeout(30_000) { player.awaitReady() }
            check(player.duration > position && player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
            return player
        } catch (error: Throwable) {
            player.release()
            throw error
        }
    }

    override fun play() {
        deck?.let {
            if (it.playbackState != Player.STATE_READY) return room.trouble("Buffering")
            it.play()
            if (!it.playWhenReady || it.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                room.trouble("Audio focus lost")
            }
        }
    }

    override fun pause() {
        deck?.pause()
        speed(1f)
    }

    override fun speed(value: Float) {
        deck?.let { if (it.playbackParameters.speed != value) it.setPlaybackSpeed(value) }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (closed || player !== deck) return
        when {
            player.playerError != null -> room.trouble("Playback failed")
            player.playbackState == Player.STATE_ENDED -> room.ended()
            room.view.value.playing && events.contains(Player.EVENT_IS_PLAYING_CHANGED) && !player.isPlaying ->
                room.trouble("Playback interrupted")
        }
    }

    override fun send(id: String, message: Signal) = link.send(id, message.packet())
    override fun disconnect(id: String) = link.disconnect(id)

    fun fail(message: String) {
        if (closed) return
        problem.value = message
        close()
    }

    fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        if (::link.isInitialized) link.close()
        deck?.release()
        upcoming?.second?.release()
        deck = null
        upcoming = null
    }
}
