package com.lastwave.app.ui.jam

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SpeakerGroup
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.VolumeMute
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.lastwave.app.R
import com.lastwave.app.data.jam.speaker.*
import com.lastwave.app.data.local.SettingsPreferences
import com.lastwave.app.playback.jam.speaker.SpeakerModeController
import com.lastwave.app.playback.jam.speaker.SpeakerSession
import com.lastwave.app.ui.common.EdgeToEdgeDialogWindow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@HiltViewModel
internal class SpeakerViewModel @Inject constructor(
    private val controller: SpeakerModeController,
    private val settings: SettingsPreferences,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
) : ViewModel() {
    val state = controller.state
    val displayName = settings.settings.map { it.speakerDisplayName }

    fun start(host: Boolean, online: Boolean, name: String) {
        val nearbyAllowed = speakerPermissions(nearby = true).all {
            ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
        }
        controller.start(host, nearbyAllowed, online, name)
        viewModelScope.launch { settings.setSpeakerDisplayName(name) }
    }

    fun open() = controller.open()
    fun minimize() = controller.minimize()
    fun leave() = controller.leave()
    fun backToSetup() = controller.leave(backToSetup = true)
}

@Composable
internal fun rememberOpenSpeakerMode(): () -> Unit {
    val model: SpeakerViewModel = hiltViewModel()
    return model::open
}

@Composable
private fun SpeakerModeSetupDialog(model: SpeakerViewModel) {
    val storedName by model.displayName.collectAsStateWithLifecycle(initialValue = "")
    var editedName by rememberSaveable { mutableStateOf<String?>(null) }
    val name = editedName ?: storedName.ifBlank { Build.MODEL }.take(24)
    var online by rememberSaveable { mutableStateOf(false) }
    Dialog(
        onDismissRequest = model::minimize,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        EdgeToEdgeDialogWindow(blurBehind = false)
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        Text(stringResource(R.string.speaker_mode), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = model::minimize) { Icon(Icons.Rounded.Close, "Close Speaker Mode setup") }
                    }
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Setup(name, { editedName = it }, online, { online = it }) { asHost ->
                            model.start(asHost, online, name)
                        }
                    }
                }
            }
        }
    }
}

/** Mounted once in PlayerHost so Speaker Mode stays live while browsing Home, Search, and Library. */
@Composable
internal fun SpeakerModeOverlayHost(modifier: Modifier = Modifier) {
    val model: SpeakerViewModel = hiltViewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val active = state.session
    if (active == null) {
        if (state.expanded) SpeakerModeSetupDialog(model)
        return
    }
    var confirmExit by remember(active) { mutableStateOf(false) }
    if (!state.expanded) {
        SpeakerModeMiniBanner(
            session = active,
            onOpen = model::open,
            modifier = modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
        )
        return
    }
    Dialog(
        onDismissRequest = model::minimize,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        EdgeToEdgeDialogWindow(blurBehind = false)
        val view = LocalView.current
        DisposableEffect(active) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        IconButton(onClick = model::minimize) {
                            Icon(Icons.Rounded.ExpandMore, "Minimize Speaker Mode to browse songs")
                        }
                        Text(stringResource(R.string.speaker_mode), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = { confirmExit = true }) {
                            Icon(Icons.Rounded.Close, if (active.room.host) "End room" else "Leave room")
                        }
                    }
                    key(active) {
                        Column(
                            Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Room(active, minimize = model::minimize, backToSetup = model::backToSetup)
                        }
                    }
                }
            }
        }
        if (confirmExit) {
            val action = if (active.room.host) "End room" else "Leave room"
            AlertDialog(
                onDismissRequest = { confirmExit = false },
                title = { Text("$action?") },
                text = {
                    Text(
                        if (active.room.host) "Playback will stop for everyone. Use the minimize arrow to browse Home and change songs without ending the room."
                        else "The room will pause when you leave."
                    )
                },
                confirmButton = {
                    TextButton(onClick = { confirmExit = false; model.leave() }) { Text(action) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmExit = false }) { Text("Stay") }
                },
            )
        }
    }
}

@Composable
private fun SpeakerModeMiniBanner(
    session: SpeakerSession,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by session.room.view.collectAsStateWithLifecycle()
    val problem by session.problem.collectAsStateWithLifecycle()
    val progress by session.progress.collectAsStateWithLifecycle()
    val statusText = when {
        problem != null -> problem!!
        progress.isNotEmpty() -> progress
        else -> "${state.ready}/${state.target} ready · " + when {
            state.scheduled -> if (state.playing) "Pausing…" else "Starting…"
            state.playing -> "Playing"
            state.canStart -> "Ready"
            else -> "Preparing"
        }
    }
    Surface(
        modifier = modifier.fillMaxWidth().widthIn(max = 600.dp).clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        tonalElevation = 6.dp,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Outlined.SpeakerGroup, contentDescription = null)
            Column(Modifier.weight(1f)) {
                Text(
                    state.title.ifBlank { "Speaker Mode" },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (problem != null) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (session.room.host && problem == null) {
                IconButton(
                    onClick = session.room::toggle,
                    enabled = !state.scheduled && (state.playing || state.canStart),
                ) {
                    Icon(
                        if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.playing) "Pause together" else "Play together",
                    )
                }
            }
            IconButton(onClick = onOpen) {
                Icon(Icons.Rounded.OpenInFull, contentDescription = "Open Speaker Mode")
            }
        }
    }
}

@Composable
private fun Setup(
    name: String,
    rename: (String) -> Unit,
    online: Boolean,
    changeSource: (Boolean) -> Unit,
    start: (Boolean) -> Unit,
) {
    var host by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val required = speakerPermissions(nearby = true)
    fun granted() = required.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    // Nearby permissions are optional: Wi-Fi / hotspot still works automatically even if declined.
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        start(host)
    }
    fun open(asHost: Boolean) {
        host = asHost
        if (granted()) start(asHost) else permissions.launch(required)
    }

    Text("Start together and stay together", style = MaterialTheme.typography.headlineMedium)
    Detail("2–5 phones using built-in speakers. Works over Wi-Fi, either phone’s hotspot, or Nearby automatically.")
    OutlinedTextField(name, { rename(it.take(24)) }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true)
    Choice("Music (when hosting)", "Offline Party", "Online", online, changeSource)
    Detail(if (online) "Online host: each phone streams the same video ID independently. Joining phones auto-detect this."
        else "Offline Party host: queue 1–$MAX_TRACKS local/downloaded tracks. Every phone needs identical files. Joining phones auto-detect this.")
    Button({ open(true) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Host my queue") }
    FilledTonalButton({ open(false) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Find a room") }
    Detail("Joining phones don’t pick Wi-Fi, Nearby, or music mode — Mist detects the host automatically.")
}

@Composable
private fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Choice(label: String, first: String, second: String, selected: Boolean, change: (Boolean) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(first, second).forEachIndexed { i, title ->
                FilterChip(selected == (i == 1), { change(i == 1) }, { Text(title) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp))
            }
        }
    }
}

@Composable
private fun Room(session: SpeakerSession, minimize: () -> Unit, backToSetup: () -> Unit) {
    val link = session.link
    val room = session.room
    val status by link.view.collectAsStateWithLifecycle()
    val state by room.view.collectAsStateWithLifecycle()
    val problem by session.problem.collectAsStateWithLifecycle()
    val progress by session.progress.collectAsStateWithLifecycle()
    problem?.let {
        Text(it, color = MaterialTheme.colorScheme.error)
        Button(backToSetup) { Text("Back to setup") }
        return
    }
    if (progress.isNotEmpty()) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Detail(progress)
    }
    status.requests.firstOrNull()?.let { pair ->
        Text("Compare with ${pair.label}", style = MaterialTheme.typography.titleMedium)
        Text(pair.code, style = MaterialTheme.typography.displaySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button({ link.confirm(pair.id, true) }) { Text("Codes match") }
            TextButton({ link.confirm(pair.id, false) }) { Text("Decline") }
        }
    }
    if (!room.host && !status.connected) {
        if (status.connecting) {
            if (status.requests.isEmpty()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Detail("Connecting to host…")
            }
        } else {
            Text("Find a room", style = MaterialTheme.typography.headlineMedium)
            Detail("Scanning Wi-Fi, hotspot, and Nearby automatically…")
            if (status.rooms.isEmpty()) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Detail("Keep the host’s Speaker Mode screen open. Either phone can own the hotspot.")
            } else {
                status.rooms.forEach { (id, title) ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Button(onClick = { link.connect(id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Connect")
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            Text("Or connect by address", style = MaterialTheme.typography.labelLarge)
            var address by rememberSaveable { mutableStateOf("") }
            OutlinedTextField(
                address,
                { address = it.take(32) },
                Modifier.fillMaxWidth(),
                label = { Text("Host address and port") },
                placeholder = { Text("192.168.43.1:5050") },
                singleLine = true,
            )
            val validAddress = address.trim().matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}:[0-9]{1,5}"))
            Button(
                onClick = { link.connect(address.trim()) },
                enabled = validAddress,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("Connect") }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("${state.ready} of ${state.target} ready", style = MaterialTheme.typography.headlineMedium)
            Detail(
                when {
                    room.host && state.fixedTarget == null -> "Auto room size · 2–$PHONES phones"
                    room.host -> "Waiting for ${state.fixedTarget} phones"
                    else -> "Room target · ${state.target} phones"
                }
            )
        }
        if (room.host && !state.playing && !state.scheduled) {
            RoomSizePicker(state.fixedTarget, state.members.size, room::setDesiredTarget)
        }
        if (state.waiting) Detail("You’ll join on the next track.")
        else if (state.title.isNotEmpty()) {
            Text(state.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Detail("Track ${state.index + 1} of ${state.size} · " + when {
                state.scheduled -> if (state.playing) "Pausing together…" else "Starting together…"
                state.playing -> "Playing"
                state.canStart -> "Waiting for host"
                else -> "Preparing"
            })
        }
        state.notice?.let { Detail(it) }
        state.members.forEachIndexed { i, member ->
            Column {
                Text(member.name + if (i == 0) " · Host" else "", style = MaterialTheme.typography.titleSmall)
                Text(member.status, style = MaterialTheme.typography.bodyMedium,
                    color = if (member.ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (room.host) {
            Controls(room, state)
            MasterVolumeControl(state.volume, room::setVolume)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(minimize, Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.Home, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Browse songs", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(session::loadCurrentMistQueue, Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.QueueMusic, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Load queue", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Detail("Tapping a song in Home, Search, or Library updates the room queue while Speaker Mode stays live.")
        } else {
            val percent = (state.volume * 100).roundToInt()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    if (percent == 0) Icons.Rounded.VolumeMute else Icons.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Detail("Room volume · $percent% (synced by host)")
            }
            TextButton(minimize, Modifier.heightIn(min = 48.dp)) { Text("Minimize while listening") }
        }
        if (!state.playing && !state.scheduled) {
            var expanded by remember { mutableStateOf(false) }
            TextButton({ expanded = !expanded }) { Text("Speaker delay on this phone · ${state.delay} ms") }
            if (expanded) {
                Detail("Add delay if this phone sounds earlier than the others.")
                Slider(state.delay.toFloat(), { room.calibrate(it.roundToLong()) }, valueRange = 0f..MAX_DELAY.toFloat())
            }
        }
    }
    if (status.hint.isNotEmpty()) Detail(status.hint)
    if (!status.connected) TextButton(backToSetup) { Text("Back to setup") }
}

@Composable
private fun RoomSizePicker(selected: Int?, joinedCount: Int, onSelect: (Int?) -> Unit) {
    val options: List<Int?> = listOf(null, 2, 3, 4, 5)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Room size", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            options.forEach { size ->
                val enabled = size == null || size >= maxOf(2, joinedCount)
                FilterChip(
                    selected = selected == size,
                    onClick = { onSelect(size) },
                    enabled = enabled,
                    label = { Text(size?.toString() ?: "Auto", maxLines = 1) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                )
            }
        }
    }
}

@Composable
private fun MasterVolumeControl(volume: Float, onVolumeChange: (Float) -> Unit) {
    val percent = (volume * 100).roundToInt()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                if (percent == 0) Icons.Rounded.VolumeMute else Icons.Rounded.VolumeUp,
                contentDescription = null,
            )
            Text("Room volume · $percent%", style = MaterialTheme.typography.labelLarge)
        }
        Detail("Adjust with this slider or your volume buttons to sync all joined phones.")
        Slider(value = volume, onValueChange = onVolumeChange, valueRange = 0f..1f)
    }
}

@Composable
private fun Controls(room: SpeakerRoom, state: RoomView) {
    if (state.dropped.isNotEmpty()) {
        Detail("Disconnected · " + state.dropped.joinToString())
        if (state.members.size >= 2) FilledTonalButton(room::continueWithFewer) { Text("Continue with remaining phones") }
    }
    if (state.duration > 0 && !state.scheduled) {
        var position by remember(state.index) { mutableStateOf<Float?>(null) }
        Slider(position ?: state.position.toFloat(), { position = it }, valueRange = 0f..state.duration.toFloat(),
            onValueChangeFinished = { position?.let { room.seek(it.toLong()) }; position = null })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(room::toggle, Modifier.weight(1f).heightIn(min = 48.dp),
            enabled = !state.scheduled && (state.playing || state.canStart)) {
            Text(if (state.playing) "Pause together" else "Play together")
        }
        if (state.index + 1 < state.size && !state.scheduled) {
            IconButton(room::next) { Icon(Icons.Rounded.SkipNext, "Next track") }
        }
    }
}
