package com.lastwave.app.playback.jam.speaker

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Holds the active [SpeakerSession] across screen navigation so the host (or guests)
 * can browse Home, Search, and Playlists to pick new songs without ending the room.
 */
@Singleton
internal class SpeakerModeController @Inject constructor(
    private val factory: Provider<SpeakerSession>,
) {
    private val _session = MutableStateFlow<SpeakerSession?>(null)
    val session: StateFlow<SpeakerSession?> = _session.asStateFlow()

    private val _minimized = MutableStateFlow(false)
    val minimized: StateFlow<Boolean> = _minimized.asStateFlow()

    fun start(host: Boolean, nearby: Boolean, online: Boolean, name: String) {
        if (_session.value != null) {
            _minimized.value = false
            return
        }
        _minimized.value = false
        _session.value = factory.get().also { it.start(host, nearby, online, name) }
    }

    fun minimize() {
        if (_session.value != null) _minimized.value = true
    }

    fun restore() {
        if (_session.value != null) _minimized.value = false
    }

    fun leave() {
        _session.value?.close()
        _session.value = null
        _minimized.value = false
    }
}
