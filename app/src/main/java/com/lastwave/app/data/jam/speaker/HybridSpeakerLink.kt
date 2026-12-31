package com.lastwave.app.data.jam.speaker

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.update

/**
 * Runs Wi-Fi/hotspot (mDNS + UDP beacon + manual IP) and Google Nearby together so neither the
 * host nor the guest has to guess which wireless transport works on the current network.
 *
 * Host accepts guests over either transport simultaneously. Guest scans both transports and, on
 * Connect, binds exclusively to the selected room's transport while silencing the other.
 */
internal class HybridSpeakerLink(
    scope: CoroutineScope,
    room: SpeakerRoom,
    name: String,
    failure: (String) -> Unit,
    wifiFactory: (SpeakerLinkSink, (String) -> Unit) -> SpeakerLink,
    nearbyFactory: ((SpeakerLinkSink, (String) -> Unit) -> SpeakerLink)?,
) : SpeakerLink(scope, room, name, failure) {

    constructor(
        context: Context,
        scope: CoroutineScope,
        room: SpeakerRoom,
        name: String,
        failure: (String) -> Unit,
        enableNearby: Boolean,
    ) : this(
        scope = scope,
        room = room,
        name = name,
        failure = failure,
        wifiFactory = { sink, onFail -> WifiSpeakerLink(context, scope, room, name, onFail, sink) },
        nearbyFactory = if (enableNearby) {
            { sink, onFail -> NearbySpeakerLink(context, scope, room, name, onFail, sink) }
        } else null,
    )

    private var wifiHint = ""
    private var nearbyHint = ""
    @Volatile private var chosenGuestPrefix: String? = null

    private fun mergeHint() {
        val text = listOf(wifiHint, nearbyHint).filter { it.isNotBlank() }.joinToString("  ·  ")
        view.update { it.copy(hint = text) }
    }

    private fun isIgnoredForGuest(prefix: String): Boolean =
        !host && chosenGuestPrefix != null && chosenGuestPrefix != prefix

    private fun sinkFor(prefix: String, isWifi: Boolean) = object : SpeakerLinkSink {
        override fun onFound(id: String, title: String?) {
            if (isIgnoredForGuest(prefix)) return
            found("$prefix$id", title)
        }
        override fun onRequest(pair: PairRequest) {
            if (isIgnoredForGuest(prefix)) return
            request(pair.copy(id = "$prefix${pair.id}"))
        }
        override fun onDismiss(id: String) {
            if (isIgnoredForGuest(prefix)) return
            dismiss("$prefix$id")
        }
        override fun onJoined(id: String) {
            if (isIgnoredForGuest(prefix)) return
            if (!host) {
                chosenGuestPrefix = prefix
                // Only tear down the unselected transport once the chosen one has paired.
                if (prefix == WIFI_PREFIX) runCatching { nearby?.close() } else runCatching { wifi.close() }
            }
            joined("$prefix$id")
        }
        override fun onLost(id: String) {
            if (isIgnoredForGuest(prefix)) return
            val full = "$prefix$id"
            dismiss(full)
            val wasPeer = peers.remove(full)
            if (wasPeer) room.lost(key(full))
            if (!host && chosenGuestPrefix == prefix) {
                chosenGuestPrefix = null
                view.update { it.copy(connected = false, connecting = false) }
            }
            if (!host && wasPeer) failure("Connection ended. Rejoin the room or try another connection.")
        }
        override fun onIncoming(id: String, packet: ByteArray) {
            if (isIgnoredForGuest(prefix)) return
            incoming("$prefix$id", packet)
        }
        override fun onHint(text: String) {
            if (isWifi) wifiHint = text else nearbyHint = text
            mergeHint()
        }
        override fun onConnecting(active: Boolean) {
            if (isIgnoredForGuest(prefix)) return
            if (!host && !active && peers.isEmpty()) chosenGuestPrefix = null
            view.update { it.copy(connecting = active) }
        }
    }

    private val wifi: SpeakerLink = wifiFactory(sinkFor(WIFI_PREFIX, true)) { msg ->
        wifiHint = msg
        mergeHint()
    }
    private val nearby: SpeakerLink? = nearbyFactory?.invoke(sinkFor(NEARBY_PREFIX, false)) { msg ->
        // Nearby is opportunistic: if Play Services or permissions are missing, keep Wi-Fi/hotspot running.
        nearbyHint = if (host) "Nearby off" else ""
        mergeHint()
    }

    override fun start() {
        wifi.start()
        nearby?.start()
    }

    override fun connect(id: String) {
        if (id.startsWith(NEARBY_PREFIX) && nearby != null) {
            chosenGuestPrefix = NEARBY_PREFIX
            nearby.connect(id.removePrefix(NEARBY_PREFIX))
        } else {
            chosenGuestPrefix = WIFI_PREFIX
            wifi.connect(id.removePrefix(WIFI_PREFIX))
        }
    }

    override fun confirm(id: String, accept: Boolean) {
        when {
            id.startsWith(NEARBY_PREFIX) -> nearby?.confirm(id.removePrefix(NEARBY_PREFIX), accept)
            id.startsWith(WIFI_PREFIX) -> wifi.confirm(id.removePrefix(WIFI_PREFIX), accept)
        }
    }

    override fun send(id: String, packet: ByteArray) {
        when {
            id.startsWith(NEARBY_PREFIX) -> nearby?.send(id.removePrefix(NEARBY_PREFIX), packet)
            id.startsWith(WIFI_PREFIX) -> wifi.send(id.removePrefix(WIFI_PREFIX), packet)
        }
    }

    override fun disconnect(id: String) {
        when {
            id.startsWith(NEARBY_PREFIX) -> nearby?.disconnect(id.removePrefix(NEARBY_PREFIX))
            id.startsWith(WIFI_PREFIX) -> wifi.disconnect(id.removePrefix(WIFI_PREFIX))
        }
    }

    override fun close() {
        super.close()
        runCatching { wifi.close() }
        runCatching { nearby?.close() }
    }

    companion object {
        const val WIFI_PREFIX = "w:"
        const val NEARBY_PREFIX = "n:"
    }
}
