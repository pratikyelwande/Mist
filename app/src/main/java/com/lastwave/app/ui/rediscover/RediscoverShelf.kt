package com.lastwave.app.ui.rediscover

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lastwave.app.R
import com.lastwave.app.data.rediscover.RediscoverTrack
import com.lastwave.app.data.rediscover.RediscoverUiState
import com.lastwave.app.ui.common.ArtworkImage
import com.lastwave.app.ui.feed.FeedSectionHeader
import com.lastwave.app.ui.feed.HomeContainerSection
import com.lastwave.app.util.ArtistHelper
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val dateFormatter: DateTimeFormatter by lazy {
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
}

internal fun formatRediscoverDate(millis: Long): String =
    if (millis <= 0L) "Not played yet"
    else Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFormatter)

@Composable
fun RediscoverShelf(
    shape: RoundedCornerShape,
    onSeeAll: () -> Unit,
    onLongClickHeader: () -> Unit,
    viewModel: RediscoverViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val shelfTracks = (state as? RediscoverUiState.Ready)?.snapshot?.shelf.orEmpty()

    HomeContainerSection(shape = shape) {
        FeedSectionHeader(
            title = stringResource(R.string.rediscover_title),
            subtitle = when (state) {
                is RediscoverUiState.Ready -> stringResource(R.string.rediscover_shelf_sub, state.window.days)
                else -> stringResource(R.string.rediscover_empty_sub)
            },
            onAddToQueueClick = shelfTracks.takeIf { it.isNotEmpty() }?.let { { viewModel.enqueueAll(it) } },
            onActionClick = onSeeAll,
            onLongClick = onLongClickHeader,
        )

        when (val current = state) {
            is RediscoverUiState.Loading -> {
                RediscoverLoadingRow()
            }
            is RediscoverUiState.Error -> {
                val cached = current.cachedSnapshot?.shelf.orEmpty()
                if (cached.isNotEmpty()) {
                    RediscoverShelfBody(
                        tracks = cached,
                        isOnline = current.isOnline,
                        onPlayAll = { viewModel.playAll(cached, shuffle = false) },
                        onShuffle = { viewModel.playAll(cached, shuffle = true) },
                        onQueue = { viewModel.enqueueAll(cached) },
                        onTrackClick = viewModel::playTrack,
                        onHide = viewModel::hideSong,
                        onSnooze = viewModel::snooze30Days,
                        onNotInterested = viewModel::notInterested,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        current.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = viewModel::refresh) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.feed_retry))
                    }
                }
            }
            is RediscoverUiState.Empty -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Rounded.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.rediscover_empty_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = if (current.unplayedFavorites.isNotEmpty()) {
                                    "${current.reason} ${current.unplayedFavorites.size} unplayed favourites are waiting under See all."
                                } else current.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            is RediscoverUiState.Ready -> {
                RediscoverShelfBody(
                    tracks = current.snapshot.shelf,
                    isOnline = current.isOnline,
                    onPlayAll = { viewModel.playAll(current.snapshot.shelf, shuffle = false) },
                    onShuffle = { viewModel.playAll(current.snapshot.shelf, shuffle = true) },
                    onQueue = { viewModel.enqueueAll(current.snapshot.shelf) },
                    onTrackClick = viewModel::playTrack,
                    onHide = viewModel::hideSong,
                    onSnooze = viewModel::snooze30Days,
                    onNotInterested = viewModel::notInterested,
                )
            }
        }
    }
}

@Composable
private fun RediscoverShelfBody(
    tracks: List<RediscoverTrack>,
    isOnline: Boolean,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onQueue: () -> Unit,
    onTrackClick: (RediscoverTrack) -> Unit,
    onHide: (RediscoverTrack) -> Unit,
    onSnooze: (RediscoverTrack) -> Unit,
    onNotInterested: (RediscoverTrack) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(
            onClick = onPlayAll,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.feed_play_all), maxLines = 1)
        }
        OutlinedButton(
            onClick = onShuffle,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.feed_shuffle), maxLines = 1)
        }
        IconButton(onClick = onQueue, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.AutoMirrored.Rounded.PlaylistAdd,
                contentDescription = stringResource(R.string.rediscover_add_queue_cd),
            )
        }
        if (!isOnline) {
            Icon(
                Icons.Rounded.WifiOff,
                contentDescription = stringResource(R.string.rediscover_offline_cd),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }

    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
    ) {
        items(tracks, key = { it.id }) { track ->
            RediscoverCard(
                track = track,
                isOnline = isOnline,
                onClick = { onTrackClick(track) },
                onHide = { onHide(track) },
                onSnooze = { onSnooze(track) },
                onNotInterested = { onNotInterested(track) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RediscoverCard(
    track: RediscoverTrack,
    isOnline: Boolean,
    onClick: () -> Unit,
    onHide: () -> Unit,
    onSnooze: () -> Unit,
    onNotInterested: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val playableNow = isOnline || track.isPlayableOffline

    Column(
        modifier = Modifier
            .width(156.dp)
            .alpha(if (playableNow) 1f else 0.62f)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuOpen = true
                },
            ),
    ) {
        Box(modifier = Modifier.size(156.dp).clip(RoundedCornerShape(14.dp))) {
            ArtworkImage(
                name = track.title,
                artist = ArtistHelper.primaryArtist(track.artist),
                embeddedUrl = track.artworkUrl,
                fallbackIcon = Icons.Rounded.MusicNote,
                modifier = Modifier.fillMaxSize(),
            )
            if (track.isPlayableOffline) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.88f),
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            Icons.Rounded.OfflinePin,
                            contentDescription = "Playable offline",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp),
                        )
                        Text("Offline", style = MaterialTheme.typography.labelSmall)
                    }
                }
            } else if (!isOnline) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.88f),
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                ) {
                    Text(
                        "Internet required",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Box(modifier = Modifier.align(Alignment.TopEnd)) {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.feed_more_cd, track.title),
                        tint = androidx.compose.ui.graphics.Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
                RediscoverTrackMenu(
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    onHide = { menuOpen = false; onHide() },
                    onSnooze = { menuOpen = false; onSnooze() },
                    onNotInterested = { menuOpen = false; onNotInterested() },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            track.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            ArtistHelper.primaryArtist(track.artist),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            track.reason,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (track.lastPlayedAtMillis > 0L) {
            Text(
                "${track.playCount} plays · ${formatRediscoverDate(track.lastPlayedAtMillis)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun RediscoverTrackMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onHide: () -> Unit,
    onSnooze: () -> Unit,
    onNotInterested: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text("Hide song") },
            leadingIcon = { Icon(Icons.Rounded.VisibilityOff, contentDescription = null) },
            onClick = onHide,
        )
        DropdownMenuItem(
            text = { Text("Snooze 30 days") },
            leadingIcon = { Icon(Icons.Rounded.Snooze, contentDescription = null) },
            onClick = onSnooze,
        )
        DropdownMenuItem(
            text = { Text("Not interested") },
            leadingIcon = { Icon(Icons.Rounded.Block, contentDescription = null) },
            onClick = onNotInterested,
        )
    }
}

@Composable
private fun RediscoverLoadingRow() {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(4) {
            Column(Modifier.width(156.dp)) {
                Box(
                    Modifier
                        .size(156.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)),
                )
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .fillMaxWidth(0.8f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f)),
                )
            }
        }
    }
}
