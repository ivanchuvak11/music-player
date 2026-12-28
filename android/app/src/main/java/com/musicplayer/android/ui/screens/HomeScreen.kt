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
fun HomeScreen(
    trendingOnlineTracks: List<AudioTrack>,
    localTracks: List<AudioTrack>,
    playHistory: List<PlayHistoryEntity>,
    homeSimilarTracks: List<AudioTrack>,
    homeSimilarSeedTitle: String?,
    isHomeSimilarLoading: Boolean,
    curatedPlaylists: List<CuratedPlaylist>,
    currentOrRememberedTrack: AudioTrack?,
    isPlaybackPlaying: Boolean,
    isOnline: Boolean,
    favoriteTrackIds: Set<String>,
    downloadedTrackIds: Set<String>,
    homeListState: LazyListState,
    featuredRowState: LazyListState,
    similarRowState: LazyListState,
    listContentPadding: PaddingValues,
    viewModel: MainPlayerViewModel,
    onOpenExternalPlaylists: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    handleTrackPlayPause: (AudioTrack, () -> Unit) -> Unit,
    playOnlineSafely: (() -> Unit) -> Unit
) {
                        // TAB 1: HOME (Featured + Similar + History + Curated Playlists + Genres)
                        val featuredTracks = remember(trendingOnlineTracks, localTracks) {
                            val raw = if (trendingOnlineTracks.isNotEmpty()) {
                                trendingOnlineTracks.take(12) + localTracks.take(4)
                            } else {
                                localTracks.take(6)
                            }
                            raw.distinctBy { it.id }
                        }
                        val recentHistory = remember(playHistory) {
                            playHistory.distinctBy { it.trackId }.take(4)
                        }
                        LaunchedEffect(featuredTracks.isNotEmpty()) {
                            if (featuredTracks.isNotEmpty() && homeListState.firstVisibleItemIndex <= 1) {
                                homeListState.scrollToItem(0)
                            }
                        }

                        LazyColumn(
                            state = homeListState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = listContentPadding
                        ) {
                            // 1. Section: New Releases / Featured Cards ("Популярне зараз" + "▶ Усі")
                            if (featuredTracks.isNotEmpty()) {
                                item(key = "home_featured_header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Популярне зараз",
                                            letterSpacing = (-0.4).sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 19.sp,
                                            color = DarkRefTheme.TextPrimary
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable {
                                                    if (isOnline) {
                                                        viewModel.playQueue(featuredTracks, 0)
                                                    } else {
                                                        val offlinePlayable = featuredTracks.filter { tr ->
                                                            tr.isLocal || downloadedTrackIds.any { id -> areTrackIdsEqual(id, tr.id) }
                                                        }
                                                        if (offlinePlayable.isNotEmpty()) {
                                                            viewModel.playQueue(offlinePlayable, 0)
                                                        } else {
                                                            playOnlineSafely {}
                                                        }
                                                    }
                                                }
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = null,
                                                tint = DarkRefTheme.AccentAmber,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "Усі",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = DarkRefTheme.AccentAmber
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    LazyRow(
                                        state = featuredRowState,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        items(
                                            items = featuredTracks,
                                            key = { "feat_${it.id}" },
                                            contentType = { "featured" }
                                        ) { track ->
                                            val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                            val isPlaying = isCurrent && isPlaybackPlaying
                                            FeaturedTrackCard(
                                                track = track,
                                                onPlay = {
                                                    val isOfflinePlayable = track.isLocal ||
                                                        downloadedTrackIds.any { areTrackIdsEqual(it, track.id) }
                                                    handleTrackPlayPause(track) {
                                                        if (isOfflinePlayable || isOnline) {
                                                            val idx = featuredTracks.indexOf(track).coerceAtLeast(0)
                                                            viewModel.playQueue(featuredTracks, idx)
                                                            onOpenNowPlaying()
                                                        } else {
                                                            playOnlineSafely {}
                                                        }
                                                    }
                                                },
                                                isCurrentTrack = isCurrent,
                                                isPlayingThisTrack = isPlaying
                                            )
                                        }
                                    }
                                }
                            }

                            // Section: Unboxed Quick-Picks 3-row horizontal shelves ("Схоже за контекстом")
                            if (isHomeSimilarLoading || homeSimilarTracks.isNotEmpty()) {
                                item(key = "home_similar_context_section") {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Схоже за контекстом",
                                                letterSpacing = (-0.4).sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 20.sp,
                                                color = DarkRefTheme.TextPrimary
                                            )
                                            val seedTitle = homeSimilarSeedTitle
                                            if (!seedTitle.isNullOrBlank()) {
                                                Spacer(modifier = Modifier.height(2.dp))
                                                Text(
                                                    text = "На основі «$seedTitle»",
                                                    fontSize = 12.sp,
                                                    color = DarkRefTheme.AccentAmber.copy(alpha = 0.90f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }

                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (homeSimilarTracks.isNotEmpty()) {
                                                Surface(
                                                    shape = CircleShape,
                                                    color = Color.Transparent,
                                                    border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                                                    modifier = Modifier.clickable {
                                                        playOnlineSafely {
                                                            viewModel.playQueue(homeSimilarTracks, 0)
                                                            onOpenNowPlaying()
                                                        }
                                                    }
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.PlayArrow,
                                                            contentDescription = null,
                                                            tint = DarkRefTheme.AccentAmber,
                                                            modifier = Modifier.size(15.dp)
                                                        )
                                                        Text(
                                                            text = "Мікс",
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = DarkRefTheme.TextPrimary
                                                        )
                                                    }
                                                }
                                            }

                                            IconButton(
                                                onClick = { viewModel.refreshHomeSimilarTracks(forceRefresh = true) },
                                                modifier = Modifier.size(34.dp)
                                            ) {
                                                if (isHomeSimilarLoading) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(17.dp),
                                                        color = DarkRefTheme.AccentAmber,
                                                        strokeWidth = 2.dp
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Refresh,
                                                        contentDescription = "Оновити рекомендації",
                                                        tint = DarkRefTheme.TextSecondary,
                                                        modifier = Modifier.size(19.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    if (homeSimilarTracks.isNotEmpty()) {
                                        val similarColumns = remember(homeSimilarTracks) {
                                            homeSimilarTracks.distinctBy { it.id }.take(15).chunked(3)
                                        }
                                        val columnWidth = (LocalConfiguration.current.screenWidthDp.dp - 52.dp).coerceIn(272.dp, 360.dp)
                                        LazyRow(
                                            state = similarRowState,
                                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                                        ) {
                                            items(
                                                items = similarColumns,
                                                key = { col -> "sim_col_${col.first().id}" },
                                                contentType = { "similar_column" }
                                            ) { columnTracks ->
                                                Column(
                                                    modifier = Modifier.width(columnWidth)
                                                ) {
                                                    columnTracks.forEachIndexed { idx, track ->
                                                        val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                                        val isPlaying = isCurrent && isPlaybackPlaying
                                                        ContextSimilarTrackRow(
                                                            track = track,
                                                            isCurrentTrack = isCurrent,
                                                            isPlaying = isPlaying,
                                                            isFavorite = track.id in favoriteTrackIds,
                                                            showDivider = idx < columnTracks.lastIndex,
                                                            onPlay = {
                                                                handleTrackPlayPause(track) {
                                                                    playOnlineSafely {
                                                                        val playIdx = homeSimilarTracks.indexOf(track).coerceAtLeast(0)
                                                                        viewModel.playQueue(homeSimilarTracks, playIdx)
                                                                        onOpenNowPlaying()
                                                                    }
                                                                }
                                                            },
                                                            onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                                            onDownload = { viewModel.downloadTrackToDevice(track) },
                                                            isDownloaded = downloadedTrackIds.any { areTrackIdsEqual(it, track.id) }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Recently Played
                            if (playHistory.isNotEmpty()) {
                                item(key = "home_history_header") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(R.string.header_history),
                                            letterSpacing = (-0.4).sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 20.sp,
                                            color = DarkRefTheme.TextPrimary
                                        )
                                        TextButton(onClick = { viewModel.clearPlayHistory() }) {
                                            Text(stringResource(R.string.btn_clear_history), color = DarkRefTheme.TextSecondary, fontSize = 12.sp)
                                        }
                                    }
                                }
                                items(
                                    items = recentHistory,
                                    key = { "hist_${it.trackId}" },
                                    contentType = { "track" }
                                ) { histItem ->
                                    val track = histItem.toAudioTrack()
                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                    val isPlaying = isCurrent && isPlaybackPlaying
                                    TrackItemRow(
                                        track = track,
                                        onPlay = {
                                            handleTrackPlayPause(track) {
                                                val visibleHistory = playHistory.map { it.toAudioTrack() }.distinctBy { it.id }
                                                val orderedQueue = listOf(track) + visibleHistory.filterNot { areTrackIdsEqual(it.id, track.id) }
                                                viewModel.playQueue(orderedQueue, 0)
                                            }
                                        },
                                        isFavorite = track.id in favoriteTrackIds,
                                        isCurrentTrack = isCurrent,
                                        isPlayingThisTrack = isPlaying,
                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                        onTrackCardClick = {
                                            handleTrackPlayPause(track) {
                                                val visibleHistory = playHistory.map { it.toAudioTrack() }.distinctBy { it.id }
                                                val orderedQueue = listOf(track) + visibleHistory.filterNot { areTrackIdsEqual(it.id, track.id) }
                                                viewModel.playQueue(orderedQueue, 0)
                                            }
                                            onOpenNowPlaying()
                                        }
                                    )
                                }
                            }

                            item(key = "home_curated_playlists_section") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stringResource(R.string.header_curated_playlists),
                                            letterSpacing = (-0.4).sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 20.sp,
                                            color = DarkRefTheme.TextPrimary
                                        )
                                        TextButton(
                                            onClick = { onOpenExternalPlaylists() },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = "Усі YouTube",
                                                color = DarkRefTheme.AccentAmber,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }

                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        contentPadding = PaddingValues(vertical = 2.dp)
                                    ) {
                                        items(items = curatedPlaylists, key = { "cur_${it.id}" }) { curated ->
                                            val fallbackColors = curated.gradientColors.map { Color(it) }
                                                .ifEmpty { listOf(DarkRefTheme.SurfaceCardElevated, DarkRefTheme.SurfaceCard) }
                                            Box(
                                                modifier = Modifier
                                                    .width(216.dp)
                                                    .height(148.dp)
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(Brush.linearGradient(fallbackColors))
                                                    .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(16.dp))
                                                    .clickable {
                                                        viewModel.openCuratedPlaylistDetails(curated)
                                                        onOpenExternalPlaylists()
                                                    }
                                            ) {
                                                if (!curated.coverUrl.isNullOrBlank()) {
                                                    AsyncImage(
                                                        model = curated.coverUrl,
                                                        contentDescription = curated.title,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(DarkRefTheme.CardOverlayGradient)
                                                )
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .padding(14.dp),
                                                    verticalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(8.dp))
                                                                .background(Color(0xB8181411))
                                                                .border(0.75.dp, Color(0x22F3EFE6), RoundedCornerShape(8.dp))
                                                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                                        ) {
                                                            Text(
                                                                text = "Добірка",
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = DarkRefTheme.artworkOverlayTint()
                                                            )
                                                        }
                                                        Box(
                                                            modifier = Modifier
                                                                .size(32.dp)
                                                                .clip(CircleShape)
                                                                .background(Color(0xFFF3EFE6))
                                                                .clickable { viewModel.playCuratedPlaylist(curated) },
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Rounded.PlayArrow,
                                                                contentDescription = null,
                                                                tint = Color(0xFF111216),
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                    }
                                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                        Text(
                                                            text = curated.title,
                                                            fontSize = 15.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color(0xFFF3EFE6),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = curated.description,
                                                            fontSize = 12.sp,
                                                            color = Color(0xFFD6D0C6),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            item(key = "home_genres_section") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = stringResource(R.string.header_genres),
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = DarkRefTheme.TextSecondary
                                    )
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(items = viewModel.musicGenres, key = { "genre_${it.id}" }) { genre ->
                                            val genreColors = genre.gradientColors.map { Color(it) }
                                                .ifEmpty { listOf(DarkRefTheme.AccentAmber, DarkRefTheme.AccentPrimary) }
                                            val genreIcon = when (genre.id) {
                                                "ua_hits" -> Icons.Rounded.MusicNote
                                                "pop" -> Icons.Rounded.AutoAwesome
                                                "rock" -> Icons.Rounded.ElectricBolt
                                                "hiphop" -> Icons.Rounded.Mic
                                                "lofi" -> Icons.Rounded.Headphones
                                                "edm" -> Icons.Rounded.GraphicEq
                                                "workout" -> Icons.Rounded.FitnessCenter
                                                "relax" -> Icons.Rounded.Bedtime
                                                "jazz" -> Icons.Rounded.Piano
                                                else -> Icons.Rounded.MusicNote
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(DarkRefTheme.SurfaceCard)
                                                    .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(14.dp))
                                                    .clickable {
                                                        viewModel.openGenrePlaylistDetails(genre)
                                                        onOpenExternalPlaylists()
                                                    }
                                                    .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(28.dp)
                                                        .clip(RoundedCornerShape(9.dp))
                                                        .background(Brush.linearGradient(genreColors)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = genreIcon,
                                                        contentDescription = null,
                                                        tint = Color(0xFFFAF7F2),
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                                Text(
                                                    text = genre.name,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = DarkRefTheme.TextPrimary
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                        }
}
