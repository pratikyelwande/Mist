package com.lastwave.app.data.ytmusic

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import com.google.android.gms.tasks.Tasks
import com.google.common.truth.Truth.assertThat
import com.lastwave.app.R
import com.lastwave.app.ui.settings.YouTubeLoginViewModel
import com.lastwave.app.ui.settings.googleAccountPickerIntent
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
class DeviceYouTubeSignInTest {
    private val first = DeviceChannel("UC1", "Music", "@first", null)
    private val second = DeviceChannel("UC2", "Music", "@second", null)
    private val original = DeviceSession("first@example.test", first)
    private val client = mockk<AuthorizationClient>()
    private val api = mockk<YouTubeChannels>()
    private val store = object : DataStore<Preferences> {
        override val data = MutableStateFlow<Preferences>(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }
    private val prefs = YtMusicPreferences(store)
    private lateinit var signIn: DeviceYouTubeSignIn

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context: Context = RuntimeEnvironment.getApplication()
        mockkStatic(Identity::class)
        every { Identity.getAuthorizationClient(context) } returns client
        signIn = DeviceYouTubeSignIn(context, api, prefs)
    }

    @After fun tearDown() {
        unmockkStatic(Identity::class)
        Dispatchers.resetMain()
    }

    private fun grant(token: String) = mockk<AuthorizationResult> {
        every { pendingIntent } returns null
        every { accessToken } returns token
        every { grantedScopes } returns listOf("https://www.googleapis.com/auth/youtube.readonly")
    }

    private fun login(saved: SavedStateHandle = SavedStateHandle()) = YouTubeLoginViewModel(
        saved, signIn, prefs, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
    )

    @Test fun pickerAlwaysOffersAChoiceEvenWithOneGoogleAccount() {
        val intent = googleAccountPickerIntent()
        assertThat(intent.`package`).isEqualTo("com.google.android.gms")
        assertThat(intent.getBooleanExtra("alwaysPromptForAccount", false)).isTrue()
        assertThat(intent.getStringArrayExtra("allowableAccountTypes")?.toList()).containsExactly("com.google")
    }

    @Test fun firstLoginUsesOnlyTheChosenGoogleAccountAndRequiresChannelConfirmation() = runTest {
        val request = slot<AuthorizationRequest>()
        val authorized = grant("short-lived")
        every { client.authorize(capture(request)) } returns Tasks.forResult(authorized)
        coEvery { api.fetch("short-lived") } returns DeviceAccess.Verified(listOf(first, second))
        val model = login()
        model.authorize(original.account)
        assertThat(request.captured.account?.name).isEqualTo(original.account)
        assertThat(request.captured.account?.type).isEqualTo("com.google")
        assertThat(request.captured.requestedScopes.map { it.scopeUri })
            .containsExactly("https://www.googleapis.com/auth/youtube.readonly")
        assertThat(model.uiState.value.channels).containsExactly(first, second)
        model.connect(first.copy(id = "unknown"))
        assertThat(prefs.connection.first()).isEqualTo(YtConnection.DISCONNECTED)
        model.connect(second)
        assertThat(model.uiState.value.done).isTrue()
        val restored = YtMusicPreferences(store).connection.first()
        assertThat(restored.deviceSession).isEqualTo(original.copy(channel = second))
        assertThat(restored.hasVerifiedChannel).isTrue()
        assertThat(restored.cookies).isEmpty()
        assertThat(prefs.isSyncActive()).isFalse()
        assertThat(store.data.value.asMap().toString()).doesNotContain("short-lived")
    }

    @Test fun consentCanResumeAfterRecreationWithoutPersistingAnUnverifiedAccount() = runTest {
        val saved = SavedStateHandle()
        val prompt = mockk<PendingIntent>()
        val pendingGrant = mockk<AuthorizationResult> { every { pendingIntent } returns prompt }
        every { client.authorize(any()) } returns Tasks.forResult(pendingGrant)
        val model = login(saved)
        model.authorize(original.account)
        assertThat(model.uiState.value.consent).isSameInstanceAs(prompt)
        model.consentLaunched()
        assertThat(prefs.connection.first().hasVerifiedChannel).isFalse()
        val result = Intent()
        val verified = grant("approved")
        every { client.getAuthorizationResultFromIntent(result) } returns verified
        coEvery { api.fetch("approved") } returns DeviceAccess.Verified(listOf(first))
        val recreated = login(saved)
        recreated.consentResult(result)
        recreated.connect(first)
        assertThat(prefs.connection.first().deviceSession).isEqualTo(original)
    }

    @Test fun cancellingOrFailingASwitchPreservesTheExistingChannel() = runTest {
        prefs.connectDevice(original)
        every { client.authorize(any()) } returns Tasks.forException(ApiException(Status(CommonStatusCodes.CANCELED)))
        val model = login()
        model.authorize("other@example.test")
        assertThat(model.uiState.value.cancelled).isTrue()
        assertThat(prefs.connection.first().deviceSession).isEqualTo(original)
        every { client.authorize(any()) } returns Tasks.forException(ApiException(Status(CommonStatusCodes.DEVELOPER_ERROR)))
        model.authorize("other@example.test")
        assertThat(model.uiState.value.error).isEqualTo(R.string.yt_oauth_setup)
        assertThat(prefs.connection.first().deviceSession).isEqualTo(original)
        coVerify(exactly = 0) { api.fetch(any()) }
    }

    @Test fun silentRestoreRefreshesExpiredTokenAndMatchesStableChannelId() = runTest {
        prefs.connectDevice(original)
        val stale = grant("stale")
        val fresh = grant("fresh")
        every { client.authorize(any()) } returnsMany listOf(Tasks.forResult(stale), Tasks.forResult(fresh))
        every { client.clearToken(any()) } returns Tasks.forResult(null)
        coEvery { api.fetch("stale") } returns null
        val renamed = first.copy(title = "Updated")
        coEvery { api.fetch("fresh") } returns DeviceAccess.Verified(listOf(second, renamed))
        signIn.restore()
        assertThat(prefs.connection.first().deviceSession).isEqualTo(original.copy(channel = renamed))
        verify(exactly = 1) { client.clearToken(any()) }
    }

    @Test fun revokedAccessNeedsExplicitReconnectAndRestoreNeverLaunchesConsent() = runTest {
        prefs.connectDevice(original)
        val pending = mockk<PendingIntent>()
        val prompt = mockk<AuthorizationResult> { every { pendingIntent } returns pending }
        every { client.authorize(any()) } returns Tasks.forResult(prompt)
        signIn.restore()
        signIn.restore()
        assertThat(prefs.connection.first().deviceSession?.reconnect).isTrue()
        assertThat(prefs.connection.first().hasVerifiedChannel).isFalse()
        verify(exactly = 1) { client.authorize(any()) }
        coVerify(exactly = 0) { api.fetch(any()) }
    }

    @Test fun temporaryFailuresDoNotRevokeOrSilentlyReplaceAChannel() {
        assertThat(original.afterCheck(DeviceAccess.Cancelled)).isEqualTo(original)
        assertThat(original.afterCheck(DeviceAccess.Error(R.string.yt_network_error))).isEqualTo(original)
        assertThat(original.afterCheck(DeviceAccess.Verified(listOf(second)))).isEqualTo(original.copy(reconnect = true))
    }

    @Test fun channelSwitchAndSignOutWinOverLateRestoreAndNeverReuseAMusicLibrary() = runTest {
        prefs.saveConnection(mapOf("SID" to "old"), "Old", null, null)
        prefs.setMappings(mapOf(1L to YtPlaylistMapping("private", "Old")))
        prefs.setPinned("private", true)
        prefs.connectDevice(original)
        val a = prefs.connection.first()
        assertThat(prefs.mappings()).isEmpty()
        assertThat(prefs.pinnedLibraryPlaylistIds.first()).isEmpty()
        prefs.setCachedLibraryPlaylists(listOf(YtCachedLibraryPlaylist("first", "Music")), a.channelScopeKey())
        val other = DeviceSession("second@example.test", second)
        prefs.connectDevice(other)
        prefs.updateDeviceSession(original, original.copy(reconnect = true))
        val b = prefs.connection.first()
        assertThat(b.deviceSession).isEqualTo(other)
        assertThat(b.accountScopeKey()).isNotEqualTo(a.accountScopeKey())
        assertThat(prefs.cachedLibraryPlaylists(b.channelScopeKey())).isEmpty()
        prefs.clearConnection()
        prefs.updateDeviceSession(other, other.copy(reconnect = true))
        assertThat(prefs.connection.first()).isEqualTo(YtConnection.DISCONNECTED)
    }

    @Test fun parsesOnlyVerifiedChannelsAndDistinguishesTransientErrorsFromRevocation() {
        val response = """{"items":[{"id":"UC1","snippet":{"title":"Music","customUrl":"@first"}},
            {"id":"UC2","snippet":{"title":"Music","customUrl":"@second"}}]}"""
        assertThat(parseChannels(200, response)).isEqualTo(DeviceAccess.Verified(listOf(first, second)))
        assertThat(parseChannels(200, """{"items":[]}""")).isEqualTo(DeviceAccess.Error(R.string.yt_no_channel, true))
        assertThat(parseChannels(401, "youtubeSignupRequired")).isEqualTo(DeviceAccess.Error(R.string.yt_no_channel, true))
        assertThat(parseChannels(401, "invalidCredentials")).isNull()
        assertThat(parseChannels(403, "insufficientPermissions")).isEqualTo(DeviceAccess.Error(R.string.yt_access_required, true))
        assertThat(parseChannels(403, "SERVICE_DISABLED")).isEqualTo(DeviceAccess.Error(R.string.yt_oauth_setup))
        assertThat(parseChannels(503, "")).isEqualTo(DeviceAccess.Error(R.string.yt_network_error))
        assertThat(parseChannels(200, "not json")).isEqualTo(DeviceAccess.Error(R.string.yt_network_error))
    }
}
