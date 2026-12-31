package com.lastwave.app.data.jam.speaker

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal data class PairRequest(val id: String, val label: String, val code: String)

internal data class LinkView(
    val rooms: Map<String, String> = emptyMap(),
    val requests: List<PairRequest> = emptyList(),
    val hint: String = "",
    val connecting: Boolean = false,
    val connected: Boolean = false,
)

/** Optional routing sink used when [HybridSpeakerLink] aggregates Wi-Fi/hotspot and Nearby. */
internal interface SpeakerLinkSink {
    fun onFound(id: String, title: String?)
    fun onRequest(pair: PairRequest)
    fun onDismiss(id: String)
    fun onJoined(id: String)
    fun onLost(id: String)
    fun onIncoming(id: String, packet: ByteArray)
    fun onHint(text: String)
    fun onConnecting(active: Boolean)
}

internal abstract class SpeakerLink(
    protected val scope: CoroutineScope,
    protected val room: SpeakerRoom,
    protected val name: String,
    protected val failure: (String) -> Unit,
    private val sink: SpeakerLinkSink? = null,
) {
    val view = MutableStateFlow(LinkView())
    protected val host get() = room.host
    protected val peers = mutableSetOf<String>()
    @Volatile protected var closed = false
    protected fun key(id: String) = if (host) id else HOST

    abstract fun start()
    abstract fun connect(id: String)
    abstract fun confirm(id: String, accept: Boolean)
    abstract fun send(id: String, packet: ByteArray)
    abstract fun disconnect(id: String)
    open fun close() { closed = true }

    protected fun found(id: String, title: String?) {
        if (sink != null) return sink.onFound(id, title)
        view.update { it.copy(rooms = if (title == null) it.rooms - id else it.rooms + (id to title.take(64))) }
    }

    protected fun request(pair: PairRequest) {
        if (sink != null) return sink.onRequest(pair)
        view.update { it.copy(requests = it.requests + pair) }
    }

    protected fun dismiss(id: String) {
        if (sink != null) return sink.onDismiss(id)
        view.update { state -> state.copy(requests = state.requests.filterNot { it.id == id }) }
    }

    protected fun hint(text: String) {
        if (sink != null) return sink.onHint(text)
        view.update { it.copy(hint = text) }
    }

    protected fun setConnecting(active: Boolean) {
        if (sink != null) return sink.onConnecting(active)
        view.update { it.copy(connecting = active) }
    }

    protected fun joined(id: String) {
        if (closed || !peers.add(id)) return
        if (sink != null) return sink.onJoined(id)
        view.update { it.copy(connected = true, connecting = false, hint = if (host) it.hint else "") }
        room.connected(key(id))
    }

    protected fun lost(id: String) {
        if (closed) return
        if (sink != null) {
            peers.remove(id)
            return sink.onLost(id)
        }
        dismiss(id)
        if (peers.remove(id)) room.lost(key(id))
        if (!host) failure("Connection ended. Rejoin the room or try another connection.")
    }

    protected fun incoming(id: String, packet: ByteArray) {
        if (closed || id !in peers) return
        if (sink != null) return sink.onIncoming(id, packet)
        try {
            val message = decodeSignal(packet)
            // Guest automatically adopts the host's music mode (Offline Party vs Online) on first Queue.
            room.receive(key(id), message)
        } catch (_: IllegalArgumentException) {
            disconnect(id)
        } catch (_: IllegalStateException) {
            disconnect(id)
        }
    }
}
