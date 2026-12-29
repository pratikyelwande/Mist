package com.lastwave.app.data.jam.speaker

import com.lastwave.app.playback.jam.speaker.recordingId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SpeakerRoomTest {
    private val tracks = listOf(Recording("One", "A", "1".repeat(64), 100), Recording("Two", "B", "2".repeat(64), 200))
    private var now = 10_000L
    private val messages = ArrayDeque<Triple<String, String, Signal>>()
    private val phones = mutableMapOf<String, Phone>()
    private val host = Phone(HOST, 0)
    private val room get() = host.room

    private inner class Phone(val id: String, offset: Long) : RoomOutput {
        val room = SpeakerRoom(id == HOST, id, this, { now + offset })
        var cue: Signal.Cue? = null
        var slow = false
        var skipAck = false
        var started = -1L
        var starts = 0
        val state get() = room.view.value
        override val position get() = (cue?.position ?: 0) + if (started >= 0) now - started else 0
        override fun prepare(queue: Signal.Queue, cue: Signal.Cue) {
            this.cue = cue
            if (!slow) ready()
        }
        fun ready() = room.prepared(checkNotNull(cue).round, 180_000)
        override fun play() {
            started = now
            starts++
        }
        override fun pause() { started = -1 }
        override fun speed(value: Float) = Unit
        override fun send(id: String, message: Signal) {
            if (skipAck && message is Signal.Ack) return
            messages.add(Triple(this.id, id, decodeSignal(message.packet())))
        }
        override fun disconnect(id: String) { room.lost(id) }
    }

    private fun guest(id: String, offset: Long): Phone {
        val phone = Phone(id, offset)
        phones[id] = phone
        room.connected(id)
        phone.room.connected(HOST)
        return phone
    }

    private fun setup(slow: Boolean = false) {
        phones[HOST] = host
        room.open(tracks)
        guest("Aditi", 9000).slow = slow
        guest("Ben", -300)
        guest("Cleo", 600)
        guest("Dev", 30_000)
        advance(1200)
    }

    private fun advance(ms: Int) {
        repeat(ms / 10) {
            now += 10
            phones.values.forEach { it.room.tick() }
            while (messages.isNotEmpty()) {
                val (from, to, signal) = messages.removeFirst()
                phones[to]?.room?.receive(from, signal)
            }
        }
    }

    @Test fun fiveClocksWaitForTheLastPreparedGuestThenStartTogether() {
        setup(slow = true)
        assertEquals(4, host.state.ready)
        room.toggle()
        advance(2000)
        assertTrue(phones.values.none { it.starts > 0 })
        phones.getValue("Aditi").ready()
        advance(10)
        assertTrue(host.state.canStart)
        room.toggle()
        advance(1390)
        assertTrue(phones.values.none { it.starts > 0 })
        advance(10)
        assertTrue(phones.values.all { it.started == now })
    }

    @Test fun noCommitUntilEveryAckAndOldAcksCannotCommitANewPlan() {
        setup()
        val last = phones.getValue("Dev")
        last.skipAck = true
        val old = Signal.Ack(host.cue!!.round, now + 1400)
        room.toggle()
        advance(1200)
        room.receive(last.id, old)
        advance(800)
        assertTrue(phones.values.none { it.starts > 0 })
        last.skipAck = false
        advance(3000)
        assertTrue(phones.values.all { it.starts == 1 })
    }

    @Test fun dropoutCancelsCommittedStartAndRejoiningGuestWaitsForNextTrack() {
        setup()
        room.toggle()
        advance(500)
        phones.remove("Cleo")
        room.lost("Cleo")
        advance(1500)
        assertFalse(host.state.canStart)
        assertEquals(listOf("Cleo"), host.state.dropped)
        assertTrue(phones.values.none { it.starts > 0 })
        room.continueWithFewer()
        room.toggle()
        advance(2000)
        assertTrue(phones.values.all { it.state.playing })
        val late = guest("Cleo", 500)
        advance(1200)
        assertTrue(late.state.waiting)
        assertEquals(0, late.starts)
        room.next()
        advance(1700)
        assertTrue(phones.values.all { it.state.playing && it.state.index == 1 })
        assertEquals(5, host.state.ready)
    }

    @Test fun pauseSeekResumeNextAndStallRequireFreshReadiness() {
        setup()
        room.toggle()
        advance(1900)
        room.toggle()
        advance(1200)
        assertTrue(phones.values.none { it.state.playing })
        room.seek(75_000)
        advance(100)
        assertTrue(phones.values.all { it.position == 75_000L })
        room.toggle()
        advance(1600)
        val slow = phones.getValue("Ben")
        slow.slow = true
        slow.room.trouble("Buffering")
        advance(2000)
        assertTrue(phones.values.none { it.state.playing })
        slow.slow = false
        slow.ready()
        advance(1600)
        assertTrue(phones.values.all { it.starts == 3 })
        room.ended()
        advance(1600)
        assertTrue(phones.values.all { it.state.index == 1 && it.starts == 4 })
        room.ended()
        advance(2000)
        assertTrue(phones.values.none { it.state.playing })
    }

    @Test fun slowRoundTripsDoNotSkewTheClockAndDriftCorrectionsAreBounded() {
        val clock = RoomClock()
        repeat(5) { clock.sample(Signal.Pong(100, 155, 156), 111) }
        clock.sample(Signal.Pong(100, 300, 301), 301)
        assertEquals(50L, clock.offset)
        assertTrue(clock.synced)
        assertEquals(1f, correction(3))
        assertTrue(correction(50)!! in 1.001f..1.015f)
        assertTrue(correction(-50)!! in 0.985f..0.999f)
        assertNull(correction(120))
    }

    @Test fun guestsRejectRemotePathsAndMismatchedModes() {
        val guest = guest("Cleo", 400)
        assertThrows(IllegalArgumentException::class.java) {
            guest.room.receive(HOST, Signal.Queue(listOf(Recording("song", "", "file:///data/test", 1)), false, false))
        }
        assertThrows(IllegalArgumentException::class.java) {
            guest.room.receive(HOST, Signal.Queue(listOf(Recording("song", "", "abc12345678")), true, false))
        }
    }

    @Test fun delayedCommitCannotStartAReplacedCue() {
        setup()
        val guest = phones.getValue("Aditi")
        val old = Signal.Commit(guest.cue!!.round, now + 1400)
        room.toggle()
        advance(500)
        room.lost("Dev")
        phones.remove("Dev")
        advance(100)
        guest.room.receive(HOST, old)
        advance(1600)
        assertEquals(0, guest.starts)
        assertFalse(guest.state.scheduled)
    }

    @Test fun delayIsLocalAndCannotChangeDuringACountdown() {
        setup()
        val guest = phones.getValue("Ben")
        guest.room.calibrate(50)
        room.toggle()
        advance(200)
        guest.room.calibrate(100)
        advance(1200)
        assertTrue(host.state.playing)
        assertFalse(guest.state.playing)
        advance(50)
        assertEquals(50, guest.started - host.started)
    }

    @Test fun aFullMultilingualQueueFitsOneFrame() {
        val item = Recording("樂".repeat(60), "音".repeat(40), "1".repeat(64), Long.MAX_VALUE)
        val queue = Signal.Queue(List(MAX_TRACKS) { item }, false, false)
        assertEquals(queue, decodeSignal(queue.packet()))
    }

    @Test fun identityIncludesTheEndOfTheFileAndRejectsTruncation() = runBlocking {
        val bytes = ByteArray(256 * 1024 + 1)
        val original = bytes.inputStream().recordingId()
        assertEquals(bytes.size.toLong(), original.second)
        assertEquals(original, bytes.copyOf().inputStream().recordingId())
        bytes[bytes.lastIndex] = 1
        assertNotEquals(original.first, bytes.inputStream().recordingId().first)
        assertNotEquals(original.first, bytes.inputStream(0, bytes.lastIndex).recordingId().first)
    }
}
