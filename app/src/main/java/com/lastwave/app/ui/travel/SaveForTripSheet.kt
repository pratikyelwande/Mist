package com.lastwave.app.ui.travel

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lastwave.app.R
import com.lastwave.app.data.travel.TravelExpiryCalculator
import com.lastwave.app.data.travel.TravelQualityPolicy
import com.lastwave.app.data.travel.TravelRepository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private val STORAGE_CAP_PRESETS = listOf(
    512L * 1024L * 1024L,
    1024L * 1024L * 1024L,
    2L * 1024L * 1024L * 1024L,
    4L * 1024L * 1024L * 1024L,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveForTripSheet(
    playlistId: Long? = null,
    offlinePlaylistId: String? = null,
    singleTrack: com.lastwave.app.data.generate.GeneratedTrack? = null,
    initialTitle: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    viewModel: TravelViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoadingPreview.collectAsStateWithLifecycle()
    val loadError by viewModel.loadError.collectAsStateWithLifecycle()
    val toast by viewModel.toastMessage.collectAsStateWithLifecycle()
    val zone = remember { ZoneId.systemDefault() }
    val startNow = remember { Instant.ofEpochMilli(viewModel.nowMs()).atZone(zone) }

    var tripName by remember(initialTitle) { mutableStateOf(initialTitle) }
    var useThreeDayPreset by remember { mutableStateOf(true) }
    var endDate by remember { mutableStateOf(startNow.toLocalDate().plusDays(3)) }
    var endTime by remember { mutableStateOf(LocalTime.of(startNow.hour, (startNow.minute / 5) * 5)) }
    var wifiOnly by remember { mutableStateOf(true) }
    var storageCapBytes by remember { mutableLongStateOf(TravelRepository.DEFAULT_STORAGE_CAP_BYTES) }
    var qualityPolicy by remember { mutableStateOf(TravelQualityPolicy.ORIGINAL_BEST) }
    var lossyFallbackAccepted by remember { mutableStateOf(false) }

    LaunchedEffect(playlistId, offlinePlaylistId, singleTrack, storageCapBytes, qualityPolicy) {
        viewModel.loadPreview(singleTrack, offlinePlaylistId, playlistId, storageCapBytes, qualityPolicy)
    }

    LaunchedEffect(toast) {
        toast?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.dismissToast()
        }
    }

    val computedExpiresAtMs = remember(useThreeDayPreset, endDate, endTime, zone) {
        if (useThreeDayPreset) {
            TravelExpiryCalculator.computePresetExpiresAtMs(viewModel.nowMs(), days = 3, endTime = endTime, zoneId = zone)
        } else {
            TravelExpiryCalculator.computeExplicitExpiresAtMs(endDate, endTime, zone)
        }
    }
    val isFutureDeadline = computedExpiresAtMs > viewModel.nowMs()
    val deadlineLabel = remember(computedExpiresAtMs, zone) {
        TravelExpiryCalculator.formatDeadline(computedExpiresAtMs, zone.id)
    }

    ModalBottomSheet(onDismissRequest = {
        viewModel.clearPreview()
        onDismiss()
    }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.travel_save_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )

            OutlinedTextField(
                value = tripName,
                onValueChange = { tripName = it },
                label = { Text(stringResource(R.string.travel_trip_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text = stringResource(R.string.travel_expiry_section),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = useThreeDayPreset,
                    onClick = { useThreeDayPreset = true },
                    label = { Text(stringResource(R.string.travel_three_days)) },
                )
                FilterChip(
                    selected = !useThreeDayPreset,
                    onClick = {
                        useThreeDayPreset = false
                        DatePickerDialog(
                            context,
                            { _, y, m, d -> endDate = LocalDate.of(y, m + 1, d) },
                            endDate.year,
                            endDate.monthValue - 1,
                            endDate.dayOfMonth,
                        ).show()
                    },
                    label = { Text(stringResource(R.string.travel_pick_date)) },
                )
                OutlinedButton(
                    onClick = {
                        TimePickerDialog(
                            context,
                            { _, h, min -> endTime = LocalTime.of(h, min) },
                            endTime.hour,
                            endTime.minute,
                            DateFormat.is24HourFormat(context),
                        ).show()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(String.format("%02d:%02d", endTime.hour, endTime.minute))
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.travel_deadline_preview, deadlineLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (isFutureDeadline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                if (!isFutureDeadline) {
                    Text(
                        text = stringResource(R.string.travel_past_deadline_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = stringResource(R.string.travel_cleanup_honest_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.travel_wifi_only), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.travel_wifi_only_sub),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
            }

            Text(
                text = stringResource(R.string.travel_storage_cap),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                STORAGE_CAP_PRESETS.forEach { cap ->
                    FilterChip(
                        selected = storageCapBytes == cap,
                        onClick = { storageCapBytes = cap },
                        label = { Text(formatBytes(cap)) },
                    )
                }
            }

            val currentPreview = preview
            if (currentPreview?.hasMultipleQualities == true) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TravelQualityPolicy.entries.forEach { policy ->
                        FilterChip(
                            selected = qualityPolicy == policy,
                            onClick = {
                                qualityPolicy = policy
                                lossyFallbackAccepted = policy == TravelQualityPolicy.DATA_SAVER
                            },
                            label = { Text(policy.label) },
                        )
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.travel_quality_original_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when {
                isLoading -> Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                ) { CircularProgressIndicator() }
                currentPreview != null -> {
                    val p = currentPreview
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(
                                R.string.travel_preview_counts,
                                p.alreadyLocalRefCount,
                                p.eligibleManagedCount,
                                p.unavailableCount,
                                p.unsupportedCount,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(
                                R.string.travel_storage_summary,
                                if (p.hasUnknownDownloadSize) stringResource(R.string.travel_size_unknown)
                                else formatBytes(p.estimatedManagedBytes),
                                formatBytes(p.freeBytes),
                                formatBytes(p.safetyMarginBytes),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (p.losslessUnavailableCount > 0 && qualityPolicy == TravelQualityPolicy.ORIGINAL_BEST) {
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.travel_lossless_unavailable_prompt, p.losslessUnavailableCount),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                )
                                Switch(
                                    checked = lossyFallbackAccepted,
                                    onCheckedChange = { lossyFallbackAccepted = it },
                                )
                            }
                        }
                        val hasStartableTracks = (p.playableNowCount + p.eligibleManagedCount) > 0
                        if (!hasStartableTracks) {
                            Text(
                                text = stringResource(R.string.travel_no_ready_tracks_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else if (p.unavailableCount > 0) {
                            Text(
                                text = stringResource(R.string.travel_phase_a_provider_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!p.fitsCap) {
                            Text(
                                text = stringResource(R.string.travel_over_cap_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (!p.fitsFreeSpace) {
                            Text(
                                text = stringResource(R.string.travel_low_storage_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
                else -> Text(
                    text = loadError ?: stringResource(R.string.travel_preview_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            val needsLossyConfirm = currentPreview != null &&
                qualityPolicy == TravelQualityPolicy.ORIGINAL_BEST &&
                currentPreview.losslessUnavailableCount > 0 &&
                !lossyFallbackAccepted

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        viewModel.clearPreview()
                        onDismiss()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.recognize_cancel))
                }
                Button(
                    onClick = {
                        viewModel.createTrip(
                            name = tripName,
                            useThreeDayPreset = useThreeDayPreset,
                            customEndDate = endDate,
                            endTime = endTime,
                            wifiOnly = wifiOnly,
                            onCreated = { onSaved() },
                        )
                    },
                    enabled = !isLoading && currentPreview?.canStart == true && isFutureDeadline &&
                        currentPreview.qualityPolicy == qualityPolicy && currentPreview.storageCapBytes == storageCapBytes &&
                        !needsLossyConfirm,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.travel_start_button))
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
