package com.lastwave.app.playback.jam.speaker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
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
import com.lastwave.app.playback.updateSignalPath
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import kotlin.math.roundToInt

private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
private const val SPEAKER_SYNC_TAG = "SpeakerSync"
private const val MIN_ONLINE_BUFFER_AHEAD_MS = 20_000L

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
    private var queueJob: Job? = null
    private var checkedRevision = -1L
    private var closed = false
    private var originalStreamVolume: Int? = null
    private var lastAppliedStreamVolume = -1
    private var suppressVolumeEchoUntilMs = 0L
    private var volumeReceiver: BroadcastReceiver? = null
    private var playerVolumeFallback = 1f
    @Volatile private var priming = false
    var isNearby: Boolean = false
        private set
    val problem = MutableStateFlow<String?>(null)
    val progress = MutableStateFlow("")
    lateinit var room: SpeakerRoom
        private set
    lateinit var link: SpeakerLink
        private set
    override val position get() = deck?.currentPosition ?: 0L

    private fun currentStreamFraction(): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return (audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max).coerceIn(0f, 1f)
    }

    private fun speaker(): AudioDeviceInfo? {
        val output = music.internalDirectOutput
        if (music.state.value.isCasting || output.isAndroidAutoActive() ||
            output.currentRoute().first != InternalRoute.SPEAKER) return null
        return audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        }
    }

    fun start(host: Boolean, nearby: Boolean, online: Boolean, display: String) {
        isNearby = nearby
        music.isSpeakerModeActive = true
        music.updateSignalPath()
        val name = display.trim().ifBlank { Build.MODEL }.take(24)
        room = SpeakerRoom(host, name, this, SystemClock::elapsedRealtime, online)
        link = if (nearby) NearbySpeakerLink(context, scope, room, name, ::fail)
            else WifiSpeakerLink(context, scope, room, name, ::fail)
        originalStreamVolume = runCatching { audio.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        room.setVolume(currentStreamFraction(), applyLocally = false)
        if (host) {
            registerHostVolumeObserver()
            music.speakerRoomInterceptor = { tracks, startIndex ->
                if (closed || !::room.isInitialized || !room.host) false
                else {
                    loadTracks(tracks, startIndex, playWhenReady = true)
                    true
                }
            }
        }
        scope.launch {
            music.internalDirectOutput.deviceChanges.first { speaker() == null }
            fail("Disconnect external audio and use this phone’s speaker.")
        }
        if (closed) return
        val snapshot = music.state.value
        val tracks = snapshot.queue.ifEmpty { listOfNotNull(snapshot.current) }
        music.holdQueueForWrapped()
        scope.launch {
            music.state.dropWhile { it.isPlaying }.first { it.isCasting || (!host && it.isPlaying) }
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

    /** Replaces the live room queue with [tracks] so the host can change songs without leaving Speaker Mode. */
    fun loadTracks(tracks: List<PlayableTrack>, startIndex: Int = 0, playWhenReady: Boolean = false) {
        if (closed || !::room.isInitialized || !room.host || tracks.isEmpty()) return
        val windowStart = if (tracks.size <= MAX_TRACKS) 0 else startIndex.coerceIn(0, tracks.size - MAX_TRACKS)
        val window = tracks.subList(windowStart, minOf(tracks.size, windowStart + MAX_TRACKS))
        val windowIndex = (startIndex - windowStart).coerceIn(window.indices)
        queueJob?.cancel()
        queueJob = scope.launch {
            try {
                val manifest = library.manifest(window, room.online, files) { progress.value = it }
                progress.value = ""
                checkedRevision = -1L
                val autoPlay = playWhenReady && room.view.value.members.size >= 2
                room.replaceQueue(manifest, windowIndex, autoPlay = autoPlay)
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                progress.value = ""
                room.report((error as? QueueIssue)?.message ?: "Could not load selected song.")
            }
        }
    }

    /** Loads Mist's current queue (e.g. after browsing Home and adding tracks to queue). */
    fun loadCurrentMistQueue() {
        val snapshot = music.state.value
        val tracks = snapshot.queue.ifEmpty { listOfNotNull(snapshot.current) }
        if (tracks.isEmpty()) {
            progress.value = "Queue a song in Mist first."
            return
        }
        loadTracks(tracks, snapshot.currentIndex.coerceIn(tracks.indices))
    }

    private fun registerHostVolumeObserver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (closed || intent?.action != VOLUME_CHANGED_ACTION) return
                val streamType = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
                if (streamType != AudioManager.STREAM_MUSIC) return
                val newVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (SystemClock.elapsedRealtime() < suppressVolumeEchoUntilMs && newVol == lastAppliedStreamVolume) return
                room.setVolume(currentStreamFraction(), applyLocally = false)
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(VOLUME_CHANGED_ACTION),
                ContextCompat.RECEIVER_EXPORTED,
            )
            volumeReceiver = receiver
        }
    }

    override fun setRoomVolume(level: Float) {
        val safe = level.coerceIn(0f, 1f)
        val updatedStream = runCatching {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val target = (safe * max).roundToInt().coerceIn(0, max)
            suppressVolumeEchoUntilMs = SystemClock.elapsedRealtime() + 400L
            lastAppliedStreamVolume = target
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            audio.getStreamVolume(AudioManager.STREAM_MUSIC) == target
        }.getOrDefault(false)
        playerVolumeFallback = if (updatedStream) 1f else safe
        if (!priming && room.view.value.playing) deck?.volume = playerVolumeFallback
    }

    override fun prepare(queue: Signal.Queue, cue: Signal.Cue) {
        load?.cancel()
        deck?.removeListener(this)
        val queueChanged = queue.revision != checkedRevision
        // Keep the stream and its buffered data across pause, resume and seeks of the same queue.
        if (queueChanged || index != cue.index || deck?.playbackState != Player.STATE_READY) {
            deck?.release()
            deck = null
        }
        if (queueChanged || upcoming?.first != cue.index + 1) {
            val next = upcoming
            upcoming = null
            if (!queueChanged && next?.first == cue.index && next.second.playbackState == Player.STATE_READY) {
                deck = next.second
            } else {
                next?.second?.release()
            }
        }
        index = cue.index
        load = scope.launch {
            var title = queue.tracks[cue.index].title
            try {
                if (!queue.online && checkedRevision != queue.revision) {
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
                checkedRevision = queue.revision
                current.setAudioAttributes(AudioAttributes.DEFAULT, true)
                if (queue.online) {
                    val targetAheadMs = minOf(MIN_ONLINE_BUFFER_AHEAD_MS, (current.duration - cue.position).coerceAtLeast(1_000L))
                    awaitBufferAhead(current, targetAheadMs, title)
                }
                current.volume = 0f
                val warmUpMs = primeAudioOutput(current, cue.position)
                current.addListener(this@SpeakerSession)
                Log.d(
                    SPEAKER_SYNC_TAG,
                    "prepared round=${cue.round} host=${room.host} online=${queue.online} " +
                        "warmUpMs=$warmUpMs bufAheadMs=${(current.bufferedPosition - current.currentPosition).coerceAtLeast(0L)} " +
                        "offsetMs=${room.clockOffsetMs} rttMs=${room.clockRttMs} uncMs=${room.clockUncertaintyMs}",
                )
                room.prepared(cue.round, current.duration, warmUpMs)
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

    private suspend fun awaitBufferAhead(player: ExoPlayer, targetAheadMs: Long, title: String) {
        withTimeout(45_000) {
            while (true) {
                currentCoroutineContext().ensureActive()
                val ahead = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0L)
                if (ahead >= targetAheadMs) return@withTimeout
                room.report("Buffering ${ahead / 1000}s / ${targetAheadMs / 1000}s · $title")
                delay(200)
            }
        }
    }

    /**
     * Silently warms the decoder, AudioTrack, and speaker amplifier before reporting Ready so
     * slower hardware (e.g. cold DSP/amplifier ramp) is measured and compensated ahead of start.
     */
    private suspend fun primeAudioOutput(player: ExoPlayer, targetPositionMs: Long): Long {
        priming = true
        val startElapsed = SystemClock.elapsedRealtime()
        return try {
            player.volume = 0f
            player.play()
            val deadline = startElapsed + 500L
            while (SystemClock.elapsedRealtime() < deadline) {
                currentCoroutineContext().ensureActive()
                if (player.currentPosition - targetPositionMs >= 20L) break
                delay(10)
            }
            val warmMs = (SystemClock.elapsedRealtime() - startElapsed).coerceIn(0L, MAX_OUTPUT_DELAY)
            player.pause()
            player.seekTo(targetPositionMs)
            withTimeout(10_000) { player.awaitReady() }
            warmMs
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            runCatching {
                player.pause()
                player.seekTo(targetPositionMs)
            }
            0L
        } finally {
            player.volume = 0f
            priming = false
        }
    }

    override fun play() {
        deck?.let {
            if (it.playbackState != Player.STATE_READY) return room.trouble("Buffering")
            it.volume = playerVolumeFallback
            it.play()
            if (!it.playWhenReady || it.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                room.trouble("Audio focus lost")
            }
        }
    }

    override fun pause() {
        deck?.let {
            it.pause()
            it.volume = 0f
        }
        speed(1f)
    }

    override fun speed(value: Float) {
        deck?.let { if (it.playbackParameters.speed != value) it.setPlaybackSpeed(value) }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (closed || priming || player !== deck) return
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
        music.speakerRoomInterceptor = null
        music.isSpeakerModeActive = false
        music.updateSignalPath()
        volumeReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        volumeReceiver = null
        if (::room.isInitialized && !room.host) {
            originalStreamVolume?.let { saved ->
                runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0) }
            }
        }
        scope.cancel()
        if (::link.isInitialized) link.close()
        deck?.release()
        upcoming?.second?.release()
        deck = null
        upcoming = null
    }
}
