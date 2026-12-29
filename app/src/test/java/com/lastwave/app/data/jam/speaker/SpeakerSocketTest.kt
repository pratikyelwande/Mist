package com.lastwave.app.data.jam.speaker

import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SpeakerSocketTest {
    @Test fun fourGuestsCompareIndependentCodesAndExchangeBoundedPackets() {
        val host = HeldCertificate.Builder().commonName("Speaker Mode").build()
        val pool = Executors.newFixedThreadPool(8)
        try {
            ServerSocket(0, 4, InetAddress.getLoopbackAddress()).use { server ->
                server.soTimeout = 8000
                val hosts = List(4) {
                    pool.submit<String> {
                        server.accept().use { socket ->
                            val (tls, code) = socket.pair(true, host)
                            tls.use {
                                val packet = DataInputStream(tls.inputStream).frame()
                                DataOutputStream(tls.outputStream).frame(packet)
                            }
                            code
                        }
                    }
                }
                val guests = List(4) { index ->
                    pool.submit<String> {
                        Socket(server.inetAddress, server.localPort).use { socket ->
                            val identity = HeldCertificate.Builder().commonName("Speaker Mode").build()
                            val (tls, code) = socket.pair(false, identity)
                            tls.use {
                                val message = Signal.Hello("Phone $index")
                                DataOutputStream(tls.outputStream).frame(message.packet())
                                assertEquals(message, decodeSignal(DataInputStream(tls.inputStream).frame()))
                            }
                            code
                        }
                    }
                }
                val codes = guests.map { it.get(12, TimeUnit.SECONDS) }.toSet()
                assertEquals(4, codes.size)
                assertEquals(codes, hosts.map { it.get(12, TimeUnit.SECONDS) }.toSet())
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun rejectsOversizedFramesBeforeAllocatingPayload() {
        val input = DataInputStream(byteArrayOf(127, -1, -1, -1).inputStream())
        assertThrows(IllegalArgumentException::class.java) { input.frame() }
    }
}
