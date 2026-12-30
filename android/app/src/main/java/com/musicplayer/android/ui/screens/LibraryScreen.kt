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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.vector.ImageVector

@Composable
fun LibraryScreen(
    context: android.content.Context,
    librarySubTab: LibrarySubTab,
    librarySearchQuery: String,
    isLibrarySearchVisible: Boolean,
    trackSortOrder: TrackSortOrder,
    isMultiSelectMode: Boolean,
    selectedTrackIds: Set<String>,
    expandedPlaylistId: Long?,
    newPlaylistNameInput: String,
    onDeviceTrackEntries: List<Pair<AudioTrack, Boolean>>,
    filteredOnDeviceTracks: List<AudioTrack>,
    selectedOnDeviceTracks: List<AudioTrack>,
    downloadedOnDeviceIdSet: Set<String>,
    downloadedTrackIds: Set<String>,
    localFavorites: List<com.musicplayer.android.core.database.FavoriteTrackEntity>,
    sortedFavorites: List<AudioTrack>,
    favoriteTrackIds: Set<String>,
    localPlaylists: List<LocalPlaylistEntity>,
    currentOrRememberedTrack: AudioTrack?,
    isPlaybackPlaying: Boolean,
    onDeviceListState: LazyListState,
    favoritesListState: LazyListState,
    playlistsListState: LazyListState,
    headerHeightDp: Dp,
    listContentPadding: PaddingValues,
    viewModel: MainPlayerViewModel,
    hasAudioPermission: Boolean = true,
    onRequestAudioPermission: (() -> Unit)? = null,
    onLibrarySubTabChange: (LibrarySubTab) -> Unit,
    onLibrarySearchQueryChange: (String) -> Unit,
    onSetLibrarySearchVisible: (Boolean) -> Unit,
    onTrackSortOrderChange: (TrackSortOrder) -> Unit,
    onToggleMultiSelect: () -> Unit,
    onSetMultiSelectMode: (Boolean) -> Unit,
    onSelectedTrackIdsChange: (Set<String>) -> Unit,
    onExpandedPlaylistIdChange: (Long?) -> Unit,
    onNewPlaylistNameChange: (String) -> Unit,
    onRequestDeleteTracks: (List<AudioTrack>) -> Unit,
    onRequestDeletePlaylist: (LocalPlaylistEntity) -> Unit,
    onAddTracksToPlaylist: (List<AudioTrack>) -> Unit,
    onPlaySimilar: (AudioTrack) -> Unit,
    onOpenExternalPlaylists: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    handleTrackPlayPause: (AudioTrack, () -> Unit) -> Unit
) {
                        // TAB 3: STUDIO LIBRARY (SLIDING CAPSULE SWITCH + COMPACT HEADER + LIGHTWEIGHT ANIMATIONS)
                        val subTabs = remember {
                            listOf(
                                Triple(LibrarySubTab.ON_DEVICE, "На пристрої", Icons.Rounded.PhoneAndroid),
                                Triple(LibrarySubTab.FAVORITES, "Улюблені", Icons.Rounded.Favorite),
                                Triple(LibrarySubTab.PLAYLISTS, "Плейлісти", Icons.AutoMirrored.Rounded.PlaylistPlay)
                            )
                        }
                        val configuration = LocalConfiguration.current
                        val density = LocalDensity.current
                        val fontScale = configuration.fontScale
                        val showSubTabIcons = fontScale < 1.25f && configuration.screenWidthDp >= 350
                        var subTabRowHeightPx by remember { mutableIntStateOf(0) }
                        val subTabPillHeight = if (subTabRowHeightPx > 0) {
                            with(density) { subTabRowHeightPx.toDp() }
                        } else {
                            42.dp
                        }
                        fun enqueueManually(track: AudioTrack) {
                            viewModel.addToQueue(track)
                            Toast.makeText(context, "Додано в чергу", Toast.LENGTH_SHORT).show()
                        }
                        Column(modifier = Modifier.fillMaxSize().padding(top = headerHeightDp)) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = DarkRefTheme.SurfaceCard,
                                border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                            ) {
                                BoxWithConstraints(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(4.dp)
                                ) {
                                    val tabWidth = maxWidth / subTabs.size
                                    val activeIndex = subTabs.indexOfFirst { it.first == librarySubTab }.coerceAtLeast(0)
                                    val pillOffset by animateDpAsState(
                                        targetValue = tabWidth * activeIndex,
                                        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
                                        label = "LibrarySlidingPill"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .offset(x = pillOffset)
                                            .width(tabWidth)
                                            .height(subTabPillHeight)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(DarkRefTheme.PrimaryCtaBg)
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .selectableGroup()
                                            .onSizeChanged { subTabRowHeightPx = it.height },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        subTabs.forEach { (subTab, title, icon) ->
                                            val isSelected = librarySubTab == subTab
                                            val contentTint by animateColorAsState(
                                                targetValue = if (isSelected) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextSecondary,
                                                animationSpec = tween(160),
                                                label = "LibraryTabTint"
                                            )
                                            val iconTint by animateColorAsState(
                                                targetValue = if (isSelected) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                animationSpec = tween(160),
                                                label = "LibraryIconTint"
                                            )
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 42.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .selectable(
                                                        selected = isSelected,
                                                        role = Role.Tab,
                                                        onClick = {
                                                            if (librarySubTab != subTab) {
                                                                onSetLibrarySearchVisible(false)
                                                                onLibrarySearchQueryChange("")
                                                            }
                                                            onLibrarySubTabChange(subTab)
                                                            if (subTab != LibrarySubTab.ON_DEVICE && isMultiSelectMode) {
                                                                onSetMultiSelectMode(false)
                                                                onSelectedTrackIdsChange(emptySet())
                                                            }
                                                        }
                                                    )
                                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                if (showSubTabIcons) {
                                                    Icon(
                                                        imageVector = icon,
                                                        contentDescription = null,
                                                        tint = iconTint,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(5.dp))
                                                }
                                                Text(
                                                    text = title,
                                                    fontSize = 11.5.sp,
                                                    lineHeight = 14.sp,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    color = contentTint,
                                                    textAlign = TextAlign.Center,
                                                    maxLines = if (fontScale >= 1.35f) 2 else 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            AnimatedContent(
                                targetState = librarySubTab,
                                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                                label = "LibrarySubTabContent",
                                modifier = Modifier.weight(1f)
                            ) { activeSubTab ->
                                val activeListState = when (activeSubTab) {
                                    LibrarySubTab.ON_DEVICE -> onDeviceListState
                                    LibrarySubTab.FAVORITES -> favoritesListState
                                    LibrarySubTab.PLAYLISTS -> playlistsListState
                                }
                                LazyColumn(
                                    state = activeListState,
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 4.dp,
                                        bottom = listContentPadding.calculateBottomPadding()
                                    )
                                ) {
                                    when (activeSubTab) {
                                        LibrarySubTab.ON_DEVICE -> {
                                            val canSearchOnDevice = onDeviceTrackEntries.size > 4 || librarySearchQuery.isNotEmpty()
                                            item(key = "library_on_device_header") {
                                                LibraryCollectionHeaderCard(
                                                    title = stringResource(R.string.header_on_device),
                                                    count = filteredOnDeviceTracks.size,
                                                    canSearch = canSearchOnDevice,
                                                    isSearchVisible = (isLibrarySearchVisible && canSearchOnDevice) || librarySearchQuery.isNotEmpty(),
                                                    onToggleSearch = {
                                                        if (isLibrarySearchVisible || librarySearchQuery.isNotEmpty()) {
                                                            onSetLibrarySearchVisible(false)
                                                            onLibrarySearchQueryChange("")
                                                        } else {
                                                            onSetLibrarySearchVisible(true)
                                                        }
                                                    },
                                                    hasTracks = filteredOnDeviceTracks.isNotEmpty(),
                                                    onPlayAll = { viewModel.playQueue(filteredOnDeviceTracks, 0) },
                                                    onShufflePlay = { viewModel.playQueue(filteredOnDeviceTracks.shuffled(), 0) },
                                                    trackSortOrder = trackSortOrder,
                                                    onSelectSortOrder = { onTrackSortOrderChange(it) },
                                                    showMultiSelectToggle = true,
                                                    isMultiSelectMode = isMultiSelectMode,
                                                    onToggleMultiSelect = {
                                                        onToggleMultiSelect()
                                                        if (!isMultiSelectMode) onSelectedTrackIdsChange(emptySet())
                                                    }
                                                )

                                                AnimatedVisibility(
                                                    visible = (isLibrarySearchVisible && canSearchOnDevice) || librarySearchQuery.isNotEmpty(),
                                                    enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                                    exit = shrinkVertically(tween(160)) + fadeOut(tween(130))
                                                ) {
                                                    Column {
                                                        Spacer(modifier = Modifier.height(8.dp))
                                                        LibraryFilterField(
                                                            query = librarySearchQuery,
                                                            onQueryChange = { onLibrarySearchQueryChange(it) }
                                                        )
                                                    }
                                                }
                                            }

                                            item(key = "library_multiselect_bar") {
                                                AnimatedVisibility(
                                                    visible = isMultiSelectMode,
                                                    enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                                    exit = shrinkVertically(tween(160)) + fadeOut(tween(130))
                                                ) {
                                                    Surface(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(top = 2.dp),
                                                        shape = RoundedCornerShape(14.dp),
                                                        color = DarkRefTheme.SurfaceCardElevated,
                                                        border = BorderStroke(1.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.25f))
                                                    ) {
                                                        Column(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(12.dp),
                                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                Surface(
                                                                    shape = RoundedCornerShape(10.dp),
                                                                    color = DarkRefTheme.AccentAmber.copy(alpha = 0.15f)
                                                                ) {
                                                                    Text(
                                                                        text = "Обрано: ${selectedTrackIds.size}",
                                                                        fontSize = 12.sp,
                                                                        fontWeight = FontWeight.SemiBold,
                                                                        color = DarkRefTheme.AccentAmber,
                                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                                    )
                                                                }
                                                                val allVisibleSelected = filteredOnDeviceTracks.isNotEmpty() &&
                                                                    filteredOnDeviceTracks.all { it.id in selectedTrackIds }
                                                                TextButton(
                                                                    onClick = {
                                                                        onSelectedTrackIdsChange(
                                                                            if (allVisibleSelected) {
                                                                                emptySet()
                                                                            } else {
                                                                                filteredOnDeviceTracks.map { it.id }.toSet()
                                                                            }
                                                                        )
                                                                    },
                                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                                ) {
                                                                    Text(
                                                                        text = if (allVisibleSelected) stringResource(R.string.btn_deselect_all) else stringResource(R.string.btn_select_all),
                                                                        fontSize = 12.sp,
                                                                        color = DarkRefTheme.TextPrimary
                                                                    )
                                                                }
                                                            }

                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                            ) {
                                                                Button(
                                                                    enabled = selectedOnDeviceTracks.isNotEmpty(),
                                                                    onClick = { onAddTracksToPlaylist(selectedOnDeviceTracks) },
                                                                    shape = RoundedCornerShape(12.dp),
                                                                    colors = ButtonDefaults.buttonColors(
                                                                        containerColor = DarkRefTheme.PrimaryCtaBg,
                                                                        disabledContainerColor = DarkRefTheme.SurfaceCard
                                                                    ),
                                                                    modifier = Modifier.weight(1f),
                                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                                                        contentDescription = null,
                                                                        tint = if (selectedOnDeviceTracks.isNotEmpty()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                        modifier = Modifier.size(16.dp)
                                                                    )
                                                                    Spacer(modifier = Modifier.width(5.dp))
                                                                    Text(
                                                                        text = "${stringResource(R.string.btn_add_to_playlist)} (${selectedOnDeviceTracks.size})",
                                                                        fontSize = 12.sp,
                                                                        color = if (selectedOnDeviceTracks.isNotEmpty()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                        fontWeight = FontWeight.Bold,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                }

                                                                Button(
                                                                    enabled = selectedOnDeviceTracks.isNotEmpty(),
                                                                    onClick = { onRequestDeleteTracks(selectedOnDeviceTracks) },
                                                                    shape = RoundedCornerShape(12.dp),
                                                                    colors = ButtonDefaults.buttonColors(
                                                                        containerColor = DarkRefTheme.AccentPink,
                                                                        disabledContainerColor = DarkRefTheme.SurfaceCard
                                                                    ),
                                                                    modifier = Modifier.weight(1f),
                                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.Rounded.DeleteOutline,
                                                                        contentDescription = null,
                                                                        tint = if (selectedOnDeviceTracks.isNotEmpty()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                        modifier = Modifier.size(16.dp)
                                                                    )
                                                                    Spacer(modifier = Modifier.width(5.dp))
                                                                    Text(
                                                                        text = "${stringResource(R.string.btn_delete)} (${selectedOnDeviceTracks.size})",
                                                                        fontSize = 12.sp,
                                                                        color = if (selectedOnDeviceTracks.isNotEmpty()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                        fontWeight = FontWeight.Bold,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            if (!hasAudioPermission && onRequestAudioPermission != null) {
                                                item(key = "library_audio_permission_card") {
                                                    Surface(
                                                        shape = RoundedCornerShape(16.dp),
                                                        color = DarkRefTheme.SurfaceCardElevated,
                                                        border = BorderStroke(1.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.35f)),
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(vertical = 4.dp)
                                                    ) {
                                                        Column(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(14.dp),
                                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                                        ) {
                                                            Row(
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                            ) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .size(38.dp)
                                                                        .clip(RoundedCornerShape(10.dp))
                                                                        .background(DarkRefTheme.AccentAmber.copy(alpha = 0.16f)),
                                                                    contentAlignment = Alignment.Center
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.Rounded.PhoneAndroid,
                                                                        contentDescription = null,
                                                                        tint = DarkRefTheme.AccentAmber,
                                                                        modifier = Modifier.size(20.dp)
                                                                    )
                                                                }
                                                                Column(modifier = Modifier.weight(1f)) {
                                                                    Text(
                                                                        text = stringResource(R.string.permission_audio_title),
                                                                        fontSize = 14.sp,
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = DarkRefTheme.TextPrimary
                                                                    )
                                                                    Spacer(modifier = Modifier.height(2.dp))
                                                                    Text(
                                                                        text = stringResource(R.string.permission_audio_desc),
                                                                        fontSize = 12.sp,
                                                                        lineHeight = 16.sp,
                                                                        color = DarkRefTheme.TextSecondary
                                                                    )
                                                                }
                                                            }
                                                            Button(
                                                                onClick = onRequestAudioPermission,
                                                                shape = RoundedCornerShape(12.dp),
                                                                colors = ButtonDefaults.buttonColors(
                                                                    containerColor = DarkRefTheme.PrimaryCtaBg,
                                                                    contentColor = DarkRefTheme.PrimaryCtaFg
                                                                ),
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .heightIn(min = 44.dp)
                                                            ) {
                                                                Text(
                                                                    text = stringResource(R.string.permission_grant),
                                                                    fontSize = 13.sp,
                                                                    fontWeight = FontWeight.Bold
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            if (filteredOnDeviceTracks.isEmpty()) {
                                                if (hasAudioPermission || onRequestAudioPermission == null) {
                                                    item(key = "empty_local_tracks") {
                                                        LibraryEmptyState(
                                                            icon = Icons.Rounded.PhoneAndroid,
                                                            title = "На пристрої не знайдено аудіофайлів",
                                                            subtitle = "Додайте музику на телефон, завантажте треки з пошуку або очистіть фільтр"
                                                        )
                                                    }
                                                }
                                            } else {
                                                items(
                                                    items = filteredOnDeviceTracks,
                                                    key = { "loc_${it.id}" },
                                                    contentType = { "track" }
                                                ) { track ->
                                                    val isSelected = track.id in selectedTrackIds
                                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                                    val isPlaying = isCurrent && isPlaybackPlaying
                                                    val isDownloaded = downloadedOnDeviceIdSet.contains(track.id)
                                                    TrackItemRow(
                                                        track = track,
                                                        onPlay = {
                                                            if (isMultiSelectMode) {
                                                                onSelectedTrackIdsChange(if (isSelected) selectedTrackIds - track.id else selectedTrackIds + track.id)
                                                            } else {
                                                                handleTrackPlayPause(track) {
                                                                    viewModel.playQueue(
                                                                        filteredOnDeviceTracks,
                                                                        filteredOnDeviceTracks.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
                                                                    )
                                                                }
                                                            }
                                                        },
                                                        isSelectionMode = isMultiSelectMode,
                                                        isSelected = isSelected,
                                                        isFavorite = track.id in favoriteTrackIds,
                                                        isDownloaded = isDownloaded,
                                                        isCurrentTrack = isCurrent,
                                                        isPlayingThisTrack = isPlaying,
                                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                                        onToggleSelect = {
                                                            onSelectedTrackIdsChange(if (isSelected) selectedTrackIds - track.id else selectedTrackIds + track.id)
                                                        },
                                                        onAddToQueue = { enqueueManually(track) },
                                                        onAddToPlaylist = { onAddTracksToPlaylist(listOf(track)) },
                                                        onOpenPlayer = onOpenNowPlaying,
                                                        onPlaySimilar = {
                                                            onPlaySimilar(track)
                                                            viewModel.loadSimilarTracks(track)
                                                        },
                                                        onDelete = { onRequestDeleteTracks(listOf(track)) },
                                                        onTrackCardClick = {
                                                            if (isMultiSelectMode) {
                                                                onSelectedTrackIdsChange(if (isSelected) selectedTrackIds - track.id else selectedTrackIds + track.id)
                                                            } else {
                                                                handleTrackPlayPause(track) {
                                                                    viewModel.playQueue(
                                                                        filteredOnDeviceTracks,
                                                                        filteredOnDeviceTracks.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
                                                                    )
                                                                }
                                                                onOpenNowPlaying()
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        LibrarySubTab.FAVORITES -> {
                                            val canSearchFavorites = localFavorites.size > 4 || librarySearchQuery.isNotEmpty()
                                            item(key = "library_favorites_header") {
                                                LibraryCollectionHeaderCard(
                                                    title = stringResource(R.string.header_favorites),
                                                    count = sortedFavorites.size,
                                                    canSearch = canSearchFavorites,
                                                    isSearchVisible = (isLibrarySearchVisible && canSearchFavorites) || librarySearchQuery.isNotEmpty(),
                                                    onToggleSearch = {
                                                        if (isLibrarySearchVisible || librarySearchQuery.isNotEmpty()) {
                                                            onSetLibrarySearchVisible(false)
                                                            onLibrarySearchQueryChange("")
                                                        } else {
                                                            onSetLibrarySearchVisible(true)
                                                        }
                                                    },
                                                    hasTracks = sortedFavorites.isNotEmpty(),
                                                    onPlayAll = { viewModel.playQueue(sortedFavorites, 0) },
                                                    onShufflePlay = { viewModel.playQueue(sortedFavorites.shuffled(), 0) },
                                                    trackSortOrder = trackSortOrder,
                                                    onSelectSortOrder = { onTrackSortOrderChange(it) }
                                                )

                                                AnimatedVisibility(
                                                    visible = (isLibrarySearchVisible && canSearchFavorites) || librarySearchQuery.isNotEmpty(),
                                                    enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                                    exit = shrinkVertically(tween(160)) + fadeOut(tween(130))
                                                ) {
                                                    Column {
                                                        Spacer(modifier = Modifier.height(8.dp))
                                                        LibraryFilterField(
                                                            query = librarySearchQuery,
                                                            onQueryChange = { onLibrarySearchQueryChange(it) }
                                                        )
                                                    }
                                                }
                                            }

                                            if (sortedFavorites.isEmpty()) {
                                                item(key = "empty_favorites") {
                                                    LibraryEmptyState(
                                                        icon = Icons.Rounded.FavoriteBorder,
                                                        iconTint = DarkRefTheme.AccentPink,
                                                        title = "Немає улюблених треків",
                                                        subtitle = "Натисніть іконку серця біля будь-якої пісні, щоб додати її сюди"
                                                    )
                                                }
                                            } else {
                                                items(
                                                    items = sortedFavorites,
                                                    key = { "fav_${it.id}" },
                                                    contentType = { "track" }
                                                ) { track ->
                                                    val isCurrent = areTrackIdsEqual(currentOrRememberedTrack?.id, track.id)
                                                    val isPlaying = isCurrent && isPlaybackPlaying
                                                    TrackItemRow(
                                                        track = track,
                                                        onPlay = {
                                                            handleTrackPlayPause(track) {
                                                                viewModel.playQueue(
                                                                    sortedFavorites,
                                                                    sortedFavorites.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
                                                                )
                                                            }
                                                        },
                                                        isFavorite = true,
                                                        isDownloaded = track.id in downloadedTrackIds || track.id in downloadedOnDeviceIdSet,
                                                        isCurrentTrack = isCurrent,
                                                        isPlayingThisTrack = isPlaying,
                                                        onToggleFavorite = { viewModel.toggleLocalFavorite(track) },
                                                        onAddToQueue = { enqueueManually(track) },
                                                        onAddToPlaylist = { onAddTracksToPlaylist(listOf(track)) },
                                                        onOpenPlayer = onOpenNowPlaying,
                                                        onPlaySimilar = {
                                                            onPlaySimilar(track)
                                                            viewModel.loadSimilarTracks(track)
                                                        },
                                                        onTrackCardClick = {
                                                            handleTrackPlayPause(track) {
                                                                viewModel.playQueue(
                                                                    sortedFavorites,
                                                                    sortedFavorites.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
                                                                )
                                                            }
                                                            onOpenNowPlaying()
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        LibrarySubTab.PLAYLISTS -> {
                                            item(key = "library_external_playlists_cta") {
                                                val (extInteraction, extScale) = rememberTactilePressScale(0.975f)
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .graphicsLayer {
                                                            scaleX = extScale
                                                            scaleY = extScale
                                                        }
                                                        .clip(RoundedCornerShape(16.dp))
                                                        .background(DarkRefTheme.SurfaceCard)
                                                        .border(1.dp, DarkRefTheme.HairlineBorder, RoundedCornerShape(16.dp))
                                                        .clickable(
                                                            interactionSource = extInteraction,
                                                            indication = LocalIndication.current
                                                        ) { onOpenExternalPlaylists() }
                                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .size(38.dp)
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f)),
                                                            contentAlignment = Alignment.Center
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                                                contentDescription = null,
                                                                tint = DarkRefTheme.AccentAmber,
                                                                modifier = Modifier.size(20.dp)
                                                            )
                                                        }
                                                        Column {
                                                            Text(
                                                                text = stringResource(R.string.playlist_import_btn),
                                                                fontSize = 14.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = DarkRefTheme.TextPrimary
                                                            )
                                                            Text(
                                                                text = "Пошук або посилання з YouTube",
                                                                fontSize = 11.5.sp,
                                                                color = DarkRefTheme.TextSecondary
                                                            )
                                                        }
                                                    }
                                                    Icon(
                                                        imageVector = Icons.Rounded.PlayArrow,
                                                        contentDescription = null,
                                                        tint = DarkRefTheme.AccentAmber,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }

                                            item(key = "library_playlists_header") {
                                                var isCreatePlaylistExpanded by remember { mutableStateOf(false) }
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 6.dp, bottom = 2.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                        ) {
                                                            Text(
                                                                text = stringResource(R.string.header_playlists),
                                                                fontWeight = FontWeight.Bold,
                                                                fontSize = 16.sp,
                                                                color = DarkRefTheme.TextPrimary
                                                            )
                                                            Text(
                                                                text = "${localPlaylists.size}",
                                                                fontSize = 12.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = DarkRefTheme.AccentAmber,
                                                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                                                                modifier = Modifier
                                                                    .clip(CircleShape)
                                                                    .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f))
                                                                    .padding(horizontal = 9.dp, vertical = 2.dp)
                                                            )
                                                        }

                                                        Surface(
                                                            onClick = { isCreatePlaylistExpanded = !isCreatePlaylistExpanded },
                                                            shape = CircleShape,
                                                            color = if (isCreatePlaylistExpanded) DarkRefTheme.SurfaceCardElevated else DarkRefTheme.PrimaryCtaBg
                                                        ) {
                                                            Row(
                                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = if (isCreatePlaylistExpanded) Icons.Rounded.Close else Icons.Rounded.Add,
                                                                    contentDescription = null,
                                                                    tint = if (isCreatePlaylistExpanded) DarkRefTheme.TextSecondary else DarkRefTheme.PrimaryCtaFg,
                                                                    modifier = Modifier.size(15.dp)
                                                                )
                                                                Text(
                                                                    text = if (isCreatePlaylistExpanded) "Сховати" else "Новий",
                                                                    fontSize = 12.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = if (isCreatePlaylistExpanded) DarkRefTheme.TextPrimary else DarkRefTheme.PrimaryCtaFg
                                                                )
                                                            }
                                                        }
                                                    }

                                                    AnimatedVisibility(
                                                        visible = isCreatePlaylistExpanded,
                                                        enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                                        exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            OutlinedTextField(
                                                                value = newPlaylistNameInput,
                                                                onValueChange = { onNewPlaylistNameChange(it) },
                                                                placeholder = {
                                                                    Text(
                                                                        text = stringResource(R.string.new_playlist_hint),
                                                                        fontSize = 12.5.sp,
                                                                        color = DarkRefTheme.TextMuted
                                                                    )
                                                                },
                                                                modifier = Modifier.weight(1f),
                                                                singleLine = true,
                                                                shape = RoundedCornerShape(12.dp),
                                                                colors = OutlinedTextFieldDefaults.colors(
                                                                    focusedTextColor = DarkRefTheme.TextPrimary,
                                                                    unfocusedTextColor = DarkRefTheme.TextPrimary,
                                                                    focusedBorderColor = DarkRefTheme.AccentAmber,
                                                                    unfocusedBorderColor = DarkRefTheme.HairlineBorder,
                                                                    focusedContainerColor = DarkRefTheme.SurfaceCard,
                                                                    unfocusedContainerColor = DarkRefTheme.SurfaceCard
                                                                )
                                                            )
                                                            Button(
                                                                enabled = newPlaylistNameInput.isNotBlank(),
                                                                onClick = {
                                                                    if (newPlaylistNameInput.isNotBlank()) {
                                                                        val name = newPlaylistNameInput.trim()
                                                                        viewModel.createPlaylist(name)
                                                                        onNewPlaylistNameChange("")
                                                                        isCreatePlaylistExpanded = false
                                                                        Toast.makeText(context, "Плейліст «$name» створено", Toast.LENGTH_SHORT).show()
                                                                    }
                                                                },
                                                                shape = RoundedCornerShape(12.dp),
                                                                colors = ButtonDefaults.buttonColors(
                                                                    containerColor = DarkRefTheme.PrimaryCtaBg,
                                                                    disabledContainerColor = DarkRefTheme.SurfaceCardElevated
                                                                ),
                                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                                                modifier = Modifier.height(50.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.Add,
                                                                    contentDescription = null,
                                                                    tint = if (newPlaylistNameInput.isNotBlank()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                    modifier = Modifier.size(16.dp)
                                                                )
                                                                Spacer(modifier = Modifier.width(4.dp))
                                                                Text(
                                                                    text = stringResource(R.string.btn_create),
                                                                    fontSize = 12.5.sp,
                                                                    color = if (newPlaylistNameInput.isNotBlank()) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextMuted,
                                                                    fontWeight = FontWeight.Bold
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            if (localPlaylists.isEmpty()) {
                                                item(key = "empty_playlists") {
                                                    LibraryEmptyState(
                                                        icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                                                        title = "Немає власних плейлістів",
                                                        subtitle = "Введіть назву вище та створіть власну добірку або збережіть плейлист з YouTube"
                                                    )
                                                }
                                            } else {
                                                items(
                                                    items = localPlaylists,
                                                    key = { "pl_${it.id}" },
                                                    contentType = { "playlist" }
                                                ) { pl ->
                                                    LocalPlaylistCard(
                                                        playlist = pl,
                                                        viewModel = viewModel,
                                                        isExpanded = expandedPlaylistId == pl.id,
                                                        onToggleExpand = {
                                                            onExpandedPlaylistIdChange(if (expandedPlaylistId == pl.id) null else pl.id)
                                                        },
                                                        onDelete = { onRequestDeletePlaylist(pl) },
                                                        onPlayAll = { viewModel.playLocalPlaylist(pl.id) }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
}

@Composable
private fun LibraryCollectionHeaderCard(
    title: String,
    count: Int,
    canSearch: Boolean,
    isSearchVisible: Boolean,
    onToggleSearch: () -> Unit,
    hasTracks: Boolean,
    onPlayAll: () -> Unit,
    onShufflePlay: () -> Unit,
    trackSortOrder: TrackSortOrder,
    onSelectSortOrder: (TrackSortOrder) -> Unit,
    showMultiSelectToggle: Boolean = false,
    isMultiSelectMode: Boolean = false,
    onToggleMultiSelect: (() -> Unit)? = null
) {
    val (playInteraction, playScale) = rememberTactilePressScale(0.94f)
    // Frameless Library Action Strip (no outer double box border)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (hasTracks) {
                    Surface(
                        onClick = onPlayAll,
                        interactionSource = playInteraction,
                        shape = CircleShape,
                        color = DarkRefTheme.PrimaryCtaBg,
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = playScale
                                scaleY = playScale
                            }
                            .heightIn(min = 40.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = DarkRefTheme.PrimaryCtaFg,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Грати ($count)",
                                fontSize = 12.sp,
                                color = DarkRefTheme.PrimaryCtaFg,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(DarkRefTheme.SurfaceCard)
                            .border(1.dp, DarkRefTheme.HairlineBorder, CircleShape)
                            .clickable { onShufflePlay() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shuffle,
                            contentDescription = stringResource(R.string.btn_shuffle),
                            tint = DarkRefTheme.AccentAmber,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = DarkRefTheme.TextPrimary
                        )
                        Text(
                            text = "$count",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = DarkRefTheme.AccentAmber,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasTracks) {
                    Box(modifier = Modifier.weight(1f, fill = false)) {
                        TrackSortButton(
                            trackSortOrder = trackSortOrder,
                            onSelectOrder = onSelectSortOrder
                        )
                    }
                }

                if (canSearch) {
                    val searchBg by animateColorAsState(
                        targetValue = if (isSearchVisible) DarkRefTheme.AccentAmber.copy(alpha = 0.18f) else DarkRefTheme.SurfaceCard,
                        animationSpec = tween(160),
                        label = "LibSearchToggleBg"
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(searchBg)
                            .border(
                                1.dp,
                                if (isSearchVisible) DarkRefTheme.AccentAmber.copy(alpha = 0.5f) else DarkRefTheme.HairlineBorder,
                                CircleShape
                            )
                            .clickable { onToggleSearch() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isSearchVisible) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.lib_search_hint),
                            tint = if (isSearchVisible) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                if (showMultiSelectToggle && onToggleMultiSelect != null) {
                    val multiSelectBg by animateColorAsState(
                        targetValue = if (isMultiSelectMode) DarkRefTheme.AccentAmber.copy(alpha = 0.18f) else DarkRefTheme.SurfaceCard,
                        animationSpec = tween(160),
                        label = "MultiSelectBg"
                    )
                    val multiSelectBorder by animateColorAsState(
                        targetValue = if (isMultiSelectMode) DarkRefTheme.AccentAmber.copy(alpha = 0.6f) else DarkRefTheme.HairlineBorder,
                        animationSpec = tween(160),
                        label = "MultiSelectBorder"
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(multiSelectBg)
                            .border(1.dp, multiSelectBorder, CircleShape)
                            .clickable { onToggleMultiSelect() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isMultiSelectMode) Icons.Rounded.Close else Icons.Rounded.Checklist,
                            contentDescription = if (isMultiSelectMode) stringResource(R.string.btn_close_selection) else stringResource(R.string.btn_select_multiple),
                            tint = if (isMultiSelectMode) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackSortButton(
    trackSortOrder: TrackSortOrder,
    onSelectOrder: (TrackSortOrder) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val isCustomSort = trackSortOrder != TrackSortOrder.DEFAULT
    Box {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(20.dp),
            color = if (isCustomSort) DarkRefTheme.AccentAmber.copy(alpha = 0.18f) else DarkRefTheme.SurfaceCardElevated,
            border = BorderStroke(1.dp, if (isCustomSort) DarkRefTheme.AccentAmber.copy(alpha = 0.6f) else DarkRefTheme.HairlineBorder)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                    contentDescription = stringResource(R.string.sort_button),
                    tint = if (isCustomSort) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = stringResource(trackSortOrder.labelResId),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isCustomSort) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(DarkRefTheme.SurfaceCardElevated)
        ) {
            TrackSortOrder.values().forEach { order ->
                val isCurrent = trackSortOrder == order
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (isCurrent) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = DarkRefTheme.AccentAmber,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Spacer(modifier = Modifier.size(16.dp))
                            }
                            Text(
                                text = stringResource(order.labelResId),
                                color = if (isCurrent) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    },
                    onClick = {
                        onSelectOrder(order)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun LibraryFilterField(
    query: String,
    onQueryChange: (String) -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(stringResource(R.string.lib_search_hint), fontSize = 13.sp, color = DarkRefTheme.TextMuted) },
        leadingIcon = {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = DarkRefTheme.TextMuted,
                modifier = Modifier.size(18.dp)
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.btn_close),
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = DarkRefTheme.TextPrimary,
            unfocusedTextColor = DarkRefTheme.TextPrimary,
            focusedBorderColor = DarkRefTheme.AccentAmber,
            unfocusedBorderColor = DarkRefTheme.HairlineBorder,
            focusedContainerColor = DarkRefTheme.SurfaceCard,
            unfocusedContainerColor = DarkRefTheme.SurfaceCard
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun LibraryEmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    iconTint: Color = DarkRefTheme.AccentAmber
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 40.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(iconTint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(28.dp)
            )
        }
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = DarkRefTheme.TextPrimary,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            fontSize = 12.5.sp,
            color = DarkRefTheme.TextSecondary,
            textAlign = TextAlign.Center
        )
    }
}
