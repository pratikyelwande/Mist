@file:Suppress("DEPRECATION")

package com.lastwave.app.data.jam.speaker

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.tls.HeldCertificate
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

internal const val SPEAKER_BEACON_PORT = 45877
private const val BEACON_MAX_BYTES = 256
private const val BEACON_INTERVAL_MS = 1_000L
private const val BEACON_EXPIRE_MS = 4_500L

@Serializable
internal data class SpeakerBeacon(
    val v: Int = 1,
    val name: String,
    val port: Int,
    val online: Boolean = false,
)

internal fun encodeSpeakerBeacon(name: String, port: Int, online: Boolean): ByteArray {
    require(port in 1..65535 && name.isNotBlank())
    return Json.encodeToString(SpeakerBeacon(v = 1, name = name.take(24), port = port, online = online))
        .encodeToByteArray()
        .also { require(it.size <= BEACON_MAX_BYTES) }
}

internal fun decodeSpeakerBeacon(bytes: ByteArray, length: Int = bytes.size): SpeakerBeacon? {
    if (length !in 1..BEACON_MAX_BYTES) return null
    return runCatching {
        val parsed = Json.decodeFromString<SpeakerBeacon>(bytes.decodeToString(0, length))
        parsed.takeIf { it.v == 1 && it.name.isNotBlank() && it.name.length <= 24 && it.port in 1..65535 }
    }.getOrNull()
}

/** Returns site-local/link-local IPv4 broadcast targets across Wi-Fi client and hotspot AP interfaces. */
internal fun lanBroadcastTargets(): List<InetAddress> {
    val targets = LinkedHashSet<InetAddress>()
    runCatching {
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
        for (iface in ifaces) {
            if (!iface.isUp || iface.isLoopback) continue
            for (addr in iface.interfaceAddresses) {
                val ip = addr.address
                val bcast = addr.broadcast
                if (ip is Inet4Address && bcast is Inet4Address && !bcast.isLoopbackAddress) {
                    targets.add(bcast)
                }
            }
        }
    }
    runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
    return targets.toList()
}

internal fun localSiteIpv4Addresses(): List<String> = runCatching {
    val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching emptyList()
    ifaces.toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .filter { it.isSiteLocalAddress || it.isLinkLocalAddress }
        .mapNotNull { it.hostAddress }
        .distinct()
}.getOrDefault(emptyList())

internal class WifiSpeakerLink(
    context: Context,
    scope: CoroutineScope,
    room: SpeakerRoom,
    name: String,
    failure: (String) -> Unit,
    sink: SpeakerLinkSink? = null,
) : SpeakerLink(scope, room, name, failure, sink) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val networks = context.getSystemService(ConnectivityManager::class.java)
    private val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
    private val multicastLock = runCatching {
        wifiManager?.createMulticastLock("mist_speaker")?.apply { setReferenceCounted(false) }
    }.getOrNull()
    private val type = "_mistjam1._tcp."
    private val services = mutableMapOf<String, NsdServiceInfo>()
    private val beaconLastSeen = ConcurrentHashMap<String, Long>()
    private val identity by lazy { HeldCertificate.Builder().commonName("Speaker Mode").build() }
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val offers = mutableMapOf<String, CompletableDeferred<Boolean>>()
    private val channels = mutableMapOf<String, Pair<Socket, Channel<ByteArray>>>()
    @Volatile private var server: ServerSocket? = null
    @Volatile private var beaconSocket: DatagramSocket? = null
    @Volatile private var connectingNow = false
    private var nextId = 0

    private val registration = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) = Unit
        override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) = Unit
        override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
    }

    private val discovery = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
        override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        override fun onServiceFound(info: NsdServiceInfo) {
            scope.launch {
                services[info.serviceName] = info
                found(info.serviceName, "${info.serviceName} · Wi-Fi")
            }
        }
        override fun onServiceLost(info: NsdServiceInfo) {
            scope.launch {
                services.remove(info.serviceName)
                found(info.serviceName, null)
            }
        }
    }

    override fun start() {
        runCatching { multicastLock?.acquire() }
        if (!host) {
            runCatching { nsd?.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, discovery) }
            startBeaconListener()
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                ServerSocket(0).use { listener ->
                    server = listener
                    if (closed) return@launch
                    val port = listener.localPort
                    val addresses = localSiteIpv4Addresses()
                    hint(addresses.joinToString("  ·  ") { ip -> "$ip:$port" })
                    val info = NsdServiceInfo().apply {
                        serviceName = "Mist · " + name.take(12)
                        serviceType = type
                        this.port = port
                    }
                    withContext(Dispatchers.Main.immediate) {
                        runCatching { nsd?.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration) }
                    }
                    launch(Dispatchers.IO) { broadcastBeacons(port) }
                    while (isActive) {
                        val socket = listener.accept()
                        if (sockets.size >= PHONES - 1 || closed) socket.close()
                        else attach(socket, "guest-${++nextId}", null)
                    }
                }
            } catch (_: Exception) {
                if (!closed) scope.launch { failure("Could not host on this network.") }
            }
        }
    }

    private fun wifiNetwork() = networks?.allNetworks?.firstOrNull {
        networks.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    /** UDP broadcast reaches both router clients and phone hotspot peers regardless of who owns the hotspot. */
    private suspend fun broadcastBeacons(tcpPort: Int) {
        val payload = encodeSpeakerBeacon(name, tcpPort, room.online)
        runCatching {
            DatagramSocket().use { udp ->
                udp.broadcast = true
                while (currentCoroutineContext().isActive && !closed) {
                    val targets = lanBroadcastTargets()
                    for (target in targets) {
                        runCatching { udp.send(DatagramPacket(payload, payload.size, target, SPEAKER_BEACON_PORT)) }
                    }
                    // On an offline hotspot with mobile data active, also send explicitly on TRANSPORT_WIFI.
                    val wifiNet = wifiNetwork()
                    if (wifiNet != null) {
                        runCatching {
                            DatagramSocket().use { wifiUdp ->
                                wifiUdp.broadcast = true
                                wifiNet.bindSocket(wifiUdp)
                                for (target in targets) {
                                    runCatching { wifiUdp.send(DatagramPacket(payload, payload.size, target, SPEAKER_BEACON_PORT)) }
                                }
                            }
                        }
                    }
                    delay(BEACON_INTERVAL_MS)
                }
            }
        }
    }

    private fun startBeaconListener() {
        scope.launch(Dispatchers.IO) {
            try {
                val udp = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 1_000
                    bind(InetSocketAddress(SPEAKER_BEACON_PORT))
                }
                beaconSocket = udp
                udp.use { socket ->
                    val buf = ByteArray(BEACON_MAX_BYTES)
                    while (currentCoroutineContext().isActive && !closed) {
                        val now = System.currentTimeMillis()
                        val expired = beaconLastSeen.entries.filter { now - it.value > BEACON_EXPIRE_MS }.map { it.key }
                        for (id in expired) {
                            beaconLastSeen.remove(id)
                            scope.launch { found(id, null) }
                        }
                        try {
                            val packet = DatagramPacket(buf, buf.size)
                            socket.receive(packet)
                            val sender = packet.address
                            if (!(sender.isSiteLocalAddress || sender.isLinkLocalAddress)) continue
                            val beacon = decodeSpeakerBeacon(packet.data, packet.length) ?: continue
                            val ip = sender.hostAddress ?: continue
                            val id = "udp:$ip:${beacon.port}"
                            val mode = if (beacon.online) "Online" else "Offline"
                            beaconLastSeen[id] = now
                            scope.launch { found(id, "${beacon.name} · $mode · Hotspot/Wi-Fi ($ip)") }
                        } catch (_: SocketTimeoutException) {
                            // Periodic expiry sweep above handles lost hosts.
                        }
                    }
                }
            } catch (_: Exception) {
                // mDNS and manual IP remain available even if UDP port is already bound.
            }
        }
    }

    override fun connect(id: String) {
        if (connectingNow) return
        connectingNow = true
        setConnecting(true)
        val clean = id.removePrefix("udp:")
        val info = services[id]
        if (info == null) {
            val address = clean.substringBefore(':')
            val port = clean.substringAfter(':', "").toIntOrNull()
            if (port == null || port !in 1..65535 || !address.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))) {
                unreachable("Enter the host address and port (example: 192.168.43.1:5050).")
                return
            }
            scope.launch(Dispatchers.IO) {
                runCatching { InetAddress.getByName(address) }.onSuccess { dial(it, port) }
                    .onFailure { scope.launch { unreachable() } }
            }
        } else {
            runCatching {
                nsd?.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) = dial(resolved.host, resolved.port)
                    override fun onResolveFailed(info: NsdServiceInfo, code: Int) { scope.launch { unreachable() } }
                }) ?: scope.launch { unreachable() }
            }.onFailure { unreachable() }
        }
    }

    private fun unreachable(message: String = "Host unreachable. Confirm both phones share Wi-Fi or a hotspot, then tap Connect again.") {
        connectingNow = false
        setConnecting(false)
        hint(message)
    }

    private fun dial(ip: InetAddress?, port: Int) {
        if (closed) return
        if (ip == null || !(ip.isSiteLocalAddress || ip.isLinkLocalAddress) || port !in 1..65535) {
            scope.launch { unreachable() }
        } else attach(Socket(), HOST, InetSocketAddress(ip, port))
    }

    private fun connectSocket(destination: InetSocketAddress): Socket {
        // Mobile data can remain the default route when joining an offline hotspot, so try Wi-Fi first;
        // when the hotspot OWNER joins a client's room, no TRANSPORT_WIFI network exists, so fall back unbound.
        val wifiNet = wifiNetwork()
        if (wifiNet != null) {
            val bound = Socket()
            val ok = runCatching {
                wifiNet.bindSocket(bound)
                bound.connect(destination, 3000)
                true
            }.getOrDefault(false)
            if (ok) return bound
            runCatching { bound.close() }
        }
        return Socket().also { it.connect(destination, 4000) }
    }

    private fun attach(initialSocket: Socket, id: String, destination: InetSocketAddress?) {
        scope.launch(Dispatchers.IO) {
            val socket = try {
                if (destination != null) {
                    runCatching { initialSocket.close() }
                    connectSocket(destination)
                } else initialSocket
            } catch (_: Exception) {
                runCatching { initialSocket.close() }
                if (!closed && !host) scope.launch { unreachable() }
                return@launch
            }
            sockets.add(socket)
            if (closed) {
                sockets.remove(socket)
                runCatching { socket.close() }
                return@launch
            }
            val outgoing = Channel<ByteArray>(32)
            try {
                socket.use {
                    val (secure, code) = socket.pair(host, identity)
                    secure.use {
                        val input = DataInputStream(secure.inputStream)
                        val output = DataOutputStream(secure.outputStream)
                        secure.soTimeout = 45_000
                        val accepted = withContext(Dispatchers.Main.immediate) {
                            val decision = CompletableDeferred<Boolean>()
                            offers[id] = decision
                            request(PairRequest(id, socket.inetAddress.hostAddress.orEmpty(), code))
                            withTimeoutOrNull(45_000) { decision.await() } == true
                        }
                        if (!accepted) return@launch
                        output.writeBoolean(true)
                        output.flush()
                        if (!input.readBoolean()) return@launch
                        secure.soTimeout = 6000
                        withContext(Dispatchers.Main.immediate) {
                            channels[id] = socket to outgoing
                            connectingNow = false
                            if (!host) {
                                runCatching { nsd?.stopServiceDiscovery(discovery) }
                                runCatching { beaconSocket?.close() }
                                runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
                            }
                            joined(id)
                        }
                        launch {
                            try {
                                for (packet in outgoing) output.frame(packet)
                            } catch (_: Exception) {
                                socket.close()
                            }
                        }
                        while (isActive) {
                            val packet = input.frame()
                            withContext(Dispatchers.Main.immediate) { incoming(id, packet) }
                        }
                    }
                }
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
            } finally {
                outgoing.close()
                sockets.remove(socket)
                scope.launch {
                    offers.remove(id)
                    channels.remove(id)
                    if (!host && id !in peers) unreachable() else lost(id)
                }
            }
        }
    }

    override fun confirm(id: String, accept: Boolean) {
        dismiss(id)
        offers.remove(id)?.complete(accept)
    }

    override fun send(id: String, packet: ByteArray) {
        if (channels[id]?.second?.trySend(packet)?.isFailure == true) scope.launch {
            yield()
            disconnect(id)
        }
    }

    override fun disconnect(id: String) {
        channels.remove(id)?.let { (socket, outgoing) ->
            outgoing.close()
            runCatching { socket.close() }
        }
        lost(id)
    }

    override fun close() {
        super.close()
        runCatching { if (host) nsd?.unregisterService(registration) else nsd?.stopServiceDiscovery(discovery) }
        runCatching { beaconSocket?.close() }
        runCatching { server?.close() }
        runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
        sockets.forEach { runCatching { it.close() } }
    }
}
