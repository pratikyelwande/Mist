@file:Suppress("DEPRECATION")

package com.lastwave.app.data.jam.speaker

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.update
import okhttp3.tls.HeldCertificate
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

internal class WifiSpeakerLink(
    context: Context, scope: CoroutineScope, room: SpeakerRoom, name: String, failure: (String) -> Unit,
) : SpeakerLink(scope, room, name, failure) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val networks = context.getSystemService(ConnectivityManager::class.java)
    private val type = "_mistjam1._tcp."
    private val services = mutableMapOf<String, NsdServiceInfo>()
    private val identity by lazy { HeldCertificate.Builder().commonName("Speaker Mode").build() }
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val offers = mutableMapOf<String, CompletableDeferred<Boolean>>()
    private val channels = mutableMapOf<String, Pair<Socket, Channel<ByteArray>>>()
    @Volatile private var server: ServerSocket? = null
    private var nextId = 0

    private val registration = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) = Unit
        override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) = manualOnly()
        override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
    }

    private val discovery = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, code: Int) = manualOnly()
        override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        override fun onServiceFound(info: NsdServiceInfo) {
            scope.launch {
                services[info.serviceName] = info
                found(info.serviceName, info.serviceName)
            }
        }
        override fun onServiceLost(info: NsdServiceInfo) {
            scope.launch {
                services.remove(info.serviceName)
                found(info.serviceName, null)
            }
        }
    }

    private fun manualOnly() {
        view.update { it.copy(hint = "Discovery unavailable. Use the host address. " + it.hint) }
    }

    override fun start() {
        if (!host) {
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, discovery) }.onFailure { manualOnly() }
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                ServerSocket(0).use { listener ->
                    server = listener
                    if (closed) return@launch
                    val addresses = NetworkInterface.getNetworkInterfaces().toList()
                        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
                    view.update { it.copy(hint = addresses.joinToString("  ·  ") { ip -> "${ip.hostAddress}:${listener.localPort}" }) }
                    val info = NsdServiceInfo().apply {
                        serviceName = "Mist · " + name.take(12)
                        serviceType = type
                        port = listener.localPort
                    }
                    withContext(Dispatchers.Main.immediate) {
                        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration) }.onFailure { manualOnly() }
                    }
                    while (isActive) {
                        val socket = listener.accept()
                        if (sockets.size >= PHONES - 1 || closed) socket.close()
                        else attach(socket, "guest-${++nextId}", null)
                    }
                }
            } catch (_: Exception) {
                if (!closed) scope.launch { failure("Could not host on this network. Try Nearby.") }
            }
        }
    }

    override fun connect(id: String) {
        if (view.value.connecting) return
        view.update { it.copy(connecting = true) }
        val info = services[id]
        if (info == null) {
            val address = id.substringBefore(':')
            val port = id.substringAfter(':', "").toIntOrNull()
            if (port == null || port !in 1..65535 || !address.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))) {
                failure("Enter the host’s Wi-Fi address and port.")
                return
            }
            scope.launch(Dispatchers.IO) {
                runCatching { InetAddress.getByName(address) }.onSuccess { dial(it, port) }
                    .onFailure { scope.launch { unreachable() } }
            }
        } else {
            runCatching {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) = dial(resolved.host, resolved.port)
                    override fun onResolveFailed(info: NsdServiceInfo, code: Int) { scope.launch { unreachable() } }
                })
            }.onFailure { unreachable() }
        }
    }

    private fun unreachable() = failure("Host unreachable. Try the host address, a phone hotspot or Nearby.")

    private fun dial(ip: InetAddress?, port: Int) {
        if (closed) return
        if (ip == null || !(ip.isSiteLocalAddress || ip.isLinkLocalAddress) || port !in 1..65535) {
            scope.launch { unreachable() }
        } else attach(Socket(), HOST, InetSocketAddress(ip, port))
    }

    private fun attach(socket: Socket, id: String, destination: InetSocketAddress?) {
        sockets.add(socket)
        if (closed) {
            sockets.remove(socket)
            socket.close()
            return
        }
        scope.launch(Dispatchers.IO) {
            val outgoing = Channel<ByteArray>(32)
            try {
                socket.use {
                    if (destination != null) {
                        // Mobile data can remain the default route on an offline hotspot.
                        networks.allNetworks.firstOrNull {
                            networks.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                        }?.bindSocket(socket)
                        socket.connect(destination, 5000)
                    }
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
        runCatching { if (host) nsd.unregisterService(registration) else nsd.stopServiceDiscovery(discovery) }
        runCatching { server?.close() }
        sockets.forEach { runCatching { it.close() } }
    }
}
