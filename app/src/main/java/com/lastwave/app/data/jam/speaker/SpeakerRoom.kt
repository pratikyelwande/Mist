package com.lastwave.app.data.jam.speaker

import com.lastwave.app.data.jam.speaker.Signal.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal data class RoomView(
    val members: List<Member> = emptyList(),
    val target: Int = 2,
    val fixedTarget: Int? = null,
    val volume: Float = 1f,
    val notice: String? = null,
    val title: String = "",
    val position: Long = 0,
    val duration: Long = 0,
    val playing: Boolean = false,
    val scheduled: Boolean = false,
    val waiting: Boolean = false,
    val dropped: List<String> = emptyList(),
    val index: Int = 0,
    val size: Int = 0,
    val delay: Long = 0,
) {
    val ready get() = members.count { it.ready }
    val canStart get() = ready == target && target >= 2 && dropped.isEmpty() && !scheduled && !playing
}

internal interface RoomOutput {
    val position: Long
    fun prepare(queue: Queue, cue: Cue)
    fun play()
    fun pause()
    fun speed(value: Float)
    fun setRoomVolume(level: Float) {}
    fun send(id: String, message: Signal)
    fun disconnect(id: String)
}

/** Serialized on the main thread, including player callbacks. Times on the wire use host elapsed time. */
internal class SpeakerRoom(
    val host: Boolean,
    private val name: String,
    private val output: RoomOutput,
    private val now: () -> Long,
    var online: Boolean = false,
) {
    val view = MutableStateFlow(RoomView())
    private val members = linkedMapOf<String, Member>()
    private val memberOutputDelay = mutableMapOf<String, Long>()
    private val waiting = mutableSetOf<String>()
    private val lastSeen = mutableMapOf<String, Long>()
    private val clock = RoomClock()
    private val barrier = StartBarrier()
    private var queue: Queue? = null
    private var queueRevision = 0L
    private var cue = Cue(0, 0, 0)
    private var prepared = false
    private var ownOutputDelayMs = 0L
    private var autoPlay = false
    private var started = false
    private var lastPing = -1L
    private var lastPulse = -1L
    private var lastSync = -1L
    private var retry = 0
    private var recovery = 0
    private var planTime = 0L
    private var startTime = 0L
    private val active get() = members.keys - waiting - HOST
    private val state get() = view.value
    val clockOffsetMs get() = clock.offset
    val clockRttMs get() = clock.lastRttMs
    val clockUncertaintyMs get() = clock.uncertaintyMs

    fun open(tracks: List<Recording>) {
        check(host && tracks.size in 1..MAX_TRACKS && tracks.all { it.valid(online) })
        val list = Queue(tracks, online, false, queueRevision)
        list.packet()
        queue = list
        members[HOST] = Member(name, "Preparing")
        recue(0, 0, false)
    }

    /** Replaces the active room queue across all connected phones (used when the host picks another song). */
    fun replaceQueue(tracks: List<Recording>, startIndex: Int = 0, autoPlay: Boolean = false) {
        check(host && tracks.size in 1..MAX_TRACKS && tracks.all { it.valid(online) })
        val nextRevision = queueRevision + 1
        val list = Queue(tracks, online, false, nextRevision)
        list.packet()
        queueRevision = nextRevision
        queue = list
        waiting.clear()
        started = false
        recovery = 0
        members.keys.filter { it != HOST }.forEach { output.send(it, list) }
        recue(startIndex.coerceIn(tracks.indices), 0, autoPlay, restart = true)
    }

    /** Null = Auto (2..5 dynamically based on joined phones); 2..5 locks target until changed or dropped. */
    fun setDesiredTarget(desired: Int?) {
        if (!host || state.playing || state.scheduled) return
        require(desired == null || desired in 2..PHONES)
        val minConnected = maxOf(2, active.size + 1)
        val nextTarget = when {
            desired != null -> maxOf(desired, minConnected).coerceIn(2, PHONES)
            state.dropped.isEmpty() -> minConnected
            else -> maxOf(state.target, minConnected)
        }
        view.update { it.copy(fixedTarget = desired, target = nextTarget) }
        roster()
    }

    /** Host-only master volume (0f..1f) pushed to all joined guests, including late joiners. */
    fun setVolume(level: Float, applyLocally: Boolean = true) {
        if (!host || !level.isFinite()) return
        val safe = level.coerceIn(0f, 1f)
        if (kotlin.math.abs(safe - state.volume) < 0.005f && !applyLocally) return
        view.update { it.copy(volume = safe) }
        if (applyLocally) output.setRoomVolume(safe)
        members.keys.filter { it != HOST }.forEach { output.send(it, Volume(safe)) }
    }

    fun connected(id: String) {
        lastSeen[id] = now()
        if (!host) output.send(HOST, Hello(name))
    }

    fun lost(id: String) {
        lastSeen.remove(id)
        if (!host) {
            stop()
            view.update { it.copy(notice = "Host disconnected") }
            return
        }
        val gone = members.remove(id) ?: return
        memberOutputDelay.remove(id)
        if (waiting.remove(id)) {
            roster()
            return
        }
        view.update { it.copy(dropped = it.dropped + gone.name) }
        hold("${gone.name} disconnected")
    }

    fun continueWithFewer() {
        if (!host || active.isEmpty() || state.dropped.isEmpty()) return
        val count = maxOf(2, active.size + 1)
        view.update { it.copy(target = count, fixedTarget = it.fixedTarget?.let { count }, dropped = emptyList()) }
        roster("Waiting for the host to resume")
    }

    fun receive(id: String, signal: Signal) {
        if (id !in lastSeen) return
        val t = now()
        lastSeen[id] = t
        if (host) {
            when {
                signal is Hello && id !in members && members.size < (state.fixedTarget ?: PHONES) -> {
                    val cleanName = signal.name.take(24)
                    val late = started || barrier.plan != null
                    if (late) waiting.add(id)
                    members[id] = Member(cleanName, if (late) "Joins next track" else "Checking queue")
                    output.send(id, checkNotNull(queue).copy(waiting = late))
                    output.send(id, Volume(state.volume))
                    if (!late) {
                        val remainingDropped = if (cleanName in state.dropped) {
                            state.dropped.toMutableList().apply { removeAt(indexOf(cleanName)) }
                        } else {
                            state.dropped
                        }
                        val minConnected = maxOf(2, active.size + 1)
                        val nextTarget = when {
                            state.fixedTarget != null -> maxOf(state.fixedTarget!!, minConnected).coerceIn(2, PHONES)
                            remainingDropped.isEmpty() -> minConnected
                            else -> maxOf(state.target, minConnected)
                        }
                        view.update { it.copy(target = nextTarget, dropped = remainingDropped) }
                        output.send(id, cue)
                    }
                    roster()
                }
                id !in members -> output.disconnect(id)
                signal is Ping -> output.send(id, Pong(signal.sent, t, now()))
                id in waiting -> return
                signal is Report && signal.round == cue.round -> {
                    val safeDelay = signal.outputDelayMs.coerceIn(0, MAX_OUTPUT_DELAY)
                    memberOutputDelay[id] = safeDelay
                    members[id] = members.getValue(id).copy(status = signal.status.take(150), ready = signal.ready)
                    if (!signal.ready && (state.playing || state.scheduled)) hold("${members[id]?.name} is not ready")
                    else roster()
                }
                signal is Ack -> barrier.acknowledge(id, signal, t)?.let { broadcast(it) }
                signal is Trouble && signal.round == cue.round -> recover("${members[id]?.name} · ${signal.reason.take(80)}")
            }
            return
        }
        when (signal) {
            is Queue -> {
                require(signal.tracks.size in 1..MAX_TRACKS && signal.tracks.all { it.valid(signal.online) })
                if (queue == null && !host) online = signal.online
                require(signal.online == online) { "Host changed music mode." }
                require(queue == null || signal.revision > queueRevision)
                queue = signal
                queueRevision = signal.revision
                prepared = false
                view.update { it.copy(waiting = signal.waiting, size = signal.tracks.size) }
            }
            is Volume -> {
                require(signal.level.isFinite() && signal.level in 0f..1f)
                view.update { it.copy(volume = signal.level) }
                output.setRoomVolume(signal.level)
            }
            is Roster -> {
                require(signal.members.size <= PHONES && signal.target in 2..PHONES)
                view.update { it.copy(members = signal.members, target = signal.target, notice = signal.notice) }
            }
            is Cue -> if (signal.round > cue.round) prepare(signal)
            is Pong -> if (signal.sent == lastPing && lastSync < lastPing) {
                val synced = clock.synced
                clock.sample(signal, t)
                lastSync = t
                if (!synced && clock.synced && prepared) reportReady()
            }
            is Plan -> if (signal.round == cue.round && prepared && clock.synced &&
                signal.play != state.playing && signal.at > planTime && signal.at - t - clock.offset in 100..8000) {
                planTime = signal.at
                barrier.offer(signal)
                view.update { it.copy(scheduled = true) }
                output.send(HOST, Ack(signal.round, signal.at))
            }
            is Commit -> if (signal.round == cue.round && signal.at == planTime &&
                !barrier.commit(signal, t + clock.offset)) trouble("Late start")
            is Pulse -> if (signal.round == cue.round && state.playing && t - startTime > 700) {
                val age = t + clock.offset - signal.time
                if (age in 0..500) {
                    val error = signal.position + age - state.delay - output.position
                    correction(error)?.let(output::speed) ?: trouble("Resyncing")
                }
            }
            else -> Unit
        }
    }

    fun prepared(round: Long, duration: Long, outputDelayMs: Long = 0) {
        if (round != cue.round) return
        prepared = true
        ownOutputDelayMs = outputDelayMs.coerceIn(0, MAX_OUTPUT_DELAY)
        view.update { it.copy(duration = duration) }
        reportReady()
    }

    private fun reportReady() {
        if (host || clock.synced) report("Ready", true, ownOutputDelayMs) else report("Measuring clock")
    }

    fun report(status: String, ready: Boolean = false, outputDelayMs: Long = 0) {
        val safeDelay = outputDelayMs.coerceIn(0, MAX_OUTPUT_DELAY)
        if (host) {
            memberOutputDelay[HOST] = safeDelay
            members[HOST] = Member(name, status, ready)
            roster()
        } else output.send(HOST, Report(cue.round, status, ready, safeDelay))
    }

    private fun roster(notice: String? = state.notice) {
        val list = members.values.toList()
        view.update { it.copy(members = list, notice = notice) }
        members.keys.filter { it != HOST }.forEach { output.send(it, Roster(list, state.target, notice)) }
        if (autoPlay && state.canStart) schedule(true)
    }

    private fun broadcast(signal: Signal) = active.forEach { output.send(it, signal) }

    private fun recue(index: Int, position: Long, play: Boolean, notice: String? = null, restart: Boolean = false) {
        val next = Cue(cue.round + 1, index, position)
        autoPlay = play
        barrier.cancel()
        retry = 0
        if (index != cue.index || restart) {
            waiting.clear()
            started = false
            recovery = 0
            val minConnected = maxOf(2, active.size + 1)
            val nextTarget = when {
                state.fixedTarget != null -> maxOf(state.fixedTarget!!, minConnected).coerceIn(2, PHONES)
                state.dropped.isEmpty() -> minConnected
                else -> maxOf(state.target, minConnected)
            }
            view.update { it.copy(target = nextTarget) }
        }
        members.keys.filterNot { it in waiting }.forEach { id ->
            members[id] = members.getValue(id).copy(status = "Preparing", ready = false)
        }
        broadcast(next)
        prepare(next)
        roster(notice)
    }

    private fun prepare(next: Cue) {
        val list = checkNotNull(queue)
        require(next.index in list.tracks.indices && next.position >= 0)
        cue = next
        prepared = false
        planTime = 0
        stop()
        val track = list.tracks[next.index]
        view.update {
            it.copy(title = listOf(track.title, track.artist).filter(String::isNotBlank).joinToString(" · "),
                index = next.index, size = list.tracks.size, position = next.position, duration = 0, waiting = false)
        }
        output.prepare(list, next)
    }

    fun toggle() {
        if (!host || state.scheduled || (!state.canStart && !state.playing)) return
        recovery = 0
        schedule(!state.playing)
    }

    fun seek(position: Long) {
        if (host && state.duration > 0 && !state.scheduled) {
            recue(cue.index, position.coerceIn(0, state.duration - 1), state.playing || autoPlay)
        }
    }

    fun next() {
        if (host && !state.scheduled && cue.index + 1 < state.size) {
            recue(cue.index + 1, 0, state.playing || autoPlay)
        }
    }

    fun ended() {
        if (!host || !state.playing) return
        if (cue.index + 1 < state.size) recue(cue.index + 1, 0, true)
        else recue(0, 0, false, "Queue finished", restart = true)
    }

    fun calibrate(ms: Long) {
        if (!state.playing && !state.scheduled) view.update { it.copy(delay = ms.coerceIn(0, MAX_DELAY)) }
    }

    private fun schedule(play: Boolean) {
        autoPlay = false
        val maxOutputDelay = if (play) {
            val participants = active + HOST
            participants.maxOfOrNull { memberOutputDelay[it] ?: 0L }?.coerceIn(0, MAX_OUTPUT_DELAY) ?: 0L
        } else 0L
        val leadMs = if (play) maxOf(1400L, 1200L + maxOutputDelay) else 900L
        val plan = Plan(cue.round, now() + leadMs + retry * 500L, play, maxOutputDelay)
        barrier.offer(plan, active)
        view.update { it.copy(scheduled = true) }
        broadcast(plan)
        roster(if (retry > 0) "Rescheduling together" else null)
    }

    private fun localDueMs(plan: Signal.Plan): Long {
        // Faster phones wait so audible output starts together across mixed hardware warm-up times.
        val hardwareLead = if (plan.play) (plan.maxOutputDelayMs - ownOutputDelayMs).coerceAtLeast(0L) else 0L
        return plan.at - clock.offset + state.delay + hardwareLead
    }

    fun trouble(reason: String) {
        if (!state.playing && !state.scheduled) {
            prepared = false
            report(reason)
            return
        }
        if (host) recover("$name · $reason") else {
            stop()
            prepared = false
            output.send(HOST, Trouble(cue.round, reason))
        }
    }

    private fun recover(reason: String) {
        if (!state.playing && !state.scheduled) return
        val resume = ++recovery <= 2 && (barrier.plan?.play ?: state.playing)
        recue(cue.index, if (state.playing) output.position else cue.position, resume, reason)
    }

    private fun hold(reason: String) {
        recue(cue.index, if (state.playing) output.position else cue.position, false, reason)
    }

    fun stop() {
        barrier.cancel()
        view.update { it.copy(playing = false, scheduled = false) }
        output.pause()
    }

    fun tick() {
        val t = now()
        lastSeen.filterValues { t - it > 4500 }.keys.forEach(output::disconnect)
        if (!host && HOST in lastSeen && (lastPing < 0 || t - lastPing >= if (clock.synced) 1000 else 180)) {
            lastPing = t
            output.send(HOST, Ping(t))
        }
        if (host && barrier.expired(t)) {
            if (++retry <= 3) schedule(checkNotNull(barrier.plan).play) else hold("A phone missed the countdown")
        }
        val plan = barrier.plan
        if (!host && plan != null && !barrier.committed && t + clock.offset >= plan.at) {
            return trouble("No start confirmation")
        }
        if (plan != null && barrier.committed) {
            val due = localDueMs(plan)
            if (t >= due) {
                barrier.cancel()
                retry = 0
                if (plan.play && t - due > 60) return trouble("Missed start")
                if (plan.play) {
                    startTime = t
                    started = true
                    view.update { it.copy(playing = true, scheduled = false) }
                    output.play()
                } else {
                    val position = output.position
                    stop()
                    if (host) recue(cue.index, position, false)
                }
            }
        }
        if (state.playing && (lastPulse < 0 || t - lastPulse >= 500)) {
            lastPulse = t
            val position = output.position
            view.update { it.copy(position = position) }
            if (host) broadcast(Pulse(cue.round, t, position + state.delay))
        }
    }

    fun tickDelay(): Long {
        val plan = barrier.plan ?: return 100
        val remaining = localDueMs(plan) - now()
        return when {
            remaining <= 25L -> remaining.coerceIn(1L, 2L)
            remaining <= 200L -> remaining.coerceIn(2L, 12L)
            else -> remaining.coerceIn(10L, 40L)
        }
    }
}
