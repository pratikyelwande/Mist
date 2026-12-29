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

internal abstract class SpeakerLink(
    protected val scope: CoroutineScope,
    protected val room: SpeakerRoom,
    protected val name: String,
    protected val failure: (String) -> Unit,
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
        view.update { it.copy(rooms = if (title == null) it.rooms - id else it.rooms + (id to title.take(48))) }
    }

    protected fun request(pair: PairRequest) {
        view.update { it.copy(requests = it.requests + pair) }
    }

    protected fun dismiss(id: String) {
        view.update { state -> state.copy(requests = state.requests.filterNot { it.id == id }) }
    }

    protected fun joined(id: String) {
        if (closed || !peers.add(id)) return
        view.update { it.copy(connected = true, connecting = false, hint = if (host) it.hint else "") }
        room.connected(key(id))
    }

    protected fun lost(id: String) {
        if (closed) return
        dismiss(id)
        if (peers.remove(id)) room.lost(key(id))
        if (!host) failure("Connection ended. Rejoin the room or try another connection.")
    }

    protected fun incoming(id: String, packet: ByteArray) {
        if (closed || id !in peers) return
        try {
            val message = decodeSignal(packet)
            if (!host && message is Signal.Queue && message.online != room.online) {
                failure("Choose the same music mode as the host.")
                return
            }
            room.receive(key(id), message)
        } catch (_: IllegalArgumentException) {
            disconnect(key(id))
        } catch (_: IllegalStateException) {
            disconnect(key(id))
        }
    }
}
