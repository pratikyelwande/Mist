package com.lastwave.app.data.jam.speaker

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs

internal const val PHONES = 5
internal const val MAX_PACKET = 30_000
internal const val MAX_TRACKS = 60
internal const val MAX_DELAY = 200L
internal const val MAX_OUTPUT_DELAY = 400L
internal const val MAX_CLOCK_UNCERTAINTY_MS = 120L
internal const val HOST = "host"

@Serializable
internal data class Recording(val title: String, val artist: String, val id: String, val bytes: Long = 0) {
    fun valid(online: Boolean) = title.length <= 60 && artist.length <= 40 &&
        if (online) id.matches(Regex("[a-zA-Z0-9_-]{11}")) && bytes == 0L
        else id.matches(Regex("[0-9a-f]{64}")) && bytes > 0
}

@Serializable
internal data class Member(val name: String, val status: String, val ready: Boolean = false)

@Serializable
internal sealed interface Signal {
    @Serializable data class Hello(val name: String) : Signal
    @Serializable data class Queue(
        val tracks: List<Recording>,
        val online: Boolean,
        val waiting: Boolean,
        val revision: Long = 0,
    ) : Signal
    @Serializable data class Roster(val members: List<Member>, val target: Int, val notice: String?) : Signal
    @Serializable data class Volume(val level: Float) : Signal
    @Serializable data class Ping(val sent: Long) : Signal
    @Serializable data class Pong(val sent: Long, val received: Long, val replied: Long) : Signal
    @Serializable data class Cue(val round: Long, val index: Int, val position: Long) : Signal
    @Serializable data class Report(
        val round: Long,
        val status: String,
        val ready: Boolean = false,
        val outputDelayMs: Long = 0,
    ) : Signal
    @Serializable data class Plan(
        val round: Long,
        val at: Long,
        val play: Boolean,
        val maxOutputDelayMs: Long = 0,
    ) : Signal
    @Serializable data class Ack(val round: Long, val at: Long) : Signal
    @Serializable data class Commit(val round: Long, val at: Long) : Signal
    @Serializable data class Pulse(val round: Long, val time: Long, val position: Long) : Signal
    @Serializable data class Trouble(val round: Long, val reason: String) : Signal
}

internal fun Signal.packet() = Json.encodeToString<Signal>(this).encodeToByteArray().also {
    require(it.size <= MAX_PACKET)
}

internal fun decodeSignal(bytes: ByteArray): Signal {
    require(bytes.size in 1..MAX_PACKET)
    return Json.decodeFromString<Signal>(bytes.decodeToString())
}

/** Ignore slow round trips and retire old samples as the two oscillators drift. */
internal class RoomClock {
    private val samples = ArrayDeque<Pair<Long, Long>>()
    var offset = 0L
        private set
    var lastRttMs = Long.MAX_VALUE
        private set
    var uncertaintyMs = Long.MAX_VALUE
        private set
    val synced get() = samples.size >= 5 && uncertaintyMs <= MAX_CLOCK_UNCERTAINTY_MS

    fun sample(pong: Signal.Pong, now: Long) {
        val elapsed = now - pong.sent
        val processing = pong.replied - pong.received
        val rtt = elapsed - processing
        val maxRtt = if (samples.size >= 5) 220L else 300L
        if (elapsed !in 0..1000 || processing !in 0..elapsed || rtt > maxRtt) return
        lastRttMs = rtt
        val delta = ((pong.received - pong.sent) + (pong.replied - now)) / 2
        samples.addLast(rtt to delta)
        if (samples.size > 11) samples.removeFirst()
        val fastest = samples.sortedBy { it.first }.take(3)
        val minRtt = fastest.first().first
        uncertaintyMs = (minRtt + 1L) / 2L
        val tight = fastest.filter { it.first <= minRtt * 2 + 20 }
        val deltas = tight.map { it.second }.sorted()
        offset = deltas[deltas.size / 2]
    }
}

/** Positive error means this phone is behind the host. Large errors require a new room cue. */
internal fun correction(errorMs: Long): Float? = when {
    abs(errorMs) >= 120L -> null
    abs(errorMs) <= 4L -> 1f
    else -> 1f + (errorMs / 2500f).coerceIn(-0.015f, 0.015f)
}

/** A proposal never authorizes playback. Only a matching commit may start a local timer. */
internal class StartBarrier {
    private val pending = mutableSetOf<String>()
    var plan: Signal.Plan? = null
        private set
    var committed = false
        private set

    fun offer(next: Signal.Plan, guests: Set<String> = emptySet()) {
        pending.clear()
        pending.addAll(guests)
        plan = next
        committed = false
    }

    fun acknowledge(id: String, ack: Signal.Ack, now: Long): Signal.Commit? {
        val p = plan ?: return null
        if (committed || p.at != ack.at || p.round != ack.round || p.at - now <= 400) return null
        if (!pending.remove(id) || pending.isNotEmpty()) return null
        return Signal.Commit(p.round, p.at).also { committed = true }
    }

    fun commit(message: Signal.Commit, now: Long): Boolean {
        val p = plan ?: return false
        if (p.at != message.at || p.round != message.round || p.at - now < 60) return false
        committed = true
        return true
    }

    fun expired(now: Long) = !committed && plan?.let { it.at - now <= 400 } == true

    fun cancel() {
        plan = null
        committed = false
        pending.clear()
    }
}
