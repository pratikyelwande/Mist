package com.lastwave.app.ui.rediscover

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lastwave.app.R
import com.lastwave.app.data.rediscover.RediscoverRanker
import com.lastwave.app.data.rediscover.RediscoverSort
import com.lastwave.app.data.rediscover.RediscoverTrack
import com.lastwave.app.data.rediscover.RediscoverUiState
import com.lastwave.app.data.rediscover.RediscoverWindow
import com.lastwave.app.ui.common.ArtworkImage
import com.lastwave.app.ui.common.ExpressiveHeader
import com.lastwave.app.ui.common.ExpressiveLoadingIndicator
import com.lastwave.app.ui.common.GlassHeaderLayout
import com.lastwave.app.ui.common.adaptiveContentWidth
import com.lastwave.app.ui.common.safeDrawingBottomPadding
import com.lastwave.app.ui.common.safeHorizontalContentPadding
import com.lastwave.app.ui.player.LocalMiniPlayerScrollClearance
import com.lastwave.app.util.ArtistHelper

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RediscoverScreen(
    onBack: () -> Unit,
    viewModel: RediscoverViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val ready = state as? RediscoverUiState.Ready
    val sortedAll = remember(ready?.snapshot?.allRanked, sort) {
        RediscoverRanker.sortTracks(ready?.snapshot?.allRanked.orEmpty(), sort)
    }
    val sortedOnThisDay = remember(ready?.snapshot?.onThisDay, sort) {
        RediscoverRanker.sortTracks(ready?.snapshot?.onThisDay.orEmpty(), sort)
    }
    val sortedForgottenFavorites = remember(ready?.snapshot?.forgottenFavorites, sort) {
        RediscoverRanker.sortTracks(ready?.snapshot?.forgottenFavorites.orEmpty(), sort)
    }
    val sortedOldRegulars = remember(ready?.snapshot?.oldRegulars, sort) {
        RediscoverRanker.sortTracks(ready?.snapshot?.oldRegulars.orEmpty(), sort)
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        GlassHeaderLayout(
            modifier = Modifier
                .fillMaxSize()
                .adaptiveContentWidth(maxWidth = 860.dp)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            header = { headerModifier, headerBackdrop ->
                ExpressiveHeader(
                    modifier = headerModifier,
                    backdrop = headerBackdrop,
                    title = stringResource(R.string.rediscover_title),
                    subtitle = when (val s = state) {
                        is RediscoverUiState.Ready -> "${s.snapshot.allRanked.size} tracks · last played ≥ ${s.window.days} days ago"
                        else -> stringResource(R.string.rediscover_empty_sub)
                    },
                    onBack = onBack,
                    actions = {
                        IconButton(onClick = viewModel::refresh) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Rediscover")
                        }
                    },
                )
            },
        ) { headerInset ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = headerInset)
                    .safeHorizontalContentPadding(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 32.dp + LocalMiniPlayerScrollClearance.current + safeDrawingBottomPadding(),
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!state.isOnline) {
                    item(key = "offline_banner") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.WifiOff, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(
                                    "Offline mode: showing cached Rediscover picks. Only downloaded tracks can play without internet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }
                    }
                }

                item(key = "controls") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            RediscoverWindow.entries.forEach { option ->
                                FilterChip(
                                    selected = state.window == option,
                                    onClick = { viewModel.setWindow(option) },
                                    label = { Text(option.label) },
                                )
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            RediscoverSort.entries.forEach { option ->
                                FilterChip(
                                    selected = sort == option,
                                    onClick = { viewModel.setSort(option) },
                                    label = { Text(option.label) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "Include local device plays",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = state.includeLocalHistory,
                                onCheckedChange = viewModel::setIncludeLocalHistory,
                            )
                        }
                        if (sortedAll.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = { viewModel.playAll(sortedAll, shuffle = false) }) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.feed_play_all))
                                }
                                OutlinedButton(onClick = { viewModel.playAll(sortedAll, shuffle = true) }) {
                                    Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.feed_shuffle))
                                }
                                IconButton(onClick = { viewModel.enqueueAll(sortedAll) }, modifier = Modifier.size(48.dp)) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.PlaylistAdd,
                                        contentDescription = stringResource(R.string.rediscover_add_queue_cd),
                                    )
                                }
                            }
                        }
                    }
                }

                when (val current = state) {
                    is RediscoverUiState.Loading -> {
                        item(key = "loading") {
                            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                ExpressiveLoadingIndicator()
                            }
                        }
                    }
                    is RediscoverUiState.Error -> {
                        item(key = "error") {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        current.message,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = viewModel::refresh) {
                                        Text(stringResource(R.string.feed_retry))
                                    }
                                }
                            }
                        }
                    }
                    is RediscoverUiState.Empty -> {
                        item(key = "empty") {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text(
                                        stringResource(R.string.rediscover_empty_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        current.reason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (current.unplayedFavorites.isNotEmpty()) {
                            item(key = "hdr_unplayed_empty") { GroupHeader("Unplayed favourites", "Saved favourites with no listen history yet") }
                            items(current.unplayedFavorites, key = { "unplayed_${it.id}" }) { track ->
                                RediscoverRow(track, current.isOnline, viewModel)
                            }
                        }
                    }
                    is RediscoverUiState.Ready -> {
                        val snap = current.snapshot
                        val showAllFirst = sort != RediscoverSort.BEST_MATCH
                        if (showAllFirst) {
                            item(key = "hdr_all") { GroupHeader("All Rediscover tracks", "Sorted by ${sort.label.lowercase()}") }
                            items(sortedAll, key = { "all_${it.id}" }) { track ->
                                RediscoverRow(track, current.isOnline, viewModel, Modifier.animateItem())
                            }
                        }
                        if (sortedOnThisDay.isNotEmpty()) {
                            item(key = "hdr_otd") { GroupHeader("On this day", "Songs from this date in previous years") }
                            items(sortedOnThisDay.take(10), key = { "otd_${it.id}" }) { track ->
                                RediscoverRow(track, current.isOnline, viewModel, Modifier.animateItem())
                            }
                        }
                        if (sortedForgottenFavorites.isNotEmpty()) {
                            item(key = "hdr_fav") { GroupHeader("Forgotten favourites", "Liked songs you haven't played recently") }
                            items(sortedForgottenFavorites.take(10), key = { "fav_${it.id}" }) { track ->
                                RediscoverRow(track, current.isOnline, viewModel, Modifier.animateItem())
                            }
                        }
                        if (sortedOldRegulars.isNotEmpty()) {
                            item(key = "hdr_reg") { GroupHeader("Old regulars", "Songs played across multiple days") }
                            items(sortedOldRegulars.take(10), key = { "reg_${it.id}" }) { track ->
                                RediscoverRow(track, current.isOnline, viewModel, Modifier.animateItem())
                            }
                        }
                        if (!showAllFirst) {
                            item(key = "hdr_all") { GroupHeader("All Rediscover tracks", "Sorted by ${sort.label.lowercase()}") }
                            items(sortedAll, key = { "all_${it.id}" }) { track ->
                                RediscoverRow(track, current.isOnline, viewModel, Modifier.animateItem())
                            }
                        }
                        if (snap.unplayedFavorites.isNotEmpty()) {
                            item(key = "hdr_unplayed") { GroupHeader("Unplayed favourites", "Saved favourites with no listen history yet") }
                            items(snap.unplayedFavorites, key = { "unplayed_${it.id}" }) { track ->
                                RediscoverRow(track, current.isOnline, viewModel)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RediscoverRow(
    track: RediscoverTrack,
    isOnline: Boolean,
    viewModel: RediscoverViewModel,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val playableNow = isOnline || track.isPlayableOffline

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (playableNow) 1f else 0.65f)
            .combinedClickable(
                onClick = { viewModel.playTrack(track) },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuOpen = true
                },
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(modifier = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp))) {
                ArtworkImage(
                    name = track.title,
                    artist = ArtistHelper.primaryArtist(track.artist),
                    embeddedUrl = track.artworkUrl,
                    fallbackIcon = Icons.Rounded.MusicNote,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyLarge,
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        track.reason,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (track.lastPlayedAtMillis > 0L) {
                        Text(
                            "· ${track.playCount} plays · ${formatRediscoverDate(track.lastPlayedAtMillis)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (track.isPlayableOffline) {
                        Icon(
                            Icons.Rounded.OfflinePin,
                            contentDescription = "Playable offline",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.feed_more_cd, track.title),
                    )
                }
                RediscoverTrackMenu(
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    onHide = { menuOpen = false; viewModel.hideSong(track) },
                    onSnooze = { menuOpen = false; viewModel.snooze30Days(track) },
                    onNotInterested = { menuOpen = false; viewModel.notInterested(track) },
                )
            }
        }
    }
}
