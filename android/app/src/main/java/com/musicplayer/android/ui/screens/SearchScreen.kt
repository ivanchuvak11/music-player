package com.musicplayer.android.ui.screens

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import coil.compose.AsyncImage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.download.TrackDownloadManager
import com.musicplayer.android.core.audio.areTrackIdsEqual
import com.musicplayer.android.core.audio.calculateSearchRelevanceScore
import com.musicplayer.android.core.audio.searchDeduplicationKey
import com.musicplayer.android.core.audio.toAudioTrack
import com.musicplayer.android.core.database.LocalPlaylistEntity
import com.musicplayer.android.core.network.RadioStationDto
import com.musicplayer.android.core.network.SoundCloudTrackDto
import com.musicplayer.android.core.network.YouTubeTrackDto
import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import com.musicplayer.android.ui.components.*
import com.musicplayer.android.ui.screens.*
import com.musicplayer.android.core.audio.PlaybackSettingsStore
import com.musicplayer.android.core.network.AppReleaseInfo
import com.musicplayer.android.core.network.AppUpdateManager
import com.musicplayer.android.ui.theme.AppAppearanceStore
import com.musicplayer.android.ui.theme.ArtworkColorExtractor
import com.musicplayer.android.ui.theme.DarkRefTheme
import com.musicplayer.android.ui.widget.MusicWidgetProvider
import com.musicplayer.android.LibrarySubTab
import com.musicplayer.android.R
import com.musicplayer.android.SearchSourceFilter
import com.musicplayer.android.TrackSortOrder
import com.musicplayer.android.sortedByOrder
import com.musicplayer.android.ui.components.*
import com.musicplayer.android.ui.screens.*
import com.musicplayer.android.ui.theme.*
import com.musicplayer.android.core.viewmodel.SearchUiResults
import com.musicplayer.android.core.viewmodel.SearchSection
import com.musicplayer.android.core.viewmodel.SearchStatus
import com.musicplayer.android.core.database.PlayHistoryEntity
import com.musicplayer.android.core.online.CuratedPlaylist
import com.musicplayer.android.core.online.ExternalPlaylistSource
import com.musicplayer.android.core.audio.AudioEffectsState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.vector.ImageVector

@Composable
fun SearchScreen(
    unifiedSearchQuery: String,
    searchUiResults: SearchUiResults,
    searchSourceFilter: SearchSourceFilter,
    currentOrRememberedTrack: AudioTrack?,
    isPlaybackPlaying: Boolean,
    favoriteTrackIds: Set<String>,
    searchListState: LazyListState,
    listContentPadding: PaddingValues,
    keyboardController: SoftwareKeyboardController?,
    focusManager: FocusManager,
    viewModel: MainPlayerViewModel,
    onSearchSourceFilterChange: (SearchSourceFilter) -> Unit,
    onQueryChange: (String) -> Unit,
    onOpenExternalPlaylists: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onAddTrackToPlaylist: (AudioTrack) -> Unit,
    onPlaySimilar: (AudioTrack) -> Unit,
    handleTrackPlayPause: (AudioTrack, () -> Unit) -> Unit,
    playOnlineSafely: (() -> Unit) -> Unit
) {
                val current = searchUiResults.takeIf {
                    it.query == unifiedSearchQuery.trim() && it.filter == searchSourceFilter
                } ?: SearchUiResults()
                val filteredLocal = current.localTracks
                val filteredCached = current.cachedTracks
                val onlineResults = current.onlineResults
                val youtubeResults = current.pages[SearchSection.YOUTUBE]?.tracks.orEmpty()
                val soundCloudResults = current.pages[SearchSection.SOUNDCLOUD]?.tracks.orEmpty()
                val searchSuggestions = current.suggestions
                val allLocalResults = current.localResults
                val currentDisplayCount = when (searchSourceFilter) {
                    SearchSourceFilter.ALL -> filteredLocal.size + filteredCached.size + onlineResults.size
                    SearchSourceFilter.LOCAL -> allLocalResults.size
                    SearchSourceFilter.YOUTUBE -> youtubeResults.size
                    SearchSourceFilter.SOUNDCLOUD -> soundCloudResults.size
                }
                fun isCurrentSession() = current.epoch == viewModel.searchUiResults.value.epoch
                fun canSelect(track: AudioTrack) = viewModel.searchUiResults.value.canSelect(current.epoch, track)

                LazyColumn(
                    state = searchListState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = listContentPadding
                ) {
                    if (searchSuggestions.isNotEmpty()) {
                        item(key = "search_suggestions_card") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = DarkRefTheme.SurfaceCard.copy(alpha = 0.85f),
                                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp)
                            ) {
                                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                    searchSuggestions.take(5).forEach { suggestion ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    if (!isCurrentSession()) return@clickable
                                                    onQueryChange(suggestion)
                                                    viewModel.saveSearchToHistory(suggestion)
                                                    keyboardController?.hide()
                                                    focusManager.clearFocus()
                                                }
                                                .padding(horizontal = 14.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Search,
                                                contentDescription = null,
                                                tint = DarkRefTheme.TextSecondary,
                                                modifier = Modifier.size(17.dp)
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Text(
                                                text = suggestion,
                                                color = DarkRefTheme.TextPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = {
                                                    if (isCurrentSession()) onQueryChange(suggestion)
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.NorthWest,
                                                    contentDescription = "Apply suggestion",
                                                    tint = DarkRefTheme.TextSecondary.copy(alpha = 0.7f),
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item(key = "search_summary_and_filters") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = when {
                                    current.query.isBlank() -> "Джерело"
                                    current.loading && currentDisplayCount == 0 -> "Пошук…"
                                    !current.empty && currentDisplayCount == 0 -> "Результати"
                                    else -> "Знайдено: $currentDisplayCount"
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = DarkRefTheme.TextPrimary
                            )

                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SearchFilterChip(
                                    label = "Загально",
                                    isSelected = searchSourceFilter == SearchSourceFilter.ALL,
                                    selectedBgColor = DarkRefTheme.PrimaryCtaBg,
                                    selectedTextColor = DarkRefTheme.PrimaryCtaFg,
                                    unselectedBorderColor = DarkRefTheme.HairlineBorder,
                                    unselectedTextColor = DarkRefTheme.TextSecondary,
                                    onClick = { onSearchSourceFilterChange(SearchSourceFilter.ALL) }
                                )

                                SearchFilterChip(
                                    label = "На пристрої",
                                    isSelected = searchSourceFilter == SearchSourceFilter.LOCAL,
                                    selectedBgColor = DarkRefTheme.AccentAmber,
                                    selectedTextColor = DarkRefTheme.PrimaryCtaFg,
                                    unselectedBorderColor = DarkRefTheme.HairlineBorder,
                                    unselectedTextColor = DarkRefTheme.TextSecondary,
                                    onClick = { onSearchSourceFilterChange(SearchSourceFilter.LOCAL) }
                                )

                                SearchFilterChip(
                                    label = "YouTube Music",
                                    isSelected = searchSourceFilter == SearchSourceFilter.YOUTUBE,
                                    selectedBgColor = Color(0xFFC94A4A),
                                    selectedTextColor = Color(0xFFFAF7F2),
                                    unselectedBorderColor = Color(0x4DC94A4A),
                                    unselectedTextColor = if (DarkRefTheme.isLightMode) Color(0xFFB33232) else Color(0xFFFF6B6B),
                                    onClick = { onSearchSourceFilterChange(SearchSourceFilter.YOUTUBE) }
                                )

                                SearchFilterChip(
                                    label = "SoundCloud",
                                    isSelected = searchSourceFilter == SearchSourceFilter.SOUNDCLOUD,
                                    selectedBgColor = Color(0xFFC46E3A),
                                    selectedTextColor = Color(0xFFFAF7F2),
                                    unselectedBorderColor = Color(0x4DC46E3A),
                                    unselectedTextColor = if (DarkRefTheme.isLightMode) Color(0xFFA64B14) else Color(0xFFFF9436),
                                    onClick = { onSearchSourceFilterChange(SearchSourceFilter.SOUNDCLOUD) }
                                )
                            }
                        }
                    }

                    val pending = current.pages.filterValues { it.status == SearchStatus.LOADING }
                    if (pending.isNotEmpty()) {
                        item(key = "search_progress") {
                            Text(
                                text = "Пошук у джерелах · " + pending.keys.joinToString { it.displayName() },
                                color = DarkRefTheme.TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                    val problems = current.pages.filterValues { it.status.failed }
                    if (problems.isNotEmpty()) {
                        item(key = "search_source_status") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = DarkRefTheme.SurfaceCard,
                                border = BorderStroke(1.dp, DarkRefTheme.AccentPink.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    problems.forEach { (source, page) ->
                                        val message = when (page.status) {
                                            SearchStatus.OFFLINE -> "немає інтернету"
                                            SearchStatus.AUTH_REQUIRED -> "джерело вимагає авторизації"
                                            SearchStatus.TIMEOUT -> "час очікування вичерпано"
                                            SearchStatus.RATE_LIMITED -> "забагато запитів, спробуйте пізніше"
                                            else -> "не вдалося отримати результати"
                                        }
                                        Text("${source.displayName()} · $message", color = DarkRefTheme.TextSecondary, fontSize = 12.sp)
                                    }
                                    if (problems.values.any { it.status.retryable }) {
                                        TextButton(onClick = { viewModel.retrySearch(current.epoch) }) {
                                            Text("Спробувати ще раз", color = DarkRefTheme.AccentAmber, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val detectedPlaylistRef = com.musicplayer.android.core.online.ExternalPlaylistService
                        .parsePlaylistUrlOrId(unifiedSearchQuery)?.takeIf { ref ->
                            when (searchSourceFilter) {
                                SearchSourceFilter.ALL -> true
                                SearchSourceFilter.LOCAL -> false
                                SearchSourceFilter.YOUTUBE -> ref.source == "youtube"
                                SearchSourceFilter.SOUNDCLOUD -> ref.source == "soundcloud"
                            }
                        }
                    if (detectedPlaylistRef != null) {
                        item(key = "search_detected_playlist_banner") {
                            val srcLabel = if (detectedPlaylistRef.source == "soundcloud") "SoundCloud" else "YouTube"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(DarkRefTheme.SurfaceCard)
                                    .border(1.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                                    .clickable {
                                        if (!isCurrentSession()) return@clickable
                                        viewModel.openExternalPlaylist(
                                            urlOrId = detectedPlaylistRef.canonicalUrl,
                                            sourceHint = detectedPlaylistRef.source
                                        )
                                        onOpenExternalPlaylists()
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                                        contentDescription = null,
                                        tint = DarkRefTheme.AccentAmber,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.playlist_detected_banner, srcLabel),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = DarkRefTheme.TextPrimary
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = DarkRefTheme.AccentAmber,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    when (searchSourceFilter) {
                        SearchSourceFilter.ALL -> {
                            if (filteredLocal.isNotEmpty()) {
                                item(key = "search_header_local") {
                                    Text(
                                        text = "${stringResource(R.string.header_on_device)} (${filteredLocal.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                }
                                items(
                                    items = filteredLocal,
                                    key = { "s_loc_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            handleTrackPlayPause(track) {
                                                viewModel.playLocalTrack(track)
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { onAddTrackToPlaylist(track) },
                                        onPlaySimilar = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            onPlaySimilar(track)
                                            viewModel.loadSimilarTracks(track)
                                        },
                                        onTrackCardClick = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            handleTrackPlayPause(track) {
                                                viewModel.playLocalTrack(track)
                                            }
                                            onOpenNowPlaying()
                                        }
                                    )
                                }
                            }

                            if (filteredCached.isNotEmpty()) {
                                item(key = "search_header_cached") {
                                    Text(
                                        text = "💾 Кешовані треки (${filteredCached.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                }
                                items(
                                    items = filteredCached,
                                    key = { "s_cac_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            handleTrackPlayPause(track) {
                                                val idx = filteredCached.indexOf(track)
                                                viewModel.playQueue(filteredCached, idx)
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { onAddTrackToPlaylist(track) },
                                        onTrackCardClick = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            handleTrackPlayPause(track) {
                                                val idx = filteredCached.indexOf(track)
                                                viewModel.playQueue(filteredCached, idx)
                                            }
                                            onOpenNowPlaying()
                                        }
                                    )
                                }
                            }

                            if (onlineResults.isNotEmpty()) {
                                item(key = "search_header_online") {
                                    Text(
                                        text = "🌐 ${stringResource(R.string.tab_online)} (${onlineResults.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                }
                                items(
                                    items = onlineResults,
                                    key = { "s_onl_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            handleTrackPlayPause(track) {
                                                playOnlineSafely {
                                                    val idx = onlineResults.indexOf(track).coerceAtLeast(0)
                                                    viewModel.playQueue(onlineResults, idx)
                                                }
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { onAddTrackToPlaylist(track) },
                                        onTrackCardClick = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            if (isCurrent) {
                                                handleTrackPlayPause(track) {}
                                                onOpenNowPlaying()
                                            } else {
                                                playOnlineSafely {
                                                    handleTrackPlayPause(track) {
                                                        val idx = onlineResults.indexOf(track).coerceAtLeast(0)
                                                        viewModel.playQueue(onlineResults, idx)
                                                    }
                                                    onOpenNowPlaying()
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        SearchSourceFilter.LOCAL -> {
                            if (allLocalResults.isNotEmpty()) {
                                item(key = "search_header_local_filtered") {
                                    Text(
                                        text = "${stringResource(R.string.header_on_device)} (${allLocalResults.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DarkRefTheme.AccentAmber
                                    )
                                }
                                items(
                                    items = allLocalResults,
                                    key = { "s_loc_f_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            handleTrackPlayPause(track) {
                                                viewModel.playQueue(allLocalResults, allLocalResults.indexOf(track).coerceAtLeast(0))
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { onAddTrackToPlaylist(track) },
                                        onTrackCardClick = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            handleTrackPlayPause(track) {
                                                viewModel.playQueue(allLocalResults, allLocalResults.indexOf(track).coerceAtLeast(0))
                                            }
                                            onOpenNowPlaying()
                                        }
                                    )
                                }
                            } else if (current.empty) {
                                item(key = "search_empty_local") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "На пристрої не знайдено треків за запитом «$unifiedSearchQuery»",
                                            color = DarkRefTheme.TextSecondary,
                                            fontSize = 13.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        SearchSourceFilter.YOUTUBE -> {
                            if (youtubeResults.isNotEmpty()) {
                                item(key = "search_header_yt_filtered") {
                                    Text(
                                        text = "YouTube Music (${youtubeResults.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (DarkRefTheme.isLightMode) Color(0xFFB33232) else Color(0xFFFF6B6B)
                                    )
                                }
                                items(
                                    items = youtubeResults,
                                    key = { "s_yt_f_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            handleTrackPlayPause(track) {
                                                playOnlineSafely {
                                                    val idx = youtubeResults.indexOf(track).coerceAtLeast(0)
                                                    viewModel.playQueue(youtubeResults, idx)
                                                }
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { onAddTrackToPlaylist(track) },
                                        onTrackCardClick = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            if (isCurrent) {
                                                handleTrackPlayPause(track) {}
                                                onOpenNowPlaying()
                                            } else {
                                                playOnlineSafely {
                                                    handleTrackPlayPause(track) {
                                                        val idx = youtubeResults.indexOf(track).coerceAtLeast(0)
                                                        viewModel.playQueue(youtubeResults, idx)
                                                    }
                                                    onOpenNowPlaying()
                                                }
                                            }
                                        }
                                    )
                                }
                            } else if (current.empty) {
                                item(key = "search_empty_yt") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "В YouTube Music не знайдено треків за запитом «$unifiedSearchQuery»",
                                            color = DarkRefTheme.TextSecondary,
                                            fontSize = 13.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }

                        SearchSourceFilter.SOUNDCLOUD -> {
                            if (soundCloudResults.isNotEmpty()) {
                                item(key = "search_header_sc_filtered") {
                                    Text(
                                        text = "SoundCloud (${soundCloudResults.size}):",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (DarkRefTheme.isLightMode) Color(0xFFA64B14) else Color(0xFFFF9436)
                                    )
                                }
                                items(
                                    items = soundCloudResults,
                                    key = { "s_sc_f_${it.id}" },
                                    contentType = { "track" }
                                ) { track ->
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            handleTrackPlayPause(track) {
                                                playOnlineSafely {
                                                    val idx = soundCloudResults.indexOf(track).coerceAtLeast(0)
                                                    viewModel.playQueue(soundCloudResults, idx)
                                                }
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onAddToPlaylist = { onAddTrackToPlaylist(track) },
                                        onTrackCardClick = {
                                            if (!canSelect(track)) return@TrackItemRow
                                            if (isCurrent) {
                                                handleTrackPlayPause(track) {}
                                                onOpenNowPlaying()
                                            } else {
                                                playOnlineSafely {
                                                    handleTrackPlayPause(track) {
                                                        val idx = soundCloudResults.indexOf(track).coerceAtLeast(0)
                                                        viewModel.playQueue(soundCloudResults, idx)
                                                    }
                                                    onOpenNowPlaying()
                                                }
                                            }
                                        }
                                    )
                                }
                            } else if (current.empty) {
                                item(key = "search_empty_sc") {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "В SoundCloud не знайдено треків за запитом «$unifiedSearchQuery»",
                                            color = DarkRefTheme.TextSecondary,
                                            fontSize = 13.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (searchSourceFilter == SearchSourceFilter.ALL && current.empty) {
                        item(key = "search_empty_all") {
                            Text(
                                text = "За запитом «$unifiedSearchQuery» треків не знайдено",
                                color = DarkRefTheme.TextSecondary,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp)
                            )
                        }
                    } else if (current.pages.isEmpty() && current.query.isNotBlank()) {
                        item(key = "search_invalid_query") {
                            Text("Введіть назву треку або виконавця", color = DarkRefTheme.TextSecondary, fontSize = 13.sp)
                        }
                    }
                }
}

private fun SearchSection.displayName() = when (this) {
    SearchSection.DEVICE -> "На пристрої"
    SearchSection.DOWNLOADS -> "Завантаження"
    SearchSection.YOUTUBE -> "YouTube Music"
    SearchSection.SOUNDCLOUD -> "SoundCloud"
}

@Composable
private fun SearchFilterChip(
    label: String,
    isSelected: Boolean,
    selectedBgColor: Color,
    selectedTextColor: Color,
    unselectedBorderColor: Color,
    unselectedTextColor: Color,
    count: Int? = null,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (isSelected) selectedBgColor else DarkRefTheme.SurfaceCard,
        border = BorderStroke(1.dp, if (isSelected) selectedBgColor else unselectedBorderColor),
        modifier = Modifier.height(30.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            val text = if (count != null && count > 0) "$label ($count)" else label
            Text(
                text = text,
                color = if (isSelected) selectedTextColor else unselectedTextColor,
                fontSize = 11.5.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}
