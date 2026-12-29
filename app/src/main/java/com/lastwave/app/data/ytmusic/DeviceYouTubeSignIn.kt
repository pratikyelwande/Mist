package com.lastwave.app.data.ytmusic

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.lastwave.app.R
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
data class DeviceChannel(val id: String, val title: String, val handle: String?, val photoUrl: String?)

@Serializable
data class DeviceSession(val account: String, val channel: DeviceChannel, val reconnect: Boolean = false)

internal sealed interface DeviceAccess {
    data class Consent(val intent: PendingIntent) : DeviceAccess
    data class Verified(val channels: List<DeviceChannel>) : DeviceAccess
    data class Error(@StringRes val message: Int, val reconnect: Boolean = false) : DeviceAccess
    data object Cancelled : DeviceAccess
}

private const val YOUTUBE_READ = "https://www.googleapis.com/auth/youtube.readonly"

@Singleton
internal class DeviceYouTubeSignIn @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: YouTubeChannels,
    private val preferences: YtMusicPreferences,
) {
    private val client by lazy { Identity.getAuthorizationClient(context) }

    suspend fun authorize(account: String, result: Intent? = null): DeviceAccess {
        if (account.isBlank()) return DeviceAccess.Cancelled
        return try {
            val request = AuthorizationRequest.builder()
                .setAccount(Account(account, "com.google"))
                .setRequestedScopes(listOf(Scope(YOUTUBE_READ)))
                .build()
            var grant = if (result == null) client.authorize(request).await()
                else client.getAuthorizationResultFromIntent(result)
            // A cached token can be revoked before its normal expiry. Refresh it just once.
            for (attempt in 0..1) {
                grant.pendingIntent?.let { return DeviceAccess.Consent(it) }
                val token = grant.accessToken
                if (token.isNullOrBlank() || YOUTUBE_READ !in grant.grantedScopes) {
                    return DeviceAccess.Error(R.string.yt_access_required, reconnect = true)
                }
                val channels = api.fetch(token)
                if (channels != null) return channels
                client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
                if (attempt == 0) grant = client.authorize(request).await()
            }
            DeviceAccess.Error(R.string.yt_access_required, reconnect = true)
        } catch (e: ApiException) {
            when (e.statusCode) {
                CommonStatusCodes.CANCELED -> DeviceAccess.Cancelled
                CommonStatusCodes.DEVELOPER_ERROR -> DeviceAccess.Error(R.string.yt_oauth_setup)
                CommonStatusCodes.SIGN_IN_REQUIRED, CommonStatusCodes.INVALID_ACCOUNT,
                CommonStatusCodes.RESOLUTION_REQUIRED -> DeviceAccess.Error(R.string.yt_access_required, reconnect = true)
                CommonStatusCodes.NETWORK_ERROR -> DeviceAccess.Error(R.string.yt_network_error)
                else -> DeviceAccess.Error(R.string.yt_google_unavailable)
            }
        } catch (_: IOException) {
            DeviceAccess.Error(R.string.yt_network_error)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            DeviceAccess.Error(R.string.yt_google_unavailable)
        }
    }

    /** A background check must never launch consent, select a different channel or undo a sign-out. */
    suspend fun restore() {
        val saved = preferences.connection.first().deviceSession ?: return
        if (saved.reconnect) return
        val updated = saved.afterCheck(authorize(saved.account))
        if (updated != saved) {
            try {
                preferences.updateDeviceSession(saved, updated)
            } catch (_: IOException) {
                // A failed local write can be retried on the next foreground check.
            }
        }
    }
}

internal fun DeviceSession.afterCheck(access: DeviceAccess): DeviceSession = when (access) {
    is DeviceAccess.Verified -> access.channels.firstOrNull { it.id == channel.id }
        ?.let { copy(channel = it) } ?: copy(reconnect = true)
    is DeviceAccess.Consent -> copy(reconnect = true)
    is DeviceAccess.Error -> if (access.reconnect) copy(reconnect = true) else this
    DeviceAccess.Cancelled -> this
}

@Singleton
internal class YouTubeChannels @Inject constructor() {
    // The OAuth grant must never reach playback, app traffic logging, cookies or a redirected host.
    private val http by lazy {
        OkHttpClient.Builder().followRedirects(false).callTimeout(15, TimeUnit.SECONDS).build()
    }

    /** Null means Google rejected this token and the caller can try refreshing it. */
    suspend fun fetch(token: String): DeviceAccess? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true&maxResults=50" +
                "&fields=items(id,snippet(title,customUrl,thumbnails/default/url))")
            .header("Authorization", "Bearer $token")
            .build()
        http.newCall(request).execute().use { response ->
            parseChannels(response.code, response.body.string())
        }
    }
}

@Serializable private data class ChannelResponse(val items: List<ChannelItem>)
@Serializable private data class ChannelItem(val id: String, val snippet: Snippet)
@Serializable private data class Snippet(
    val title: String,
    val customUrl: String? = null,
    val thumbnails: Map<String, Thumbnail> = emptyMap(),
)
@Serializable private data class Thumbnail(val url: String)
private val channelJson = Json { ignoreUnknownKeys = true }

internal fun parseChannels(code: Int, body: String): DeviceAccess? {
    if ((code == 401 && "youtubeSignupRequired" in body) ||
        (code == 403 && "authenticatedUserNotChannel" in body)
    ) return DeviceAccess.Error(R.string.yt_no_channel, reconnect = true)
    if (code == 401) return null
    if (code == 403) {
        return when {
            "accessNotConfigured" in body || "SERVICE_DISABLED" in body -> DeviceAccess.Error(R.string.yt_oauth_setup)
            "insufficientPermissions" in body || "ACCESS_TOKEN_SCOPE_INSUFFICIENT" in body ->
                DeviceAccess.Error(R.string.yt_access_required, reconnect = true)
            else -> DeviceAccess.Error(R.string.yt_google_unavailable)
        }
    }
    if (code != 200) return DeviceAccess.Error(R.string.yt_network_error)
    val items = try {
        channelJson.decodeFromString<ChannelResponse>(body).items
    } catch (_: IllegalArgumentException) {
        return DeviceAccess.Error(R.string.yt_network_error)
    }
    if (items.isEmpty()) return DeviceAccess.Error(R.string.yt_no_channel, reconnect = true)
    val channels = items.filter { it.id.isNotBlank() && it.snippet.title.isNotBlank() }.map {
        DeviceChannel(it.id, it.snippet.title.trim(), it.snippet.customUrl,
            it.snippet.thumbnails["default"]?.url?.takeIf { url -> url.startsWith("https://") })
    }.distinctBy { it.id }
    return if (channels.isEmpty()) DeviceAccess.Error(R.string.yt_network_error)
        else DeviceAccess.Verified(channels)
}
