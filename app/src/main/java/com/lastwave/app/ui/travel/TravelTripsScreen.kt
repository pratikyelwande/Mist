package com.lastwave.app.ui.travel

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Luggage
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lastwave.app.R
import com.lastwave.app.data.travel.TravelCleanupSummary
import com.lastwave.app.data.travel.TravelExpiryCalculator
import com.lastwave.app.data.travel.TravelTrackStatus
import com.lastwave.app.data.travel.TravelTripDetail
import com.lastwave.app.data.travel.TravelTripStatus
import com.lastwave.app.ui.common.ExpressiveHeader
import com.lastwave.app.ui.common.adaptiveContentWidth
import com.lastwave.app.ui.player.LocalMiniPlayerScrollClearance
import com.lastwave.app.ui.player.LocalMusicPlayer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TravelTripsScreen(
    onBack: () -> Unit,
    viewModel: TravelViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val musicPlayer = LocalMusicPlayer.current
    val trips by viewModel.trips.collectAsStateWithLifecycle()
    val selectedId by viewModel.selectedTripId.collectAsStateWithLifecycle()
    val selectedDetail by viewModel.selectedTripDetail.collectAsStateWithLifecycle()
    val loadError by viewModel.loadError.collectAsStateWithLifecycle()
    val toast by viewModel.toastMessage.collectAsStateWithLifecycle()
    val bottomClearance = LocalMiniPlayerScrollClearance.current

    var pendingConfirmAction by remember { mutableStateOf<Pair<String, String>?>(null) }

    BackHandler(enabled = selectedId != null) {
        viewModel.selectTrip(null)
    }

    LaunchedEffect(toast) {
        toast?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.dismissToast()
        }
    }

    pendingConfirmAction?.let { (action, tripId) ->
        val isCancel = action == "cancel"
        AlertDialog(
            onDismissRequest = { pendingConfirmAction = null },
            title = {
                Text(
                    stringResource(
                        if (isCancel) R.string.travel_confirm_cancel_title else R.string.travel_confirm_end_title,
                    ),
                )
            },
            text = { Text(stringResource(R.string.travel_confirm_end_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingConfirmAction = null
                        if (isCancel) viewModel.cancelTrip(tripId) else viewModel.endTripEarly(tripId)
                    },
                ) {
                    Text(stringResource(if (isCancel) R.string.recognize_cancel else R.string.travel_end_early))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmAction = null }) {
                    Text(stringResource(R.string.travel_keep_trip))
                }
            },
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .adaptiveContentWidth(maxWidth = 860.dp)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            ExpressiveHeader(
                title = selectedDetail?.trip?.name ?: stringResource(R.string.travel_mode_title),
                subtitle = if (selectedDetail == null) {
                    stringResource(R.string.travel_header_sub)
                } else {
                    statusLabel(selectedDetail!!.trip.status)
                },
                onBack = {
                    if (selectedId != null) viewModel.selectTrip(null) else onBack()
                },
                actions = {
                    if (selectedId == null) {
                        TextButton(
                            onClick = viewModel::reconcileNow,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.travel_check_expiry))
                        }
                    }
                },
            )

            val detail = selectedDetail
            val contentModifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))

            if (detail != null) {
                TripDetailContent(
                    modifier = contentModifier,
                    detail = detail,
                    bottomPadding = bottomClearance,
                    summary = viewModel.parseSummary(detail.trip.lastCleanupSummaryJson),
                    onPlayOffline = {
                        viewModel.playTrip(detail.trip.tripId) { label, queue ->
                            musicPlayer.playQueue(queue, startIndex = 0, sourceLabel = label)
                        }
                    },
                    onPause = { viewModel.pauseTrip(detail.trip.tripId) },
                    onResume = { viewModel.resumeTrip(detail.trip.tripId) },
                    onRetryFailed = { viewModel.retryFailedTracks(detail.trip.tripId) },
                    onExtendOneDay = { viewModel.extendTripOneDay(detail.trip) },
                    onExtendCustom = {
                        val zone = runCatching { ZoneId.of(detail.trip.displayTimeZoneId) }.getOrElse { ZoneId.systemDefault() }
                        val current = Instant.ofEpochMilli(maxOf(detail.trip.expiresAtMs, viewModel.nowMs())).atZone(zone)
                        DatePickerDialog(
                            context,
                            { _, y, m, d ->
                                val pickedDate = LocalDate.of(y, m + 1, d)
                                TimePickerDialog(
                                    context,
                                    { _, h, min -> viewModel.extendTripTo(detail.trip, pickedDate, LocalTime.of(h, min)) },
                                    current.hour,
                                    current.minute,
                                    DateFormat.is24HourFormat(context),
                                ).show()
                            },
                            current.year,
                            current.monthValue - 1,
                            current.dayOfMonth,
                        ).show()
                    },
                    onEndEarly = { pendingConfirmAction = "end" to detail.trip.tripId },
                    onCancel = { pendingConfirmAction = "cancel" to detail.trip.tripId },
                    onRemoveHistory = { viewModel.removeEndedTrip(detail.trip.tripId) },
                    onKeepAllOffline = { viewModel.keepTripOffline(detail.trip.tripId) },
                    onKeepTrackOffline = { pos -> viewModel.keepTrackOffline(detail.trip.tripId, pos) },
                    onPrioritize = { pos -> viewModel.prioritizeTrack(detail.trip.tripId, pos) },
                )
            } else if (loadError != null && trips.isEmpty()) {
                Box(
                    modifier = contentModifier.padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.travel_load_error_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = loadError.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else if (trips.isEmpty()) {
                Box(
                    modifier = contentModifier.padding(horizontal = 28.dp, vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.size(64.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.Luggage,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(32.dp),
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.travel_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = stringResource(R.string.travel_empty_sub),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = stringResource(R.string.travel_empty_sources_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = contentModifier,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp + bottomClearance),
                ) {
                    items(trips, key = { it.tripId }) { trip ->
                        val deadline = TravelExpiryCalculator.formatDeadline(trip.expiresAtMs, trip.displayTimeZoneId)
                        val summary = viewModel.parseSummary(trip.lastCleanupSummaryJson)
                        val isActive = trip.status in ACTIVE_STATUS_NAMES
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.selectTrip(trip.tripId) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = trip.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                )
                                Text(
                                    text = statusLabel(trip.status),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                            Text(
                                text = stringResource(R.string.travel_expires_at, deadline),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (summary != null) {
                                Text(
                                    text = formatSummaryLine(summary),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripDetailContent(
    modifier: Modifier,
    detail: TravelTripDetail,
    bottomPadding: androidx.compose.ui.unit.Dp,
    summary: TravelCleanupSummary?,
    onPlayOffline: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetryFailed: () -> Unit,
    onExtendOneDay: () -> Unit,
    onExtendCustom: () -> Unit,
    onEndEarly: () -> Unit,
    onCancel: () -> Unit,
    onRemoveHistory: () -> Unit,
    onKeepAllOffline: () -> Unit,
    onKeepTrackOffline: (Int) -> Unit,
    onPrioritize: (Int) -> Unit,
) {
    val trip = detail.trip
    val tracks = detail.tracks
    val playableNow = detail.playableNowCount
    val managedBytes = detail.totalManagedBytes
    val isActive = trip.status in ACTIVE_STATUS_NAMES
    val isEnded = trip.status == TravelTripStatus.CLEANED.name || trip.status == TravelTripStatus.CANCELLED.name
    val deadline = TravelExpiryCalculator.formatDeadline(trip.expiresAtMs, trip.displayTimeZoneId)

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "${statusLabel(trip.status)} · $playableNow / ${tracks.size} playable offline",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.travel_expires_at, deadline),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    detail.transferProgressFraction?.let { fraction ->
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val progressBits = buildList {
                            if (detail.pendingDownloadCount > 0) add("${detail.pendingDownloadCount} queued")
                            if (detail.failedDownloadCount > 0) add("${detail.failedDownloadCount} failed")
                            if (detail.remainingTransferBytes > 0L) add("${formatBytes(detail.remainingTransferBytes)} remaining")
                        }.joinToString(" · ")
                        if (progressBits.isNotBlank()) {
                            Text(
                                text = progressBits,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        text = stringResource(
                            R.string.travel_storage_breakdown,
                            formatBytes(managedBytes),
                            detail.localRefCount,
                            detail.keptOfflineCount,
                            if (trip.wifiOnly) "Wi-Fi only" else "Wi-Fi or mobile",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (summary != null) {
                        Text(
                            text = formatSummaryLine(summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isActive && playableNow > 0) {
                    Button(onClick = onPlayOffline, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Text(stringResource(R.string.travel_play_offline), modifier = Modifier.padding(start = 4.dp))
                    }
                }
                if (trip.status == TravelTripStatus.ACTIVE.name || trip.status == TravelTripStatus.PREPARING.name) {
                    OutlinedButton(onClick = onPause, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Pause, contentDescription = null)
                        Text(stringResource(R.string.travel_pause), modifier = Modifier.padding(start = 4.dp))
                    }
                } else if (trip.status == TravelTripStatus.PAUSED.name) {
                    OutlinedButton(onClick = onResume, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.travel_resume))
                    }
                }
                if (isActive && detail.failedDownloadCount > 0) {
                    OutlinedButton(onClick = onRetryFailed, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Text(stringResource(R.string.travel_retry_failed), modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
        if (isActive || trip.status == TravelTripStatus.EXPIRED.name) {
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OutlinedButton(onClick = onExtendOneDay, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Schedule, contentDescription = null)
                        Text(stringResource(R.string.travel_extend_day), modifier = Modifier.padding(start = 4.dp))
                    }
                    TextButton(onClick = onExtendCustom, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.travel_pick_date))
                    }
                    if (isActive) {
                        TextButton(onClick = onEndEarly, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.travel_end_early))
                        }
                        TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = null)
                            Text(stringResource(R.string.recognize_cancel))
                        }
                    }
                }
            }
            item {
                TextButton(onClick = onKeepAllOffline, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = null)
                    Text(stringResource(R.string.travel_keep_all_offline), modifier = Modifier.padding(start = 4.dp))
                }
            }
        } else if (isEnded) {
            item {
                TextButton(onClick = onRemoveHistory, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null)
                    Text(stringResource(R.string.travel_remove_history), modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
        item { HorizontalDivider() }
        items(tracks, key = { "${it.track.tripId}:${it.track.position}" }) { row ->
            val asset = row.asset
            val codecLine = listOfNotNull(
                asset?.codec,
                asset?.bitDepth?.let { "$it-bit" },
                asset?.sampleRateHz?.let { "${it / 1000.0} kHz" },
            ).joinToString(" · ")
            val byteLine = if (row.track.itemStatus == TravelTrackStatus.PENDING.name &&
                row.track.totalBytes != null && row.track.totalBytes > 0L && row.track.bytesDownloaded > 0L
            ) {
                "${formatBytes(row.track.bytesDownloaded)} / ${formatBytes(row.track.totalBytes)}"
            } else null
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.track.trackTitle,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(row.track.trackArtist)
                            append(" · ")
                            append(row.track.itemStatus.lowercase().replaceFirstChar { it.uppercase() })
                            if (row.track.priorityRank > 0 && !row.isPlayableNow) append(" · Priority")
                            if (row.track.keptOffline || asset?.permanentKeep == true) append(" · Kept")
                            if (byteLine != null) append(" · $byteLine")
                            if (codecLine.isNotBlank()) append(" · $codecLine")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    row.track.failureReason?.takeIf(String::isNotBlank)?.let { reason ->
                        Text(
                            text = reason,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (isActive && row.track.assetId != null &&
                    (row.track.itemStatus == TravelTrackStatus.PENDING.name || row.track.itemStatus == TravelTrackStatus.FAILED.name)
                ) {
                    IconButton(onClick = { onPrioritize(row.track.position) }) {
                        Icon(
                            Icons.Rounded.PriorityHigh,
                            contentDescription = stringResource(R.string.travel_prioritize_cd),
                        )
                    }
                }
                if (row.track.assetId != null && !row.track.keptOffline) {
                    IconButton(onClick = { onKeepTrackOffline(row.track.position) }) {
                        Icon(
                            Icons.Rounded.BookmarkAdd,
                            contentDescription = stringResource(R.string.travel_keep_offline_cd),
                        )
                    }
                }
            }
        }
    }
}

private val ACTIVE_STATUS_NAMES = setOf(
    TravelTripStatus.PREPARING.name,
    TravelTripStatus.ACTIVE.name,
    TravelTripStatus.PAUSED.name,
)

@Composable
private fun statusLabel(status: String): String = stringResource(
    when (status) {
        TravelTripStatus.PREPARING.name -> R.string.travel_status_preparing
        TravelTripStatus.ACTIVE.name -> R.string.travel_status_active
        TravelTripStatus.PAUSED.name -> R.string.travel_status_paused
        TravelTripStatus.EXPIRED.name -> R.string.travel_status_expired
        TravelTripStatus.CLEANED.name -> R.string.travel_status_cleaned
        TravelTripStatus.CANCELLED.name -> R.string.travel_status_cancelled
        else -> R.string.travel_status_active
    },
)

@Composable
private fun formatSummaryLine(summary: TravelCleanupSummary): String = buildString {
    append(stringResource(R.string.travel_cleanup_summary_line, summary.removedAssets, formatBytes(summary.freedBytes)))
    if (summary.deferredInUseAssets > 0) append(" · ${summary.deferredInUseAssets} deferred (playing)")
    if (summary.missingAlreadyCount > 0) append(" · ${summary.missingAlreadyCount} already missing")
}
