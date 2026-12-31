package com.lastwave.app.data.jam.speaker

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpeakerDiscoveryTest {

    @Test fun beaconRoundTripsAndRejectsInvalidPayloads() {
        val bytes = encodeSpeakerBeacon("Pixel Host", 5050, online = true)
        val decoded = decodeSpeakerBeacon(bytes)
        assertNotNull(decoded)
        assertEquals("Pixel Host", decoded!!.name)
        assertEquals(5050, decoded.port)
        assertTrue(decoded.online)

        assertNull(decodeSpeakerBeacon("{}".encodeToByteArray()))
        assertNull(decodeSpeakerBeacon("""{"v":2,"name":"Bad","port":5050}""".encodeToByteArray()))
        assertNull(decodeSpeakerBeacon("""{"v":1,"name":"Bad","port":0}""".encodeToByteArray()))
        assertNull(decodeSpeakerBeacon("""{"v":1,"name":"","port":5050}""".encodeToByteArray()))
        assertNull(decodeSpeakerBeacon(ByteArray(300) { 'a'.code.toByte() }))
    }

    @Test fun hybridLinkRoutesWifiAndNearbyAndIgnoresUnselectedFailures() {
        val scope = TestScope(UnconfinedTestDispatcher())
        val room = SpeakerRoom(false, "Guest", object : RoomOutput {
            override val position = 0L
            override fun prepare(queue: Signal.Queue, cue: Signal.Cue) = Unit
            override fun play() = Unit
            override fun pause() = Unit
            override fun speed(value: Float) = Unit
            override fun send(id: String, message: Signal) = Unit
            override fun disconnect(id: String) = Unit
        }, { 0L })

        var wifiSink: SpeakerLinkSink? = null
        var nearbySink: SpeakerLinkSink? = null
        var wifiConnected: String? = null
        var nearbyClosed = false
        var failed = false

        val hybrid = HybridSpeakerLink(
            scope = scope,
            room = room,
            name = "Guest",
            failure = { failed = true },
            wifiFactory = { sink, _ ->
                wifiSink = sink
                object : SpeakerLink(scope, room, "Guest", {}, sink) {
                    override fun start() = Unit
                    override fun connect(id: String) { wifiConnected = id }
                    override fun confirm(id: String, accept: Boolean) = Unit
                    override fun send(id: String, packet: ByteArray) = Unit
                    override fun disconnect(id: String) = Unit
                }
            },
            nearbyFactory = { sink, onFail ->
                nearbySink = sink
                object : SpeakerLink(scope, room, "Guest", onFail, sink) {
                    override fun start() { onFail("Play Services missing") }
                    override fun connect(id: String) = Unit
                    override fun confirm(id: String, accept: Boolean) = Unit
                    override fun send(id: String, packet: ByteArray) = Unit
                    override fun disconnect(id: String) = Unit
                    override fun close() { super.close(); nearbyClosed = true }
                }
            },
        )
        hybrid.start()
        assertTrue(!failed)
        wifiSink!!.onFound("udp:192.168.43.1:5050", "Pixel · Online")
        nearbySink!!.onFound("abc", "Moto · Nearby")
        assertEquals(2, hybrid.view.value.rooms.size)

        hybrid.connect("w:udp:192.168.43.1:5050")
        assertEquals("udp:192.168.43.1:5050", wifiConnected)
        // Unselected transport stays alive until pairing succeeds so a failed attempt can fall back.
        assertTrue(!nearbyClosed)
        wifiSink!!.onConnecting(false)
        wifiSink!!.onJoined("udp:192.168.43.1:5050")
        assertTrue(nearbyClosed)
        // Late callbacks from unselected Nearby transport are ignored.
        nearbySink!!.onFound("late", "Ignored")
        assertEquals(2, hybrid.view.value.rooms.size)
        // Connected guest disconnect surfaces a failure and resets state.
        wifiSink!!.onLost("udp:192.168.43.1:5050")
        assertTrue(failed)
        assertTrue(!hybrid.view.value.connected)
    }
}
