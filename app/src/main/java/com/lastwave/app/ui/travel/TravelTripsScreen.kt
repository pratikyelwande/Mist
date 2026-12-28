package com.lastwave.app.ui.travel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lastwave.app.R
import com.lastwave.app.data.travel.TravelExpiryCalculator
import com.lastwave.app.data.travel.TravelTripEntity
import com.lastwave.app.data.travel.TravelTripStatus
import com.lastwave.app.data.travel.TravelTripTrackWithAsset
import com.lastwave.app.ui.player.LocalMusicPlayer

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
    val toast by viewModel.toastMessage.collectAsStateWithLifecycle()

    LaunchedEffect(toast) {
        toast?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.dismissToast()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = selectedDetail?.trip?.name ?: stringResource(R.string.travel_mode_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selectedId != null) viewModel.selectTrip(null) else onBack()
                    }) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.pd_back_cd),
                        )
                    }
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
        },
    ) { padding ->
        val detail = selectedDetail
        if (detail != null) {
            TripDetailContent(
                modifier = Modifier.fillMaxSize().padding(padding),
                trip = detail.trip,
                tracks = detail.tracks,
                playableNow = detail.playableNowCount,
                managedBytes = detail.totalManagedBytes,
                summary = viewModel.parseSummary(detail.trip.lastCleanupSummaryJson),
                onPlayOffline = {
                    viewModel.playTrip(detail.trip.tripId) { label, queue ->
                        musicPlayer.playQueue(queue, startIndex = 0, sourceLabel = label)
                    }
                },
                onPause = { viewModel.pauseTrip(detail.trip.tripId) },
                onResume = { viewModel.resumeTrip(detail.trip.tripId) },
                onExtend = { viewModel.extendTripOneDay(detail.trip) },
                onEndEarly = { viewModel.endTripEarly(detail.trip.tripId) },
                onCancel = { viewModel.cancelTrip(detail.trip.tripId) },
                onKeepAllOffline = { viewModel.keepTripOffline(detail.trip.tripId) },
                onKeepTrackOffline = { pos -> viewModel.keepTrackOffline(detail.trip.tripId, pos) },
                onPrioritize = { pos -> viewModel.prioritizeTrack(detail.trip.tripId, pos) },
            )
        } else if (trips.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(R.string.travel_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.travel_empty_sub),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                items(trips, key = { it.tripId }) { trip ->
                    val deadline = TravelExpiryCalculator.formatDeadline(trip.expiresAtMs, trip.displayTimeZoneId)
                    val summary = viewModel.parseSummary(trip.lastCleanupSummaryJson)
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
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = trip.status,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (trip.status == TravelTripStatus.ACTIVE.name) {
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
                                text = stringResource(
                                    R.string.travel_cleanup_summary_line,
                                    summary.removedAssets,
                                    formatBytes(summary.freedBytes),
                                ),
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

@Composable
private fun TripDetailContent(
    modifier: Modifier,
    trip: TravelTripEntity,
    tracks: List<TravelTripTrackWithAsset>,
    playableNow: Int,
    managedBytes: Long,
    summary: com.lastwave.app.data.travel.TravelCleanupSummary?,
    onPlayOffline: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onExtend: () -> Unit,
    onEndEarly: () -> Unit,
    onCancel: () -> Unit,
    onKeepAllOffline: () -> Unit,
    onKeepTrackOffline: (Int) -> Unit,
    onPrioritize: (Int) -> Unit,
) {
    val isActive = trip.status in setOf(
        TravelTripStatus.PREPARING.name,
        TravelTripStatus.ACTIVE.name,
        TravelTripStatus.PAUSED.name,
    )
    val deadline = TravelExpiryCalculator.formatDeadline(trip.expiresAtMs, trip.displayTimeZoneId)

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "${trip.status} · $playableNow / ${tracks.size} playable offline",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.travel_expires_at, deadline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Managed storage: ${formatBytes(managedBytes)} · Wi-Fi only: ${if (trip.wifiOnly) "Yes" else "No"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (summary != null) {
                    Text(
                        text = stringResource(
                            R.string.travel_cleanup_summary_line,
                            summary.removedAssets,
                            formatBytes(summary.freedBytes),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isActive && playableNow > 0) {
                    Button(onClick = onPlayOffline, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Text(stringResource(R.string.travel_play_offline), modifier = Modifier.padding(start = 4.dp))
                    }
                }
                if (trip.status == TravelTripStatus.ACTIVE.name) {
                    OutlinedButton(onClick = onPause, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Pause, contentDescription = null)
                        Text(stringResource(R.string.travel_pause), modifier = Modifier.padding(start = 4.dp))
                    }
                } else if (trip.status == TravelTripStatus.PAUSED.name) {
                    OutlinedButton(onClick = onResume, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.travel_resume))
                    }
                }
            }
        }
        if (isActive || trip.status == TravelTripStatus.EXPIRED.name) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onExtend, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Schedule, contentDescription = null)
                        Text(stringResource(R.string.travel_extend_day), modifier = Modifier.padding(start = 4.dp))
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
        }
        item { HorizontalDivider() }
        items(tracks, key = { "${it.track.tripId}:${it.track.position}" }) { row ->
            val asset = row.asset
            val codecLine = listOfNotNull(
                asset?.codec,
                asset?.bitDepth?.let { "$it-bit" },
                asset?.sampleRateHz?.let { "${it / 1000.0} kHz" },
            ).joinToString(" · ")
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
                            append(row.track.itemStatus)
                            if (row.track.keptOffline || asset?.permanentKeep == true) append(" · Kept")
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
                if (isActive && !row.isPlayableNow) {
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
