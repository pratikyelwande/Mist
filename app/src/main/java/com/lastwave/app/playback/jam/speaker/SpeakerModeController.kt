package com.lastwave.app.playback.jam.speaker

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/** All entry points share the same room, including while the user browses for songs. */
@Singleton
internal class SpeakerModeController @Inject constructor(
    private val factory: Provider<SpeakerSession>,
) {
    data class State(val session: SpeakerSession? = null, val expanded: Boolean = false)

    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()

    fun open() {
        _state.value = _state.value.copy(expanded = true)
    }

    fun minimize() {
        _state.value = _state.value.copy(expanded = false)
    }

    fun start(host: Boolean, nearby: Boolean, online: Boolean, name: String) {
        val session = _state.value.session ?: factory.get().also { it.start(host, nearby, online, name) }
        _state.value = State(session, expanded = true)
    }

    fun leave(backToSetup: Boolean = false) {
        _state.value.session?.close()
        _state.value = State(expanded = backToSetup)
    }
}
