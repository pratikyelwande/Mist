@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.lastwave.app.ui.settings.autoeq

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.lastwave.app.data.autoeq.AutoEqStarter
import com.lastwave.app.data.autoeq.AutoEqStarters
import com.lastwave.app.data.autoeq.AutoEqTarget
import com.lastwave.app.data.autoeq.ParametricEqText
import com.lastwave.app.data.autoeq.ProfileExchange
import com.lastwave.app.data.autoeq.SoundProfile
import com.lastwave.app.data.autoeq.Studio
import com.lastwave.app.data.autoeq.Tone
import com.lastwave.app.data.autoeq.TonePreset
import com.lastwave.app.playback.LoudnessMode
import com.lastwave.app.ui.common.ExpressiveMotion
import com.lastwave.app.ui.common.expressivePressScale
import com.lastwave.app.ui.settings.EqualizerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lastwave.app.R
import com.lastwave.app.ui.common.ConnectedButtonGroup
import com.lastwave.app.ui.common.ConnectedButtonItem
import com.lastwave.app.data.autoeq.AutoEqMeasurement
import com.lastwave.app.data.autoeq.AutoEqState
import com.lastwave.app.data.autoeq.AutoEqTargets
import com.lastwave.app.data.autoeq.PeqFilter
import com.lastwave.app.data.autoeq.PeqFilterType
import com.lastwave.app.data.autoeq.PeqMath
import com.lastwave.app.data.autoeq.PeqSettings
import java.util.Locale
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.roundToInt

/** Full-screen sound profile editor, opened from Settings → Audio or Player controls. */
@Composable
fun AutoEqDialog(
    onDismiss: () -> Unit,
    onOpenGraphicEq: (() -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            AutoEqScreen(
                onBack = onDismiss,
                onOpenGraphicEq = onOpenGraphicEq,
            )
        }
    }
}

@Composable
fun AutoEqScreen(
    onBack: () -> Unit,
    onOpenGraphicEq: (() -> Unit)? = null,
    viewModel: AutoEqViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val current by viewModel.studio.collectAsStateWithLifecycle()
    val storageError by viewModel.storageError.collectAsStateWithLifecycle()
    val applied by viewModel.applied.collectAsStateWithLifecycle()
    val targets by viewModel.targets.collectAsStateWithLifecycle()
    val starters by viewModel.starters.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val previous by viewModel.previous.collectAsStateWithLifecycle()
    val studio = current ?: return Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (storageError) Text("Couldn’t read saved profiles") else CircularProgressIndicator()
    }
    val profile = studio.profile
    val state = profile.correction
    val rate = studio.route.dspRate
    var advanced by rememberSaveable { mutableStateOf(false) }
    var starterCategory by rememberSaveable { mutableStateOf("All") }
    var profilesExpanded by rememberSaveable { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var importOpen by remember { mutableStateOf(false) }
    var graphicOpen by remember { mutableStateOf(false) }
    var expandedFilter by remember(profile.id, state.entry) { mutableIntStateOf(-1) }
    var naming by remember { mutableStateOf<NameAction?>(null) }
    var deleting by remember { mutableStateOf<SoundProfile?>(null) }
    val measurement by androidx.compose.runtime.key(state.entry) {
        produceState<AutoEqMeasurement?>(null) {
            val entry = state.entry ?: return@produceState
            try {
                value = viewModel.measurement(entry)
            } catch (_: java.io.IOException) {
                value = null
            }
        }
    }
    DisposableEffect(profile.id, studio.route.identity) {
        viewModel.begin(profile)
        onDispose { viewModel.compare(null) }
    }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }
    LazyColumn(
        modifier = Modifier.statusBarsPadding().navigationBarsPadding().fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_close))
                }
                Text("Audio Studio", style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { importOpen = true }) {
                    Icon(Icons.Rounded.FileDownload, stringResource(R.string.autoeq_import))
                }
            }
            if (storageError) Text("Couldn’t save changes", color = MaterialTheme.colorScheme.error)
            if (busy) LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        }
        item { OutputCard(studio, applied.warning, viewModel) }
        if (starters.isNotEmpty()) {
            item {
                StarterProfilesStrip(
                    starters = starters,
                    selectedCategory = starterCategory,
                    activeEncodedPath = state.entry?.encodedPath?.takeIf { profile.peqEnabled },
                    onCategorySelect = { starterCategory = it },
                    onStarterClick = { starter ->
                        viewModel.applyStarter(starter) { name ->
                            Toast.makeText(context, "Applied $name", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onSearchAll = { searchOpen = true },
                )
            }
        }
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ConnectedButtonGroup(
                    listOf(ConnectedButtonItem("Simple"), ConnectedButtonItem("Advanced")),
                    if (advanced) 1 else 0,
                    { advanced = it == 1 },
                )
            }
        }
        if (!advanced) {
            item { SimpleControls(profile, viewModel) }
        } else {
            item {
                SectionCard {
                    Text(profile.name, style = MaterialTheme.typography.titleLarge)
                    val entry = state.entry
                    Text(entry?.name ?: "Custom tuning", style = MaterialTheme.typography.titleMedium)
                    if (entry != null) {
                        val target = targets.find { it.id == state.targetId }?.name ?: stringResource(R.string.autoeq_target_default)
                        Text("${entry.source} · ${entry.rig ?: "Rig unavailable"} · $target",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (state.isCustom) Text(stringResource(R.string.autoeq_custom_hint),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { searchOpen = true }, enabled = !busy) {
                            Icon(Icons.Rounded.Search, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Search all models")
                        }
                        if (entry != null) {
                            TextButton(onClick = { viewModel.edit { it.copy(correction = AutoEqState(), peqEnabled = false) } }) {
                                Text("Remove correction")
                            }
                        }
                        if (previous != null) TextButton(onClick = { viewModel.restore(true) }) { Text("Undo") }
                        TextButton(onClick = { viewModel.restore(false) }) { Text("Restore original") }
                    }
                    if (studio.status.bypass == null && !studio.status.platformFallback && com.lastwave.app.playback.eq.ParametricEqNative.isAvailable) {
                        Spacer(Modifier.height(4.dp))
                        Text("Level-matched A/B preview", style = MaterialTheme.typography.labelLarge)
                        ConnectedButtonGroup(
                            listOf(ConnectedButtonItem("A · Original"), ConnectedButtonItem("B · Edit"), ConnectedButtonItem("Off")),
                            when (studio.comparison?.playOriginal) { true -> 0; false -> 1; null -> 2 },
                            { viewModel.compare(listOf(true, false, null)[it]) },
                        )
                    }
                }
            }
            item {
                SectionCard {
                    Text("Frequency response", style = MaterialTheme.typography.titleMedium)
                    ResponseChart(profile, rate, measurement, targets.find { it.id == state.targetId }?.let { target ->
                        state.entry?.let { target.delta(it.formFactor) }
                    })
                    Text("Applied preamp  %.1f dB".format(Locale.ROOT, applied.eq.preampDb))
                    ToggleRow("Graphic EQ · 15 bands", profile.graphicEnabled) { on ->
                        viewModel.edit { it.copy(graphicEnabled = on) }
                    }
                    TextButton(onClick = { if (onOpenGraphicEq != null) onOpenGraphicEq() else graphicOpen = true }) {
                        Text("Edit graphic EQ · ${profile.graphic.name}")
                    }
                    ToggleRow("Parametric EQ", profile.peqEnabled) { on -> viewModel.edit { it.copy(peqEnabled = on) } }
                    if (profile.graphicEnabled && profile.peqEnabled) {
                        Text("Both EQs are active. Mist reserves headroom for their combined boost.")
                    }
                }
            }
            if (state.base != null) item { TargetCard(state, viewModel, targets) }
            item {
                SectionCard {
                    Text(stringResource(R.string.autoeq_filters_title), style = MaterialTheme.typography.titleMedium)
                    PreampRow(state.settings, viewModel)
                    if (state.settings.filters.isNotEmpty()) {
                        TextButton(onClick = {
                            val text = ParametricEqText.format(state.settings)
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, text)
                            }, "Share PEQ"))
                        }) { Text("Share PEQ text") }
                    }
                }
            }
            itemsIndexed(state.settings.filters) { index, filter ->
                FilterRow(index, filter, expandedFilter == index,
                    onToggleExpanded = { expandedFilter = if (expandedFilter == index) -1 else index },
                    onChange = { viewModel.updateFilter(index, it) },
                    onDelete = {
                        expandedFilter = -1
                        viewModel.removeFilter(index)
                    },
                    maxHz = minOf(20000.0, kotlin.math.ceil(rate * .49) - 1),
                )
            }
            if (state.settings.filters.size < PeqSettings.MAX_FILTERS) item {
                OutlinedButton(onClick = {
                    expandedFilter = state.settings.filters.size
                    viewModel.addFilter()
                }) { Text(stringResource(R.string.autoeq_add_filter)) }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { profilesExpanded = !profilesExpanded }, modifier = Modifier.weight(1f)) {
                    Icon(if (profilesExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                    Spacer(Modifier.width(4.dp))
                    Text("My profiles (${studio.library.profiles.size})", style = MaterialTheme.typography.titleMedium)
                }
                FilledTonalButton(onClick = { naming = NameAction("New profile") }) {
                    Icon(Icons.Rounded.Add, null)
                    Text("New")
                }
            }
        }
        if (profilesExpanded) {
            if (studio.library.profiles.any { it.device != null }) {
                item { SavedDevices(studio, viewModel) }
            }
            items(studio.library.profiles, key = { it.id }) { saved ->
                SavedProfile(saved, studio, viewModel, onName = { naming = it }, onDelete = { deleting = saved })
            }
        }
        item {
            Text(stringResource(R.string.autoeq_attribution, state.entry?.subtitle ?: "—"),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp))
        }
    }

    if (searchOpen) SearchSheet(viewModel) { searchOpen = false }
    if (importOpen) ImportPeqDialog({ importOpen = false }, viewModel::importSettings)
    if (graphicOpen) EqualizerDialog(onDismiss = { graphicOpen = false }, onOpenAutoEq = { graphicOpen = false })
    naming?.let { action -> NameDialog(action, viewModel) { naming = null } }
    deleting?.let { saved ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete ${saved.name}?") },
            text = { Text("This removes the profile and its device assignment.") },
            confirmButton = { TextButton(onClick = { viewModel.delete(saved.id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } })
    }
}

@Composable
private fun SectionCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(20.dp)) { content() }
    }
}

private data class NameAction(val title: String, val source: SoundProfile? = null, val rename: Boolean = false)

@Composable
private fun NameDialog(action: NameAction, vm: AutoEqViewModel, dismiss: () -> Unit) {
    var name by remember { mutableStateOf(action.source?.name.orEmpty()) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(action.title) },
        text = { OutlinedTextField(name, { name = it.take(80) }, label = { Text("Profile name") }, singleLine = true) },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                if (action.rename) vm.rename(requireNotNull(action.source).id, name.trim())
                else vm.create(name.trim(), action.source)
                dismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.common_cancel)) } })
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun OutputCard(studio: Studio, warning: String?, vm: AutoEqViewModel) {
    val route = studio.route
    val device = route.output
    val context = LocalContext.current
    var details by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 20.dp), shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(when {
                route.ambiguous -> "Multiple outputs · select a profile manually"
                device == null -> "Output unknown · select a profile manually"
                route.anticipated -> "Expected output · ${device.label}"
                else -> device.label
            }, style = MaterialTheme.typography.labelLarge)
            Text(studio.profile.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            val type = when {
                route.isCarMode && device?.type in setOf("bt", "wired", "usb") -> "Car audio"
                device?.type == "bt" -> "Bluetooth"
                device?.type == "usb" -> "USB DAC"
                device?.type == "speaker" -> "Speaker"
                device?.type == "wired" -> "Wired"
                device?.type == "cast" -> "Cast"
                else -> "Other"
            }
            Text(listOfNotNull(type, if (studio.manual) "Manual" else null, studio.profile.correction.entry?.name).joinToString(" · "))
            if (warning != null) Text(warning, style = MaterialTheme.typography.bodyMedium)
            if (studio.status.sharedVolume) Text("Shared playback · profile volume and normalization suspended")
            ToggleRow("Automatic profiles", studio.library.automatic, vm::setAutomatic)
            FlowRow {
                TextButton(onClick = { details = !details }) { Text(if (details) "Hide details" else "Output details") }
                if (studio.manual) TextButton(onClick = { vm.use(null) }) { Text("Reset override") }
            }
            if (details) {
                val format = when (route.encoding) {
                    android.media.AudioFormat.ENCODING_PCM_FLOAT -> "Float PCM"
                    android.media.AudioFormat.ENCODING_PCM_16BIT -> "16-bit PCM"
                    android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24-bit PCM"
                    android.media.AudioFormat.ENCODING_PCM_32BIT -> "32-bit PCM"
                    else -> "Format unavailable"
                }
                Text("Source · ${studio.status.source ?: "Unavailable"}")
                Text("App output · $format · ${route.rate?.let { "$it Hz" } ?: "Rate unavailable"}")
                if (device?.type == "bt") Text("Wireless codec and battery unavailable")
                val settings = Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
                if (settings.resolveActivity(context.packageManager) != null) {
                    TextButton(onClick = { runCatching { context.startActivity(settings) } }) {
                        Text("Bluetooth settings · ANC and transparency if supported")
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedDevices(studio: Studio, vm: AutoEqViewModel) {
    val groups = remember(studio.library.profiles) {
        studio.library.profiles.filter { it.device != null }.groupBy { it.device!!.key }
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Hide saved devices" else "Saved devices (${groups.size})")
        }
        if (expanded) groups.forEach { (key, profiles) ->
            val device = requireNotNull(profiles.first().device)
            Text("Default for ${device.label}", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                profiles.forEach { saved ->
                    FilterChip(
                        selected = saved.id == studio.library.deviceDefaults[key],
                        onClick = { vm.assign(saved.id, device) },
                        label = { Text(saved.name) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedProfile(
    saved: SoundProfile, studio: Studio, vm: AutoEqViewModel,
    onName: (NameAction) -> Unit, onDelete: () -> Unit,
) {
    val device = studio.route.output?.takeUnless { it.type == "cast" }
    val active = saved.id == studio.profile.id
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val library = studio.library
    val rate = studio.route.dspRate
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                        it.write(ProfileExchange.export(saved))
                    }
                }
                Toast.makeText(context, "Profile exported", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                Toast.makeText(context, "Couldn’t export profile", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val curve by produceState(emptyList<Double>(), saved, rate) {
        value = withContext(Dispatchers.Default) {
            val filters = saved.filters()
            PeqMath.LOG_GRID.map { PeqMath.filtersDb(filters, it, rate) }
        }
    }
    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    val reduceMotion = rememberAudioReduceMotion()
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = { vm.use(saved.id) },
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .then(if (reduceMotion) Modifier else Modifier.expressivePressScale(interaction, 0.98f)),
        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(20.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(saved.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val subtitle = listOfNotNull(
                    if (active) "Selected" else null,
                    if (library.defaultId == saved.id) "Default" else null,
                    saved.device?.let { if (library.deviceDefaults[it.key] == saved.id) "${it.label} default" else it.label },
                    saved.correction.entry?.name,
                ).joinToString(" · ")
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            Canvas(Modifier.width(72.dp).height(32.dp)) {
                val path = Path()
                curve.forEachIndexed { i, db ->
                    val y = size.height * (.5f - db.toFloat().coerceIn(-15f, 15f) / 32f)
                    if (i == 0) path.moveTo(0f, y) else path.lineTo(size.width * i / curve.lastIndex, y)
                }
                drawPath(path, color, style = Stroke(2.dp.toPx()))
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "Manage ${saved.name}") }
                DropdownMenu(menu, { menu = false }) {
                    @Composable fun action(label: String, run: () -> Unit) {
                        DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; run() })
                    }
                    action("Use now") { vm.use(saved.id) }
                    if (device != null) action("Set as default for ${device.label}") { vm.assign(saved.id, device) }
                    if (saved.device != null) action("Unassign ${saved.device.label}") { vm.assign(saved.id, null) }
                    if (saved.id != library.defaultId) action("Default for other outputs") { vm.setDefault(saved.id) }
                    action("Rename") { onName(NameAction("Rename profile", saved, true)) }
                    action("Duplicate") { onName(NameAction("Duplicate profile", saved)) }
                    action("Export JSON") { export.launch("Mist-${saved.name}.json") }
                    if (library.profiles.size > 1) action("Delete", onDelete)
                }
            }
        }
    }
}

@Composable
private fun StarterProfilesStrip(
    starters: List<AutoEqStarter>,
    selectedCategory: String,
    activeEncodedPath: String?,
    onCategorySelect: (String) -> Unit,
    onStarterClick: (AutoEqStarter) -> Unit,
    onSearchAll: () -> Unit,
) {
    val reduceMotion = rememberAudioReduceMotion()
    val filtered = remember(starters, selectedCategory) {
        if (selectedCategory == "All") starters else starters.filter { it.category == selectedCategory }
    }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Quick profiles", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "One-tap AutoEQ presets for popular gear",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onSearchAll) {
                Icon(Icons.Rounded.Search, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Search all")
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(AutoEqStarters.CATEGORIES) { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { onCategorySelect(cat) },
                    label = { Text(cat) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(filtered, key = { it.entry.encodedPath }) { starter ->
                val isSelected = starter.entry.encodedPath == activeEncodedPath
                val interaction = remember { MutableInteractionSource() }
                Surface(
                    onClick = { onStarterClick(starter) },
                    interactionSource = interaction,
                    shape = RoundedCornerShape(18.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .width(164.dp)
                        .then(if (reduceMotion) Modifier else Modifier.expressivePressScale(interaction, 0.96f)),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            starter.category.uppercase(Locale.ROOT),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                        Text(
                            starter.shortName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            starter.entry.source,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberAudioReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

@Composable
private fun SimpleControls(profile: SoundProfile, vm: AutoEqViewModel) {
    val activePreset = profile.tone.matchingPreset()
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionCard {
        Text("Tone", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TonePreset.entries.forEach { preset ->
                FilterChip(
                    selected = activePreset == preset,
                    onClick = { vm.edit { it.copy(tone = preset.tone) } },
                    label = { Text(preset.label) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            if (activePreset == null) {
                FilterChip(
                    selected = true,
                    onClick = {},
                    label = { Text("Custom") },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        AdjustSlider("Bass", profile.tone.bass, -12.0..12.0, 0.5, { "%+.1f dB".format(Locale.ROOT, it) }) { value ->
            vm.edit { it.copy(tone = it.tone.copy(bass = value)) }
        }
        AdjustSlider("Midrange", profile.tone.vocal, -12.0..12.0, 0.5, { "%+.1f dB".format(Locale.ROOT, it) }) { value ->
            vm.edit { it.copy(tone = it.tone.copy(vocal = value)) }
        }
        AdjustSlider("Treble", profile.tone.treble, -12.0..12.0, 0.5, { "%+.1f dB".format(Locale.ROOT, it) }) { value ->
            vm.edit { it.copy(tone = it.tone.copy(treble = value)) }
        }
        }
        SectionCard {
            Text("Listening comfort", style = MaterialTheme.typography.titleMedium)
        Text("Loudness normalization", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ConnectedButtonGroup(LoudnessMode.entries.map { ConnectedButtonItem(it.id.replaceFirstChar(Char::uppercase)) },
            profile.loudness.mode.ordinal, { index ->
                vm.edit { it.copy(loudness = it.loudness.copy(mode = LoudnessMode.entries[index])) }
            })
        ToggleRow("App volume limit", profile.volumeLimit != null) { on ->
            vm.edit { it.copy(volumeLimit = if (on) .8f else null) }
        }
            profile.volumeLimit?.let { limit ->
                AdjustSlider("Maximum", limit.toDouble() * 100, 0.0..100.0, 1.0, { "${it.roundToInt()}%" }) { value ->
                    vm.edit { it.copy(volumeLimit = value.toFloat() / 100f) }
                }
            }
        }
    }
}

@Composable
private fun TargetCard(state: AutoEqState, viewModel: AutoEqViewModel, targets: List<AutoEqTarget>) {
    SectionCard {
        Text(stringResource(R.string.autoeq_target_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(R.string.autoeq_target_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = viewModel::resetToProfile) { Text("Restore lab correction") }
        var menuOpen by remember { mutableStateOf(false) }
        val currentName = if (state.targetId == AutoEqTargets.DEFAULT_TARGET_ID) {
            stringResource(R.string.autoeq_target_default)
        } else {
            targets.firstOrNull { it.id == state.targetId }?.name ?: state.targetId
        }
        Box {
            OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text(currentName, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Rounded.ExpandMore, contentDescription = null)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.autoeq_target_default)) },
                    onClick = {
                        menuOpen = false
                        viewModel.setTarget(AutoEqTargets.DEFAULT_TARGET_ID)
                    },
                )
                targets.forEach { target ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (target.family == "in") "${target.name} ${stringResource(R.string.autoeq_target_iem_suffix)}" else target.name,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            viewModel.setTarget(target.id)
                        },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        AdjustSlider(
            label = stringResource(R.string.autoeq_bass),
            value = state.bassDb,
            range = -6.0..12.0,
            step = 0.5,
            format = { "%+.1f dB".format(Locale.ROOT, it) },
            onCommit = { viewModel.setBass(it) },
        )
        AdjustSlider(
            label = stringResource(R.string.autoeq_tilt),
            value = state.tiltDbPerOctave,
            range = -1.0..1.0,
            step = 0.1,
            format = { "%+.1f dB/oct".format(Locale.ROOT, it) },
            onCommit = { viewModel.setTilt(it) },
        )
    }
}

@Composable
private fun AdjustSlider(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    step: Double,
    format: (Double) -> String,
    onCommit: (Double) -> Unit,
) {
    var local by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(format(local.toDouble()), style = MaterialTheme.typography.labelLarge)
    }
    Slider(
        modifier = Modifier.semantics { contentDescription = label },
        value = local,
        onValueChange = { local = (PeqMath.roundTo(it.toDouble(), step)).toFloat() },
        onValueChangeFinished = { onCommit(local.toDouble()) },
        valueRange = range.start.toFloat()..range.endInclusive.toFloat(),
    )
}

@Composable
private fun PreampRow(settings: PeqSettings, viewModel: AutoEqViewModel) {
    var local by remember(settings.preampDb) { mutableFloatStateOf(settings.preampDb.toFloat()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.autoeq_preamp), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text("%+.1f dB".format(Locale.ROOT, local), style = MaterialTheme.typography.labelLarge)
        TextButton(onClick = { viewModel.autoPreamp() }) { Text(stringResource(R.string.autoeq_preamp_auto)) }
    }
    Slider(
        value = local,
        onValueChange = { local = PeqMath.roundTo(it.toDouble(), 0.1).toFloat() },
        onValueChangeFinished = { viewModel.setPreamp(local.toDouble()) },
        valueRange = -40f..0f,
    )
}

@Composable
private fun FilterRow(
    index: Int,
    filter: PeqFilter,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onChange: (PeqFilter) -> Unit,
    onDelete: () -> Unit,
    maxHz: Double,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggleExpanded),
            ) {
                Text("${index + 1}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(24.dp))
                Text(
                    summary(filter),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (filter.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = filter.enabled, onCheckedChange = { onChange(filter.copy(enabled = it)) })
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            if (expanded) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    PeqFilterType.entries.forEach { type ->
                        val selected = type == filter.type
                        TextButton(onClick = { onChange(filter.copy(type = type)) }) {
                            Text(
                                type.code,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                var freqInput by remember { mutableStateOf(filter.frequencyHz.roundToInt().toString()) }
                LaunchedEffect(filter.frequencyHz) {
                    val current = freqInput.toDoubleOrNull()
                    if (current == null || kotlin.math.abs(current - filter.frequencyHz) > 0.5) {
                        freqInput = filter.frequencyHz.roundToInt().toString()
                    }
                }

                var gainInput by remember { mutableStateOf("%.1f".format(Locale.ROOT, filter.gainDb)) }
                LaunchedEffect(filter.gainDb) {
                    val current = gainInput.toDoubleOrNull()
                    if (current == null || kotlin.math.abs(current - filter.gainDb) > 0.05) {
                        gainInput = "%.1f".format(Locale.ROOT, filter.gainDb)
                    }
                }

                var qInput by remember { mutableStateOf("%.2f".format(Locale.ROOT, filter.q)) }
                LaunchedEffect(filter.q) {
                    val current = qInput.toDoubleOrNull()
                    if (current == null || kotlin.math.abs(current - filter.q) > 0.005) {
                        qInput = "%.2f".format(Locale.ROOT, filter.q)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = freqInput,
                        onValueChange = { str ->
                            if (str.isEmpty() || str.matches(Regex("^\\d*$"))) {
                                freqInput = str
                                str.toDoubleOrNull()?.let {
                                    if (it in 20.0..maxHz) onChange(filter.copy(frequencyHz = PeqMath.roundTo(it, 1.0)))
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.autoeq_freq_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = if (filter.type.hasGain) ImeAction.Next else ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = {
                                val fVal = freqInput.toDoubleOrNull()?.coerceIn(20.0, maxHz) ?: filter.frequencyHz
                                onChange(filter.copy(frequencyHz = PeqMath.roundTo(fVal, 1.0)))
                                freqInput = fVal.roundToInt().toString()
                            },
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (filter.type.hasGain) {
                        OutlinedTextField(
                            value = gainInput,
                            onValueChange = { str ->
                                if (str.isEmpty() || str == "-" || str.matches(Regex("^-?\\d*\\.?\\d*$"))) {
                                    gainInput = str
                                    str.toDoubleOrNull()?.let {
                                        if (it in -24.0..24.0) onChange(filter.copy(gainDb = PeqMath.roundTo(it, 0.1)))
                                    }
                                }
                            },
                            label = { Text(stringResource(R.string.autoeq_gain_label)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
                            keyboardActions = KeyboardActions(
                                onNext = {
                                    val gVal = gainInput.toDoubleOrNull()?.coerceIn(-20.0, 20.0) ?: filter.gainDb
                                    onChange(filter.copy(gainDb = PeqMath.roundTo(gVal, 0.1)))
                                    gainInput = "%.1f".format(Locale.ROOT, gVal)
                                },
                            ),
                            textStyle = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        value = qInput,
                        onValueChange = { str ->
                            if (str.isEmpty() || str.matches(Regex("^\\d*\\.?\\d*$"))) {
                                qInput = str
                                str.toDoubleOrNull()?.let {
                                    if (it in 0.05..20.0) onChange(filter.copy(q = PeqMath.roundTo(it, 0.01)))
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.autoeq_q_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                val qVal = qInput.toDoubleOrNull()?.coerceIn(0.1, 10.0) ?: filter.q
                                onChange(filter.copy(q = PeqMath.roundTo(qVal, 0.01)))
                                qInput = "%.2f".format(Locale.ROOT, qVal)
                            },
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
                LogSlider(
                    label = stringResource(R.string.autoeq_frequency),
                    value = filter.frequencyHz,
                    min = 20.0,
                    max = maxHz,
                    format = { formatHz(it) },
                    onCommit = { onChange(filter.copy(frequencyHz = PeqMath.roundTo(it, 1.0))) },
                )
                if (filter.type.hasGain) {
                    var gain by remember(filter.gainDb) { mutableFloatStateOf(filter.gainDb.toFloat()) }
                    Row {
                        Text(stringResource(R.string.autoeq_gain), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text("%+.1f dB".format(Locale.ROOT, gain), style = MaterialTheme.typography.labelMedium)
                    }
                    Slider(
                        value = gain,
                        onValueChange = { gain = PeqMath.roundTo(it.toDouble(), 0.1).toFloat() },
                        onValueChangeFinished = { onChange(filter.copy(gainDb = gain.toDouble())) },
                        valueRange = -20f..20f,
                    )
                }
                LogSlider(
                    label = stringResource(R.string.autoeq_q),
                    value = filter.q,
                    min = 0.1,
                    max = 10.0,
                    format = { "%.2f".format(Locale.ROOT, it) },
                    onCommit = { onChange(filter.copy(q = PeqMath.roundTo(it, 0.01))) },
                )
                TextButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.autoeq_remove_filter))
                }
            }
        }
    }
}

@Composable
private fun LogSlider(
    label: String,
    value: Double,
    min: Double,
    max: Double,
    format: (Double) -> String,
    onCommit: (Double) -> Unit,
) {
    val lnMin = ln(min)
    val lnMax = ln(max)
    var position by remember(value) {
        mutableFloatStateOf(((ln(value.coerceIn(min, max)) - lnMin) / (lnMax - lnMin)).toFloat())
    }
    val current = kotlin.math.exp(lnMin + position * (lnMax - lnMin))
    Row {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(format(current), style = MaterialTheme.typography.labelMedium)
    }
    Slider(
        modifier = Modifier.semantics { contentDescription = label },
        value = position,
        onValueChange = { position = it },
        onValueChangeFinished = { onCommit(current) },
    )
}

private fun summary(f: PeqFilter): String = buildString {
    append(f.type.code)
    append(" \u2022 ")
    append(formatHz(f.frequencyHz))
    if (f.type.hasGain) append(" \u2022 %+.1f dB".format(Locale.ROOT, f.gainDb))
    append(" \u2022 Q %.2f".format(Locale.ROOT, f.q))
}

private fun formatHz(hz: Double): String =
    if (hz >= 1000) "%.2f kHz".format(Locale.ROOT, hz / 1000.0).replace(".00", "") else "${hz.roundToInt()} Hz"

/**
 * Correction curve (always) plus, when the lab published its measurement:
 * raw response, chosen target and the corrected result.
 */
@Composable
private fun ResponseChart(profile: SoundProfile, rate: Double, measurement: AutoEqMeasurement?, targetDelta: List<Double>?) {
    val eqColor = MaterialTheme.colorScheme.primary
    val rawColor = MaterialTheme.colorScheme.outline
    val targetColor = MaterialTheme.colorScheme.tertiary
    val resultColor = MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val grid = PeqMath.LOG_GRID

    val state = profile.correction
    val curves by produceState<ChartData?>(null, profile, measurement, rate, targetDelta) {
        if (measurement == null && value?.series != null) value = null
        value = withContext(Dispatchers.Default) {
            val filters = profile.filters()
            fun correction(f: Double) = PeqMath.filtersDb(filters, f, rate)
            val eq = grid.map(::correction)
            val m = measurement ?: return@withContext ChartData(eq)
            val target = m.frequencies.indices.map { i ->
                val f = m.frequencies[i]
                m.target[i] + (targetDelta?.let { interpolate(grid, it, f) } ?: 0.0) +
                    PeqMath.bassShelfDb(state.bassDb, f) + PeqMath.tiltDb(state.tiltDbPerOctave, f)
            }
            val corrected = m.frequencies.indices.map { i -> m.raw[i] + correction(m.frequencies[i]) }
            ChartData(eq, m.frequencies, Triple(m.raw.toList(), target, corrected))
        }
    }
    val data = curves ?: return
    val reduceMotion = rememberAudioReduceMotion()
    var prevEq by remember { mutableStateOf(data.eq) }
    var targetEq by remember { mutableStateOf(data.eq) }
    val morph = remember { Animatable(1f) }
    LaunchedEffect(data.eq, reduceMotion) {
        if (data.eq != targetEq) {
            prevEq = targetEq
            targetEq = data.eq
            if (reduceMotion) {
                morph.snapTo(1f)
            } else {
                morph.snapTo(0f)
                morph.animateTo(1f, ExpressiveMotion.effectsDefault())
            }
        }
    }
    val series = data.series
    val eqSummary = remember(profile.name, targetEq) {
        val lo = targetEq.minOrNull()?.let { "%.1f".format(Locale.ROOT, it) } ?: "0.0"
        val hi = targetEq.maxOrNull()?.let { "%+.1f".format(Locale.ROOT, it) } ?: "+0.0"
        "Frequency response curve for ${profile.name}, range $lo to $hi dB"
    }
    Canvas(modifier = Modifier.fillMaxWidth().height(200.dp).semantics { contentDescription = eqSummary }) {
        val t = morph.value.coerceIn(0f, 1f)
        val eqCurve = if (prevEq.size == targetEq.size && t < 1f) {
            List(targetEq.size) { i -> prevEq[i] + (targetEq[i] - prevEq[i]) * t }
        } else {
            targetEq
        }
        val values = buildList {
            addAll(eqCurve)
            series?.let { (raw, target, corrected) ->
                addAll(raw)
                addAll(target.filter { !it.isNaN() })
                addAll(corrected)
            }
        }.filter { it.isFinite() }
        val top = ((values.maxOrNull() ?: 6.0).coerceAtLeast(6.0) + 2.0).coerceAtMost(30.0)
        val bottom = ((values.minOrNull() ?: -6.0).coerceAtMost(-6.0) - 2.0).coerceAtLeast(-30.0)
        val logMin = log10(20.0)
        val logMax = log10(20_000.0)
        fun x(f: Double) = ((log10(f) - logMin) / (logMax - logMin) * size.width).toFloat()
        fun y(db: Double) = ((top - db) / (top - bottom) * size.height).toFloat()

        listOf(100.0, 1000.0, 10_000.0).forEach { f ->
            drawLine(gridColor, Offset(x(f), 0f), Offset(x(f), size.height), strokeWidth = 1f)
        }
        drawLine(gridColor, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), strokeWidth = 1.5f)

        fun drawSeries(freqs: DoubleArray, values: List<Double>, color: Color, width: Float, dashed: Boolean = false) {
            val path = Path()
            var started = false
            freqs.indices.forEach { i ->
                val v = values.getOrNull(i) ?: return@forEach
                if (!v.isFinite() || freqs[i] < 20.0 || freqs[i] > 20_000.0) return@forEach
                val px = x(freqs[i])
                val py = y(v)
                if (!started) {
                    path.moveTo(px, py)
                    started = true
                } else {
                    path.lineTo(px, py)
                }
            }
            drawPath(
                path,
                color,
                style = Stroke(width = width, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null),
            )
        }

        series?.let { (raw, target, corrected) ->
            val freqs = data.frequencies
            drawSeries(freqs, raw, rawColor, 2f)
            drawSeries(freqs, target, targetColor, 2.5f, dashed = true)
            drawSeries(freqs, corrected, resultColor, 2.5f)
        }
        drawSeries(grid, eqCurve, eqColor, 4f)
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("20 Hz", "100", "1k", "10k", "20 kHz").forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Legend(stringResource(R.string.autoeq_legend_eq), eqColor)
        if (series != null) {
            Legend(stringResource(R.string.autoeq_legend_raw), rawColor)
            Legend(stringResource(R.string.autoeq_legend_target), targetColor)
            Legend(stringResource(R.string.autoeq_legend_result), resultColor)
        }
    }
}

private data class ChartData(
    val eq: List<Double>,
    val frequencies: DoubleArray = doubleArrayOf(),
    val series: Triple<List<Double>, List<Double>, List<Double>>? = null,
)

@Composable
private fun Legend(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(10.dp)) { drawCircle(color) }
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

private fun interpolate(grid: DoubleArray, values: List<Double>, f: Double): Double {
    if (values.isEmpty()) return 0.0
    if (f <= grid.first()) return values.first()
    if (f >= grid.last()) return values.last()
    val position = ln(f / grid.first()) / ln(2.0) * 12.0
    val i = position.toInt().coerceIn(0, values.size - 2)
    val t = position - i
    return values[i] + (values[i + 1] - values[i]) * t
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchSheet(viewModel: AutoEqViewModel, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val indexState by viewModel.indexState.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.loadIndex() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.autoeq_search_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { viewModel.query.value = it },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.autoeq_search_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Choose the exact model, generation and measurement. If absent, use manual EQ.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            when (indexState) {
                AutoEqViewModel.IndexState.LOADING -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.autoeq_search_loading), style = MaterialTheme.typography.bodySmall)
                }
                AutoEqViewModel.IndexState.ERROR -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.autoeq_search_error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.loadIndex(force = true) }) { Text(stringResource(R.string.autoeq_retry)) }
                }
                else -> Unit
            }
            if (busy) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                items(results, key = { it.encodedPath }) { entry ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !busy) { viewModel.select(entry, onDone = onDismiss) }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(entry.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(entry.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                }
            }
            if (query.isNotBlank() && results.isEmpty() && indexState == AutoEqViewModel.IndexState.READY) {
                Text(
                    stringResource(R.string.autoeq_search_empty),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ImportPeqDialog(
    onDismiss: () -> Unit,
    onImport: suspend (String) -> Boolean,
) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(false) }
    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            pending = true
            try {
                text = withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                        val buffer = CharArray(ProfileExchange.MAX_CHARS + 1)
                        var length = 0
                        while (length < buffer.size) {
                            val read = reader.read(buffer, length, buffer.size - length)
                            if (read <= 0) break
                            length += read
                        }
                        require(length <= ProfileExchange.MAX_CHARS)
                        String(buffer, 0, length)
                    }
                }
                error = false
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                error = true
            } finally {
                pending = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.autoeq_import_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            clipboardManager.getText()?.text?.let { clipText ->
                                text = clipText.take(ProfileExchange.MAX_CHARS + 1)
                                error = false
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.autoeq_import_clipboard), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { com.lastwave.app.ui.common.launchSafely(filePickerLauncher, "*/*", context) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.autoeq_import_file), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it.take(ProfileExchange.MAX_CHARS + 1)
                        error = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 220.dp),
                    placeholder = { Text(stringResource(R.string.autoeq_import_hint)) },
                    isError = error,
                    supportingText = if (error) {
                        { Text(stringResource(R.string.autoeq_import_error), color = MaterialTheme.colorScheme.error) }
                    } else null,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    pending = true
                    scope.launch {
                        if (onImport(text)) onDismiss() else error = true
                        pending = false
                    }
                },
                enabled = text.isNotBlank() && !pending,
            ) {
                Text(stringResource(R.string.autoeq_import_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
