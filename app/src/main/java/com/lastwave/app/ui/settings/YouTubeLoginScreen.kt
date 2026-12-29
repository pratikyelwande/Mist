package com.lastwave.app.ui.settings

import android.accounts.AccountManager
import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.common.AccountPicker
import com.lastwave.app.R
import com.lastwave.app.ui.common.ExpressiveHeader
import com.lastwave.app.ui.common.adaptiveContentWidth

internal fun googleAccountPickerIntent() = AccountPicker.newChooseAccountIntent(
    AccountPicker.AccountChooserOptions.Builder()
        .setAllowableAccountsTypes(listOf("com.google"))
        .setAlwaysShowAccountPicker(true)
        .build(),
)

@Composable
fun YouTubeLoginScreen(
    onBack: () -> Unit,
    onConnected: () -> Unit,
    viewModel: YouTubeLoginViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val name = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        when {
            result.resultCode != Activity.RESULT_OK -> onBack()
            name.isNullOrBlank() || result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE) != "com.google" ->
                viewModel.unavailable()
            else -> viewModel.authorize(name)
        }
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val data = result.data
        when {
            data?.hasExtra(ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION) == true ->
                viewModel.unavailable()
            result.resultCode != Activity.RESULT_OK -> onBack()
            data == null -> viewModel.unavailable()
            else -> viewModel.consentResult(data)
        }
    }
    fun chooseAccount() {
        try {
            picker.launch(googleAccountPickerIntent())
        } catch (_: ActivityNotFoundException) {
            viewModel.unavailable()
        } catch (_: SecurityException) {
            viewModel.unavailable()
        }
    }

    // The activity result registry owns any in-flight picker across recreation.
    var launched by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!launched) {
            launched = true
            chooseAccount()
        }
    }
    LaunchedEffect(state) {
        when {
            state.done -> onConnected()
            state.cancelled -> onBack()
            else -> state.consent?.let {
                viewModel.consentLaunched()
                consent.launch(IntentSenderRequest.Builder(it).build())
            }
        }
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        ExpressiveHeader(title = stringResource(R.string.settings_connect_yt), onBack = onBack)
        Column(
            Modifier.adaptiveContentWidth(maxWidth = 600.dp).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (state.verifying) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.ytlogin_verifying))
            } else {
                state.error?.let {
                    Text(stringResource(it), color = MaterialTheme.colorScheme.error)
                }
                if (state.channels.isNotEmpty()) {
                    Text(stringResource(R.string.yt_confirm_channel), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.yt_device_description), style = MaterialTheme.typography.bodyMedium)
                    state.channels.forEach { channel ->
                        Button(
                            onClick = { viewModel.connect(channel) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.yt_use_channel, channel.title, channel.handle ?: channel.id))
                        }
                    }
                }
                TextButton(onClick = ::chooseAccount, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.yt_choose_account))
                }
            }
        }
    }
}
