package com.lastwave.app.ui.jam

import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SpeakerGroup
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lastwave.app.data.jam.speaker.*
import com.lastwave.app.playback.jam.speaker.SpeakerSession
import com.lastwave.app.ui.common.EdgeToEdgeDialogWindow
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import javax.inject.Provider
import kotlin.math.roundToLong

@HiltViewModel
internal class SpeakerViewModel @Inject constructor(private val factory: Provider<SpeakerSession>) : ViewModel() {
    var session by mutableStateOf<SpeakerSession?>(null)
        private set

    fun start(host: Boolean, nearby: Boolean, online: Boolean, name: String) {
        if (session != null) return
        session = factory.get().also { it.start(host, nearby, online, name) }
    }

    fun leave() {
        session?.close()
        session = null
    }

    override fun onCleared() = leave()
}

@Composable
internal fun SpeakerModeButton(open: () -> Unit) {
    FilledTonalButton(onClick = open, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Icon(Icons.Outlined.SpeakerGroup, null)
        Spacer(Modifier.width(8.dp))
        Text("Speaker Mode · Up to 5 phones")
    }
}

@Composable
internal fun SpeakerMode(name: String, rename: (String) -> Unit, dismiss: () -> Unit) {
    val model: SpeakerViewModel = hiltViewModel()
    val session = model.session
    var nearby by rememberSaveable { mutableStateOf(false) }
    var online by rememberSaveable { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    val exit = { if (session == null) dismiss() else confirmExit = true }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    DisposableEffect(lifecycle) {
        val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && activity?.isChangingConfigurations != true) model.leave()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (activity?.isChangingConfigurations != true) model.leave()
        }
    }
    Dialog(onDismissRequest = exit, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        EdgeToEdgeDialogWindow(blurBehind = false)
        val view = LocalView.current
        DisposableEffect(session) {
            view.keepScreenOn = session != null
            onDispose { view.keepScreenOn = false }
        }
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        Text("Speaker Mode", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        IconButton(onClick = exit) { Icon(Icons.Rounded.Close, "Close Speaker Mode") }
                    }
                    key(session) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (session == null) {
                                Setup(name, rename, nearby, { nearby = it }, online, { online = it }) {
                                    model.start(it, nearby, online, name)
                                }
                            } else {
                                Room(session, nearby, model::leave)
                            }
                        }
                    }
                }
            }
        }
        if (confirmExit && session != null) {
            val action = if (session.room.host) "End room" else "Leave room"
            AlertDialog(onDismissRequest = { confirmExit = false }, title = { Text("$action?") },
                text = { Text(if (session.room.host) "Playback will stop for everyone." else "The room will pause when you leave.") },
                confirmButton = { TextButton(onClick = { confirmExit = false; model.leave() }) { Text(action) } },
                dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Stay") } })
        }
    }
}

@Composable
private fun Setup(
    name: String, rename: (String) -> Unit, nearby: Boolean, changeLink: (Boolean) -> Unit,
    online: Boolean, changeSource: (Boolean) -> Unit, start: (Boolean) -> Unit,
) {
    var host by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val required = speakerPermissions(nearby)
    fun granted() = required.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (granted()) start(host) else denied = true
    }
    fun open(asHost: Boolean) {
        host = asHost
        if (granted()) start(asHost) else permissions.launch(required)
    }

    Text("Start together and stay together", style = MaterialTheme.typography.headlineMedium)
    Detail("Experimental · One host and four guests. Use built-in speakers and keep this screen open on every phone.")
    OutlinedTextField(name, { rename(it.take(24)) }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true)
    Choice("Connection", "Wi-Fi or hotspot", "Nearby", nearby, changeLink)
    Detail(if (nearby) "No router needed. Nearby chooses the wireless connection. Compare the code on both phones."
        else "Use the same network. If it blocks connections, switch to a phone hotspot or Nearby.")
    Choice("Music", "Offline Party", "Online", online, changeSource)
    Detail(if (online) "Use the same mode on every phone. Each phone streams independently and needs internet. The host’s queue must have exact video IDs."
        else "Queue 1–$MAX_TRACKS tracks from Local songs or Downloads. Every phone needs identical files in Mist. Only track details and controls are shared.")
    if (denied) Text("Allow device discovery to connect, or try Wi-Fi.", color = MaterialTheme.colorScheme.error)
    Button({ open(true) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Host my queue") }
    FilledTonalButton({ open(false) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Find a room") }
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
private fun Room(session: SpeakerSession, nearby: Boolean, leave: () -> Unit) {
    val link = session.link
    val room = session.room
    val status by link.view.collectAsStateWithLifecycle()
    val state by room.view.collectAsStateWithLifecycle()
    val problem by session.problem.collectAsStateWithLifecycle()
    val progress by session.progress.collectAsStateWithLifecycle()
    problem?.let {
        Text(it, color = MaterialTheme.colorScheme.error)
        Button(leave) { Text("Back to setup") }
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
            if (status.requests.isEmpty()) Detail("Waiting for the host…")
        } else {
            Text("Find a room", style = MaterialTheme.typography.headlineMedium)
            if (status.rooms.isEmpty()) Detail("Searching… If the host doesn’t appear, try another connection.")
            status.rooms.forEach { (id, title) ->
                FilledTonalButton({ link.connect(id) }, Modifier.fillMaxWidth()) { Text(title) }
            }
            if (!nearby) {
                var address by rememberSaveable { mutableStateOf("") }
                OutlinedTextField(address, { address = it.take(24) }, Modifier.fillMaxWidth(),
                    label = { Text("Host address and port") }, placeholder = { Text("192.168.1.2:5050") }, singleLine = true)
                if (address.isNotBlank()) Button({ link.connect(address.trim()) }) { Text("Connect") }
            }
        }
    } else {
        Text("${state.ready} of ${state.target} ready", style = MaterialTheme.typography.headlineMedium)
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
        if (room.host) Controls(room, state)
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
    if (!status.connected) TextButton(leave) { Text("Back to setup") }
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
