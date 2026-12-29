package com.lastwave.app.ui.settings

import android.app.PendingIntent
import android.content.Intent
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lastwave.app.R
import com.lastwave.app.data.feed.FeedRepository
import com.lastwave.app.data.generate.TasteProfileProvider
import com.lastwave.app.data.local.SessionPreferences
import com.lastwave.app.data.ytmusic.DeviceAccess
import com.lastwave.app.data.ytmusic.DeviceChannel
import com.lastwave.app.data.ytmusic.DeviceSession
import com.lastwave.app.data.ytmusic.DeviceYouTubeSignIn
import com.lastwave.app.data.ytmusic.YtMusicPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class YouTubeLoginUiState(
    val verifying: Boolean = false,
    val consent: PendingIntent? = null,
    val channels: List<DeviceChannel> = emptyList(),
    val error: Int? = null,
    val done: Boolean = false,
    val cancelled: Boolean = false,
)

@HiltViewModel
class YouTubeLoginViewModel @Inject internal constructor(
    private val saved: SavedStateHandle,
    private val signIn: DeviceYouTubeSignIn,
    private val preferences: YtMusicPreferences,
    private val sessionPreferences: SessionPreferences,
    private val tasteProfileProvider: TasteProfileProvider,
    private val feedRepository: FeedRepository,
) : ViewModel() {
    private val state = MutableStateFlow(YouTubeLoginUiState())
    internal val uiState = state.asStateFlow()

    fun unavailable() {
        state.value = YouTubeLoginUiState(error = R.string.yt_google_unavailable)
    }

    fun authorize(account: String, result: Intent? = null) {
        if (state.value.verifying) return
        saved["googleAccount"] = account
        state.value = YouTubeLoginUiState(verifying = true)
        viewModelScope.launch {
            state.value = when (val access = signIn.authorize(account, result)) {
                is DeviceAccess.Consent -> YouTubeLoginUiState(consent = access.intent)
                is DeviceAccess.Verified -> YouTubeLoginUiState(channels = access.channels)
                is DeviceAccess.Error -> YouTubeLoginUiState(error = access.message)
                DeviceAccess.Cancelled -> YouTubeLoginUiState(cancelled = true)
            }
        }
    }

    fun consentLaunched() {
        state.value = YouTubeLoginUiState()
    }

    fun consentResult(data: Intent) {
        val account = saved.get<String>("googleAccount") ?: return unavailable()
        authorize(account, data)
    }

    fun connect(channel: DeviceChannel) {
        if (channel !in state.value.channels) return
        val account = saved.get<String>("googleAccount") ?: return unavailable()
        state.value = YouTubeLoginUiState(verifying = true)
        viewModelScope.launch {
            try {
                preferences.connectDevice(DeviceSession(account, channel))
                feedRepository.clearAccountCache()
                tasteProfileProvider.invalidate()
                sessionPreferences.exitGuestMode()
                state.value = YouTubeLoginUiState(done = true)
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                state.value = YouTubeLoginUiState(error = R.string.yt_save_error)
            }
        }
    }
}
