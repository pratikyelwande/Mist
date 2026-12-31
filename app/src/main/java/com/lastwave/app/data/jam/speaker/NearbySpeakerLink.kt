package com.lastwave.app.data.jam.speaker

import android.Manifest.permission
import android.content.Context
import android.os.Build
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.update

internal fun speakerPermissions(nearby: Boolean) = buildList {
    if (Build.VERSION.SDK_INT >= 37) add(permission.ACCESS_LOCAL_NETWORK)
    if (nearby) {
        if (Build.VERSION.SDK_INT < 33) {
            add(permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 29) add(permission.ACCESS_FINE_LOCATION)
        } else add(permission.NEARBY_WIFI_DEVICES)
        if (Build.VERSION.SDK_INT >= 31) {
            add(permission.BLUETOOTH_ADVERTISE)
            add(permission.BLUETOOTH_CONNECT)
            add(permission.BLUETOOTH_SCAN)
        }
    }
}.toTypedArray()

internal class NearbySpeakerLink(
    context: Context,
    scope: CoroutineScope,
    room: SpeakerRoom,
    name: String,
    failure: (String) -> Unit,
    sink: SpeakerLinkSink? = null,
) : SpeakerLink(scope, room, name, failure, sink) {
    private val client = Nearby.getConnectionsClient(context)
    private val service = "${context.packageName}.mist.speaker.v1"
    private val connecting = mutableSetOf<String>()
    private var endpoint: String? = null

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) = found(id, "${info.endpointName} · Nearby")
        override fun onEndpointLost(id: String) = found(id, null)
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, payload: Payload) {
            if (payload.type == Payload.Type.BYTES) payload.asBytes()?.let { incoming(id, it) }
        }
        override fun onPayloadTransferUpdate(id: String, update: PayloadTransferUpdate) {
            if (update.status == PayloadTransferUpdate.Status.FAILURE) disconnect(key(id))
        }
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            if (closed) return
            if ((!host && id != endpoint) || connecting.size + peers.size >= PHONES - 1 ||
                info.authenticationDigits.isNullOrBlank()) {
                client.rejectConnection(id)
                return
            }
            connecting.add(id)
            request(PairRequest(id, info.endpointName.take(48), info.authenticationDigits))
        }

        override fun onConnectionResult(id: String, result: ConnectionResolution) {
            if (closed || !connecting.remove(id)) return
            dismiss(id)
            if (result.status.isSuccess) joined(id) else lost(id)
        }

        override fun onDisconnected(id: String) {
            connecting.remove(id)
            lost(id)
        }
    }

    override fun start() {
        val task = if (host) {
            client.startAdvertising(name, service, lifecycle, AdvertisingOptions.Builder().setStrategy(Strategy.P2P_STAR).build())
        } else {
            client.startDiscovery(service, discovery, DiscoveryOptions.Builder().setStrategy(Strategy.P2P_STAR).build())
        }
        task.addOnFailureListener {
            if (!closed) failure("Nearby unavailable. Check Play services and wireless permissions, or use Wi-Fi.")
        }
    }

    override fun connect(id: String) {
        if (endpoint != null) return
        endpoint = id
        setConnecting(true)
        client.stopDiscovery()
        client.requestConnection(name, id, lifecycle).addOnFailureListener {
            endpoint = null
            setConnecting(false)
            lost(id)
        }
    }

    override fun confirm(id: String, accept: Boolean) {
        dismiss(id)
        if (accept) client.acceptConnection(id, payloads).addOnFailureListener { disconnect(key(id)) }
        else {
            client.rejectConnection(id)
            connecting.remove(id)
            lost(id)
        }
    }

    override fun send(id: String, packet: ByteArray) {
        val target = if (host) id else endpoint ?: return
        if (target in peers) client.sendPayload(target, Payload.fromBytes(packet)).addOnFailureListener {
            if (!closed && target in peers) disconnect(id)
        }
    }

    override fun disconnect(id: String) {
        val target = if (host) id else endpoint ?: return
        connecting.remove(target)
        client.disconnectFromEndpoint(target)
        lost(target)
    }

    override fun close() {
        super.close()
        client.stopDiscovery()
        client.stopAdvertising()
        client.stopAllEndpoints()
    }
}
