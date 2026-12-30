package com.musicplayer.android.ui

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
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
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
import com.musicplayer.android.core.database.PlayHistoryEntity
import com.musicplayer.android.core.online.CuratedPlaylist
import com.musicplayer.android.core.online.ExternalPlaylistSource
import com.musicplayer.android.core.audio.AudioEffectsState
import com.musicplayer.android.core.session.SessionManager
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.vector.ImageVector
import com.musicplayer.android.MusicPlayerApp

@Composable
fun AppShell() {
    val context = LocalContext.current
    val app = context.applicationContext as android.app.Application
    val viewModel: MainPlayerViewModel = viewModel(
        factory = remember {
            object : androidx.lifecycle.ViewModelProvider.Factory {
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                    val container = (app as MusicPlayerApp).container
                    @Suppress("UNCHECKED_CAST")
                    return MainPlayerViewModel(
                        application = app,
                        playerController = container.playerController,
                        apiService = container.createMainApiService(),
                        sessionManager = container.sessionManager,
                        ownsPlayerController = false
                    ) as T
                }
            }
        }
    )

    // Isolated low-frequency playback states (prevents whole-screen recomposition on position ticks!)
    val currentPlayingTrack by remember(viewModel) {
        viewModel.playbackState.map { it.currentTrack }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.playbackState.value.currentTrack)

    val isPlaybackPlaying by remember(viewModel) {
        viewModel.playbackState.map { it.isPlaying }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.playbackState.value.isPlaying)

    val playbackErrorMessage by remember(viewModel) {
        viewModel.playbackState.map { it.errorMessage }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)

    val isPlaybackShuffleEnabled by remember(viewModel) {
        viewModel.playbackState.map { it.shuffleModeEnabled }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.playbackState.value.shuffleModeEnabled)

    val playbackRepeatMode by remember(viewModel) {
        viewModel.playbackState.map { it.repeatMode }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.playbackState.value.repeatMode)

    val localTracks by viewModel.localTracks.collectAsStateWithLifecycle()
    val trendingOnlineTracks by viewModel.trendingOnlineTracks.collectAsStateWithLifecycle()
    val searchUiResults by viewModel.searchUiResults.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()
    val authStatus by viewModel.authStatusMessage.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()

    val audioEffectsState by viewModel.audioEffectsState.collectAsStateWithLifecycle()
    val localFavorites by viewModel.localFavorites.collectAsStateWithLifecycle()
    val playHistory by viewModel.playHistory.collectAsStateWithLifecycle()
    val localPlaylists by viewModel.localPlaylists.collectAsStateWithLifecycle()
    val homeSimilarTracks by viewModel.homeSimilarTracks.collectAsStateWithLifecycle()
    val homeSimilarSeedTitle by viewModel.homeSimilarSeedTitle.collectAsStateWithLifecycle()
    val isHomeSimilarLoading by viewModel.isHomeSimilarLoading.collectAsStateWithLifecycle()
    val downloadedTrackIds by viewModel.downloadedTrackIds.collectAsStateWithLifecycle()
    val validDownloadedEntities by viewModel.downloadedTracks.collectAsStateWithLifecycle()
    val curatedPlaylists by viewModel.curatedPlaylists.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()

    // Navigation and Dialog States
    var currentTab by rememberSaveable { mutableStateOf(NavigationTab.HOME) }
    var showAccountDialog by remember { mutableStateOf(false) }
    var showEqualizerDialog by remember { mutableStateOf(false) }
    var showWhatsNewDialog by remember { mutableStateOf(AppUpdateManager.shouldShowWhatsNew(context)) }
    var availableRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var updateDownloadProgress by remember { mutableFloatStateOf(0f) }
    var pendingApkToInstall by remember { mutableStateOf<java.io.File?>(null) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (AppUpdateManager.canInstallPackages(context)) {
            val apk = pendingApkToInstall ?: AppUpdateManager.consumePendingInstallApk(context)
            pendingApkToInstall = null
            if (apk != null && apk.exists()) {
                if (!AppUpdateManager.launchApkInstaller(context, apk)) {
                    Toast.makeText(context, "Не вдалося відкрити інсталятор оновлення", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Resume pending update APK install if returning after granting permission, then check GitHub Releases (once per 24h)
    LaunchedEffect(Unit) {
        if (AppUpdateManager.canInstallPackages(context)) {
            val pendingApk = AppUpdateManager.consumePendingInstallApk(context)
            if (pendingApk != null) {
                if (!AppUpdateManager.launchApkInstaller(context, pendingApk)) {
                    Toast.makeText(context, "Не вдалося відкрити інсталятор оновлення", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val release = AppUpdateManager.checkForUpdate(context, force = false)
        if (release != null) {
            availableRelease = release
        }
    }
    var showExternalPlaylistsDialog by remember { mutableStateOf(false) }
    var showNowPlayingSheet by remember { mutableStateOf(false) }
    var similarTracksSeedTrack by remember { mutableStateOf<AudioTrack?>(null) }
    var tracksToAddToPlaylist by remember { mutableStateOf<List<AudioTrack>?>(null) }
    var pendingDeleteTracks by remember { mutableStateOf<List<AudioTrack>?>(null) }
    var pendingSystemDeleteTracks by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var pendingDeletePlaylist by remember { mutableStateOf<LocalPlaylistEntity?>(null) }

    // Search and Selection States
    var searchInput by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val unifiedSearchQuery = searchInput.text
    var isSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchSourceFilter by rememberSaveable { mutableStateOf(SearchSourceFilter.ALL) }
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var selectedTrackIds by remember { mutableStateOf(setOf<String>()) }
    var currentRadioIndex by rememberSaveable { mutableStateOf(0) }
    var expandedPlaylistId by remember { mutableStateOf<Long?>(null) }
    var newPlaylistNameInput by remember { mutableStateOf("") }
    var librarySubTab by rememberSaveable { mutableStateOf(LibrarySubTab.ON_DEVICE) }
    var librarySearchQuery by rememberSaveable { mutableStateOf("") }
    var isLibrarySearchVisible by remember { mutableStateOf(false) }
    var trackSortOrder by rememberSaveable { mutableStateOf(TrackSortOrder.DEFAULT) }

    val onDeviceTrackEntries = remember(localTracks, validDownloadedEntities) {
        val fromMediaStore = localTracks.map { local ->
            TrackDownloadManager.enrichLocalTrackWithCachedArtwork(local, validDownloadedEntities)
        }
        val extraAppDownloads = validDownloadedEntities.filter { entity ->
            localTracks.none { local -> TrackDownloadManager.doesCachedEntityMatchLocalTrack(entity, local) }
        }.map { it.toAudioTrack() to true }
        (extraAppDownloads + fromMediaStore)
    }
    val downloadedOnDeviceIdSet = remember(onDeviceTrackEntries) {
        onDeviceTrackEntries.filter { it.second }.map { it.first.id }.toHashSet()
    }
    val selectedOnDeviceTracks = remember(onDeviceTrackEntries, selectedTrackIds) {
        onDeviceTrackEntries.map { it.first }.filter { it.id in selectedTrackIds }
    }
    val filteredOnDeviceTracks = remember(
        onDeviceTrackEntries,
        librarySearchQuery,
        trackSortOrder
    ) {
        val query = librarySearchQuery.trim()
        onDeviceTrackEntries
            .asSequence()
            .map { it.first }
            .filter {
                query.isBlank() ||
                    it.title.contains(query, ignoreCase = true) ||
                    it.artist.contains(query, ignoreCase = true)
            }
            .toList()
            .sortedByOrder(trackSortOrder)
    }

    val sortedFavorites = remember(localFavorites, trackSortOrder, librarySearchQuery) {
        val query = librarySearchQuery.trim()
        localFavorites
            .map { it.toAudioTrack() }
            .filter {
                query.isBlank() ||
                    it.title.contains(query, ignoreCase = true) ||
                    it.artist.contains(query, ignoreCase = true)
            }
            .sortedByOrder(trackSortOrder)
    }
    val favoriteTrackIds = remember(localFavorites) {
        localFavorites.map { it.id }.toHashSet()
    }

    val deviceDeleteConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val pending = pendingSystemDeleteTracks
        pendingSystemDeleteTracks = emptyList()
        if (result.resultCode == Activity.RESULT_OK && pending.isNotEmpty()) {
            coroutineScope.launch {
                viewModel.completePendingDeviceTrackDeletion(pending)
                val remainingSelection = selectedTrackIds.filterNot { selId ->
                    pending.any { p -> areTrackIdsEqual(p.id, selId) }
                }.toSet()
                selectedTrackIds = remainingSelection
                if (remainingSelection.isEmpty()) isMultiSelectMode = false
                Toast.makeText(context, "Видалено з пристрою: ${pending.size}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val executeDeviceTrackDeletion: (List<AudioTrack>) -> Unit = { tracks ->
        coroutineScope.launch {
            val res = viewModel.deleteDeviceTracks(tracks)
            val pendingIds = res.pendingTracks.map { it.id }
            if (res.deletedCount > 0) {
                val immediatelyDeleted = tracks.filterNot { t -> pendingIds.any { pId -> areTrackIdsEqual(pId, t.id) } }
                val remainingSelection = selectedTrackIds.filterNot { selId ->
                    immediatelyDeleted.any { target -> areTrackIdsEqual(target.id, selId) }
                }.toSet()
                selectedTrackIds = remainingSelection
                if (remainingSelection.isEmpty() && res.pendingIntentSender == null) {
                    isMultiSelectMode = false
                }
            }
            if (res.deletedCount > 0 && res.pendingIntentSender == null) {
                Toast.makeText(context, "Видалено з пристрою: ${res.deletedCount}", Toast.LENGTH_SHORT).show()
            }
            if (res.pendingIntentSender != null) {
                pendingSystemDeleteTracks = res.pendingTracks
                try {
                    deviceDeleteConsentLauncher.launch(
                        IntentSenderRequest.Builder(res.pendingIntentSender).build()
                    )
                } catch (e: Exception) {
                    pendingSystemDeleteTracks = emptyList()
                    Toast.makeText(context, "Не вдалося відкрити системне підтвердження видалення", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Sync radio index
    LaunchedEffect(currentPlayingTrack) {
        val track = currentPlayingTrack
        if (track != null && track.isLiveStream) {
            val stations = MainPlayerViewModel.DEFAULT_UA_RADIO_STATIONS
            val idx = stations.indexOfFirst { it.name == track.title }
            if (idx >= 0) {
                currentRadioIndex = idx
            }
        }
    }

    // Invalidate the previous epoch synchronously in the input handler, before the next frame.
    fun changeSearchInput(value: TextFieldValue, filter: SearchSourceFilter = searchSourceFilter) {
        searchInput = value
        searchSourceFilter = filter
        viewModel.updateSearchQuery(if (value.composition == null) value.text else "", filter)
    }

    fun changeSearch(query: String) {
        changeSearchInput(TextFieldValue(query, TextRange(query.length)))
    }

    LaunchedEffect(isOnline) {
        viewModel.updateSearchQuery(if (searchInput.composition == null) searchInput.text else "", searchSourceFilter)
    }

    // Contextual runtime permissions (never request on cold start; never nag after refusal)
    val sessionManager = remember(app) { (app as MusicPlayerApp).container.sessionManager }
    val audioPermissionName = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }
    fun checkAudioPermissionGranted(): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            audioPermissionName
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    fun checkNotificationPermissionGranted(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun checkBluetoothPermissionGranted(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    var hasAudioPermission by remember { mutableStateOf(checkAudioPermissionGranted()) }
    var hasNotificationPermission by remember { mutableStateOf(checkNotificationPermissionGranted()) }
    var hasBluetoothPermission by remember { mutableStateOf(checkBluetoothPermissionGranted()) }
    var showNotificationRationaleBanner by rememberSaveable { mutableStateOf(false) }
    var bluetoothHintDismissed by remember {
        mutableStateOf(sessionManager.isPermissionRationaleDismissed("bluetooth"))
    }

    fun openAppPermissionSettings() {
        val settingsIntent = android.content.Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", context.packageName, null)
        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(settingsIntent) }.onFailure {
            Toast.makeText(context, context.getString(R.string.permission_settings), Toast.LENGTH_SHORT).show()
        }
    }

    fun shouldShowPermRationale(permission: String): Boolean {
        val activity = context as? Activity ?: return false
        return androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val nowGranted = granted || checkAudioPermissionGranted()
        hasAudioPermission = nowGranted
        if (nowGranted) {
            viewModel.loadLocalTracks()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted || checkNotificationPermissionGranted()
        if (hasNotificationPermission) {
            showNotificationRationaleBanner = false
        }
    }

    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasBluetoothPermission = granted || checkBluetoothPermissionGranted()
        if (hasBluetoothPermission) {
            bluetoothHintDismissed = true
        }
    }

    val requestAudioPermissionExplicitly: () -> Unit = {
        val decision = SessionManager.decidePermissionAction(
            isGranted = checkAudioPermissionGranted(),
            wasPromptedBefore = sessionManager.wasPermissionPrompted(audioPermissionName),
            shouldShowRationale = shouldShowPermRationale(audioPermissionName),
            isRationaleDismissed = sessionManager.isPermissionRationaleDismissed("audio"),
            explicitUserAction = true
        )
        when (decision) {
            SessionManager.PermissionPromptDecision.ALREADY_GRANTED -> {
                hasAudioPermission = true
                viewModel.loadLocalTracks()
            }
            SessionManager.PermissionPromptDecision.OPEN_APP_SETTINGS -> {
                Toast.makeText(context, context.getString(R.string.permission_audio_desc), Toast.LENGTH_LONG).show()
                openAppPermissionSettings()
            }
            else -> {
                sessionManager.markPermissionPrompted(audioPermissionName)
                audioPermissionLauncher.launch(audioPermissionName)
            }
        }
    }

    val requestNotificationPermissionExplicitly: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            showNotificationRationaleBanner = false
            val perm = Manifest.permission.POST_NOTIFICATIONS
            val decision = SessionManager.decidePermissionAction(
                isGranted = checkNotificationPermissionGranted(),
                wasPromptedBefore = sessionManager.wasPermissionPrompted(perm),
                shouldShowRationale = shouldShowPermRationale(perm),
                isRationaleDismissed = sessionManager.isPermissionRationaleDismissed("notifications"),
                explicitUserAction = true
            )
            when (decision) {
                SessionManager.PermissionPromptDecision.ALREADY_GRANTED -> {
                    hasNotificationPermission = true
                }
                SessionManager.PermissionPromptDecision.OPEN_APP_SETTINGS -> {
                    Toast.makeText(context, context.getString(R.string.permission_notification_desc), Toast.LENGTH_LONG).show()
                    openAppPermissionSettings()
                }
                else -> {
                    sessionManager.markPermissionPrompted(perm)
                    notificationPermissionLauncher.launch(perm)
                }
            }
        }
    }

    val requestBluetoothPermissionExplicitly: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val perm = Manifest.permission.BLUETOOTH_CONNECT
            val decision = SessionManager.decidePermissionAction(
                isGranted = checkBluetoothPermissionGranted(),
                wasPromptedBefore = sessionManager.wasPermissionPrompted(perm),
                shouldShowRationale = shouldShowPermRationale(perm),
                isRationaleDismissed = sessionManager.isPermissionRationaleDismissed("bluetooth"),
                explicitUserAction = true
            )
            when (decision) {
                SessionManager.PermissionPromptDecision.ALREADY_GRANTED -> {
                    hasBluetoothPermission = true
                }
                SessionManager.PermissionPromptDecision.OPEN_APP_SETTINGS -> {
                    Toast.makeText(context, context.getString(R.string.permission_bluetooth_desc), Toast.LENGTH_LONG).show()
                    openAppPermissionSettings()
                }
                else -> {
                    sessionManager.markPermissionPrompted(perm)
                    bluetoothPermissionLauncher.launch(perm)
                }
            }
        }
    }

    // Silent startup check: load local tracks only if permission was already granted earlier
    LaunchedEffect(Unit) {
        if (checkAudioPermissionGranted()) {
            hasAudioPermission = true
            viewModel.loadLocalTracks()
        }
    }

    // Recovery observer: detect permissions granted in Android System Settings upon returning
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val audioNow = checkAudioPermissionGranted()
                val hadAudio = hasAudioPermission
                hasAudioPermission = audioNow
                if (!hadAudio && audioNow) {
                    viewModel.loadLocalTracks()
                }
                val notifNow = checkNotificationPermissionGranted()
                hasNotificationPermission = notifNow
                if (notifNow) {
                    showNotificationRationaleBanner = false
                }
                hasBluetoothPermission = checkBluetoothPermissionGranted()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Offer non-blocking notification rationale once when playback actually starts (never after refusal)
    LaunchedEffect(isPlaybackPlaying, hasNotificationPermission) {
        if (isPlaybackPlaying && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            val perm = Manifest.permission.POST_NOTIFICATIONS
            val decision = SessionManager.decidePermissionAction(
                isGranted = false,
                wasPromptedBefore = sessionManager.wasPermissionPrompted(perm),
                shouldShowRationale = shouldShowPermRationale(perm),
                isRationaleDismissed = sessionManager.isPermissionRationaleDismissed("notifications"),
                explicitUserAction = false
            )
            if (decision == SessionManager.PermissionPromptDecision.SHOW_CONTEXTUAL_RATIONALE) {
                showNotificationRationaleBanner = true
            }
        }
    }

    LaunchedEffect(playbackErrorMessage) {
        val error = playbackErrorMessage
        if (!error.isNullOrBlank()) {
            Toast.makeText(context, error, Toast.LENGTH_LONG).show()
        }
    }

    val playOnlineSafely: (() -> Unit) -> Unit = { action ->
        if (isOnline) {
            action()
        } else {
            Toast.makeText(
                context,
                context.getString(R.string.offline_error_toast),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val lastSession = remember { viewModel.getLastPlayedTrack() }
    val rememberedTrack = lastSession?.first
    val rememberedPosition = lastSession?.second ?: 0L
    val currentOrRememberedTrack = currentPlayingTrack ?: rememberedTrack

    // Full adaptive palette extraction from current track artwork when enabled
    val dynamicArtworkEnabled = AppAppearanceStore.settings.dynamicArtworkAccent
    LaunchedEffect(currentOrRememberedTrack?.artworkUrl, dynamicArtworkEnabled) {
        if (dynamicArtworkEnabled) {
            val extracted = ArtworkColorExtractor.extractPalette(context, currentOrRememberedTrack?.artworkUrl)
            // If track/radio has no artwork, keep current dark dynamic palette (or safe studio dark)
            // so switching to Radio never flashes back to a previous light/white manual theme
            val safeFallback = AppAppearanceStore.dynamicPalette
                ?: com.musicplayer.android.ui.theme.ArtworkPalette(
                    backgroundArgb = 0xFF14171E.toInt(),
                    accentArgb = 0xFFE5955D.toInt()
                )
            AppAppearanceStore.applyDynamicPalette(extracted ?: safeFallback)
        } else {
            AppAppearanceStore.applyDynamicPalette(null)
        }
    }

    // Keep Home Screen Widget synchronized with current playback, controls, theme & favorite state
    LaunchedEffect(
        currentOrRememberedTrack?.id,
        currentOrRememberedTrack?.title,
        currentOrRememberedTrack?.artist,
        currentOrRememberedTrack?.artworkUrl,
        isPlaybackPlaying,
        favoriteTrackIds,
        isPlaybackShuffleEnabled,
        playbackRepeatMode,
        AppAppearanceStore.settings,
        AppAppearanceStore.dynamicPalette
    ) {
        val tr = currentOrRememberedTrack
        if (tr != null) {
            val liveState = viewModel.playbackState.value
            val dur = liveState.durationMs.takeIf { it > 0L } ?: tr.durationMs
            val pos = liveState.currentPositionMs
            val pct = if (dur > 0L) ((pos * 100L) / dur).toInt().coerceIn(0, 100) else 0
            MusicWidgetProvider.updateWidgetState(
                context = context,
                trackId = tr.id,
                title = tr.title,
                artist = tr.artist,
                artworkUrl = tr.artworkUrl,
                isPlaying = isPlaybackPlaying,
                isFavorite = tr.id in favoriteTrackIds,
                progressPercent = pct,
                audioUrl = tr.audioUrl,
                isShuffle = isPlaybackShuffleEnabled,
                repeatMode = playbackRepeatMode,
                isLiveStream = tr.isLiveStream
            )
        }
    }

    val handleTrackPlayPause: (AudioTrack, () -> Unit) -> Unit = { track, defaultStartQueue ->
        if (unifiedSearchQuery.isNotBlank()) {
            viewModel.saveSearchToHistory(unifiedSearchQuery)
        }
        val isCurrent = areTrackIdsEqual(currentPlayingTrack?.id, track.id) ||
                (currentPlayingTrack == null && areTrackIdsEqual(rememberedTrack?.id, track.id))
        if (isCurrent) {
            if (isPlaybackPlaying) viewModel.pause() else viewModel.play()
        } else {
            defaultStartQueue()
        }
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    val homeListState = rememberLazyListState()
    val featuredRowState = rememberLazyListState()
    val similarRowState = rememberLazyListState()
    var homeDiscoveryMode by rememberSaveable { mutableStateOf(HomeDiscoveryMode.PLAYLISTS) }
    var homePlaylistsExpanded by rememberSaveable { mutableStateOf(false) }
    var homeGenresExpanded by rememberSaveable { mutableStateOf(false) }
    val radioListState = rememberLazyListState()
    val onDeviceListState = rememberLazyListState()
    val favoritesListState = rememberLazyListState()
    val playlistsListState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    var didResetFeaturedToTop by remember { mutableStateOf(false) }

    val homeGreeting = remember(currentTab) {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        when (hour) {
            in 5..11 -> "Добрий ранок"
            in 12..17 -> "Добрий день"
            in 18..22 -> "Добрий вечір"
            else -> "Доброї ночі"
        }
    }

    val currentTabTitle = when {
        isSearchExpanded -> "Пошук"
        currentTab == NavigationTab.HOME -> homeGreeting
        currentTab == NavigationTab.RADIO -> "Радіоефір"
        currentTab == NavigationTab.LIBRARY -> "Медіатека"
        else -> "Профіль"
    }

    val currentTabSubtitle = when {
        isSearchExpanded -> "Пошук треків і виконавців"
        currentTab == NavigationTab.HOME -> "Персональний потік"
        currentTab == NavigationTab.RADIO -> "Живі хвилі · FM"
        currentTab == NavigationTab.LIBRARY -> "Треки та плейлісти"
        else -> "Профіль і налаштування"
    }

    // Keep "Популярне зараз" anchored at index 0 when online trending tracks arrive after local scan
    LaunchedEffect(trendingOnlineTracks.isNotEmpty()) {
        if (trendingOnlineTracks.isNotEmpty() && !didResetFeaturedToTop) {
            didResetFeaturedToTop = true
            featuredRowState.scrollToItem(0)
        }
    }

    // Reset search scroll offset only when query or filter genuinely changes (preserve across tab/sheet returns)
    var lastScrolledSearchKey by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(unifiedSearchQuery, searchSourceFilter) {
        val key = "${unifiedSearchQuery.trim()}::${searchSourceFilter.name}"
        if (lastScrolledSearchKey.isNotEmpty() && lastScrolledSearchKey != key) {
            searchListState.scrollToItem(0)
        }
        lastScrolledSearchKey = key
    }

    LaunchedEffect(isSearchExpanded) {
        if (isSearchExpanded) {
            if (unifiedSearchQuery.isBlank()) {
                kotlinx.coroutines.delay(80)
                try {
                    searchFocusRequester.requestFocus()
                } catch (_: Exception) {
                }
            }
        } else {
            keyboardController?.hide()
        }
    }

    BackHandler(enabled = currentTab == NavigationTab.LIBRARY && isMultiSelectMode && !isSearchExpanded) {
        isMultiSelectMode = false
        selectedTrackIds = emptySet()
    }

    BackHandler(enabled = currentTab == NavigationTab.LIBRARY && (isLibrarySearchVisible || librarySearchQuery.isNotEmpty()) && !isSearchExpanded) {
        isLibrarySearchVisible = false
        librarySearchQuery = ""
    }

    BackHandler(enabled = isSearchExpanded) {
        isSearchExpanded = false
        keyboardController?.hide()
        focusManager.clearFocus()
    }

    val listContentPadding = PaddingValues(
        top = 8.dp,
        bottom = 14.dp,
        start = 16.dp,
        end = 16.dp
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkRefTheme.BackgroundDark)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Header and content are laid out in separate bounds; no translucent overlap.
        MainContentViewport(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            header = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DarkRefTheme.BackgroundDark)
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
                ) {
                    AppTopBar(
                        currentUser = currentUser,
                        isOnline = isOnline,
                        onAccountClick = { showAccountDialog = true },
                        tabTitle = currentTabTitle,
                        subtitle = currentTabSubtitle,
                        isSearchExpanded = isSearchExpanded,
                        hasActiveSearchSession = unifiedSearchQuery.isNotBlank(),
                        onSearchToggleClick = {
                            if (isSearchExpanded) {
                                isSearchExpanded = false
                                keyboardController?.hide()
                                focusManager.clearFocus()
                            } else {
                                isSearchExpanded = true
                            }
                        }
                    )

                    AnimatedVisibility(
                        visible = isSearchExpanded,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = searchInput,
                                onValueChange = { value ->
                                    // Losing focus can finish composition after the field was closed.
                                    if (isSearchExpanded || searchInput.text.isNotEmpty()) changeSearchInput(value)
                                },
                                placeholder = {
                                    Text(
                                        stringResource(R.string.search_placeholder),
                                        fontSize = 13.5.sp,
                                        color = DarkRefTheme.TextMuted
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp, bottom = 2.dp)
                                    .focusRequester(searchFocusRequester),
                                shape = RoundedCornerShape(14.dp),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(
                                    onSearch = {
                                        // Gboard can send the explicit search action with the word still composing.
                                        if (searchInput.composition != null) {
                                            changeSearchInput(searchInput.copy(composition = null))
                                        }
                                        val trimmed = searchInput.text.trim()
                                        if (trimmed.isNotBlank()) {
                                            viewModel.saveSearchToHistory(trimmed)
                                        }
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                    }
                                ),
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = null,
                                        tint = if (unifiedSearchQuery.isNotEmpty()) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                trailingIcon = {
                                    IconButton(onClick = {
                                        if (unifiedSearchQuery.isNotEmpty()) {
                                            changeSearch("")
                                        } else {
                                            isSearchExpanded = false
                                            keyboardController?.hide()
                                            focusManager.clearFocus()
                                        }
                                    }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = if (unifiedSearchQuery.isNotEmpty()) "Очистити запит" else "Закрити пошук",
                                            tint = DarkRefTheme.TextSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = DarkRefTheme.TextPrimary,
                                    unfocusedTextColor = DarkRefTheme.TextPrimary,
                                    focusedContainerColor = DarkRefTheme.SurfaceCard,
                                    unfocusedContainerColor = DarkRefTheme.SurfaceCard,
                                    focusedBorderColor = DarkRefTheme.AccentAmber,
                                    unfocusedBorderColor = DarkRefTheme.HairlineBorder,
                                    cursorColor = DarkRefTheme.AccentAmber
                                )
                            )

                            if (unifiedSearchQuery.isBlank() && searchHistory.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = DarkRefTheme.SurfaceCardElevated,
                                    border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp, bottom = 2.dp)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = stringResource(R.string.search_history_title),
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = DarkRefTheme.TextSecondary
                                            )
                                            Text(
                                                text = stringResource(R.string.search_history_clear),
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = DarkRefTheme.AccentAmber,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable { viewModel.clearSearchHistory() }
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            items(
                                                items = searchHistory.take(6),
                                                key = { "hist_$it" }
                                            ) { historyItem ->
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = DarkRefTheme.SurfaceCard,
                                                    border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder)
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(6.dp))
                                                                .clickable {
                                                                    changeSearch(historyItem)
                                                                    viewModel.saveSearchToHistory(historyItem)
                                                                }
                                                                .padding(top = 2.dp, bottom = 2.dp, end = 4.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Rounded.History,
                                                                contentDescription = null,
                                                                tint = DarkRefTheme.AccentAmber,
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                            Spacer(modifier = Modifier.width(6.dp))
                                                            Text(
                                                                text = historyItem,
                                                                fontSize = 12.5.sp,
                                                                color = DarkRefTheme.TextPrimary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.widthIn(max = 160.dp)
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = { viewModel.removeSearchHistoryItem(historyItem) },
                                                            modifier = Modifier.size(24.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Rounded.Close,
                                                                contentDescription = stringResource(R.string.search_history_remove),
                                                                tint = DarkRefTheme.TextMuted,
                                                                modifier = Modifier.size(13.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            content = {
                if (isSearchExpanded) {
                    SearchScreen(
                        unifiedSearchQuery = unifiedSearchQuery,
                        searchUiResults = searchUiResults,
                        searchSourceFilter = searchSourceFilter,
                        currentOrRememberedTrack = currentOrRememberedTrack,
                        isPlaybackPlaying = isPlaybackPlaying,
                        favoriteTrackIds = favoriteTrackIds,
                        searchListState = searchListState,
                        listContentPadding = listContentPadding,
                        keyboardController = keyboardController,
                        focusManager = focusManager,
                        viewModel = viewModel,
                        hasAudioPermission = hasAudioPermission,
                        onRequestAudioPermission = requestAudioPermissionExplicitly,
                        onSearchSourceFilterChange = { changeSearchInput(searchInput, it) },
                        onQueryChange = { changeSearch(it) },
                        onOpenExternalPlaylists = { showExternalPlaylistsDialog = true },
                        onOpenNowPlaying = { showNowPlayingSheet = true },
                        onAddTrackToPlaylist = { track -> tracksToAddToPlaylist = listOf(track) },
                        onPlaySimilar = { track -> similarTracksSeedTrack = track },
                        handleTrackPlayPause = handleTrackPlayPause,
                        playOnlineSafely = playOnlineSafely
                    )
                } else {
                    Crossfade(
                        targetState = currentTab,
                        animationSpec = tween(170),
                        label = "MainTabCrossfade"
                    ) { activeTab ->
                        when (activeTab) {
                        NavigationTab.HOME -> {
                            HomeScreen(
                                trendingOnlineTracks = trendingOnlineTracks,
                                localTracks = localTracks,
                                playHistory = playHistory,
                                homeSimilarTracks = homeSimilarTracks,
                                homeSimilarSeedTitle = homeSimilarSeedTitle,
                                isHomeSimilarLoading = isHomeSimilarLoading,
                                curatedPlaylists = curatedPlaylists,
                                currentOrRememberedTrack = currentOrRememberedTrack,
                                isPlaybackPlaying = isPlaybackPlaying,
                                isOnline = isOnline,
                                favoriteTrackIds = favoriteTrackIds,
                                downloadedTrackIds = downloadedTrackIds,
                                homeListState = homeListState,
                                featuredRowState = featuredRowState,
                                similarRowState = similarRowState,
                                discoveryMode = homeDiscoveryMode,
                                onDiscoveryModeChange = { homeDiscoveryMode = it },
                                playlistsExpanded = homePlaylistsExpanded,
                                genresExpanded = homeGenresExpanded,
                                onPlaylistsExpandedChange = { homePlaylistsExpanded = it },
                                onGenresExpandedChange = { homeGenresExpanded = it },
                                listContentPadding = listContentPadding,
                                viewModel = viewModel,
                                onOpenExternalPlaylists = { showExternalPlaylistsDialog = true },
                                onOpenNowPlaying = { showNowPlayingSheet = true },
                                handleTrackPlayPause = handleTrackPlayPause,
                                playOnlineSafely = playOnlineSafely
                            )
                        }

                        NavigationTab.RADIO -> {
                            RadioScreen(
                                stations = MainPlayerViewModel.DEFAULT_UA_RADIO_STATIONS,
                                currentRadioIndex = currentRadioIndex,
                                currentPlayingTrack = currentPlayingTrack,
                                isPlaybackPlaying = isPlaybackPlaying,
                                radioListState = radioListState,
                                headerHeightDp = 0.dp,
                                listContentPadding = listContentPadding,
                                viewModel = viewModel,
                                onRadioIndexChange = { currentRadioIndex = it },
                                playOnlineSafely = playOnlineSafely
                            )
                        }

                        NavigationTab.LIBRARY -> {
                            LibraryScreen(
                                context = context,
                                librarySubTab = librarySubTab,
                                librarySearchQuery = librarySearchQuery,
                                isLibrarySearchVisible = isLibrarySearchVisible,
                                trackSortOrder = trackSortOrder,
                                isMultiSelectMode = isMultiSelectMode,
                                selectedTrackIds = selectedTrackIds,
                                expandedPlaylistId = expandedPlaylistId,
                                newPlaylistNameInput = newPlaylistNameInput,
                                onDeviceTrackEntries = onDeviceTrackEntries,
                                filteredOnDeviceTracks = filteredOnDeviceTracks,
                                selectedOnDeviceTracks = selectedOnDeviceTracks,
                                downloadedOnDeviceIdSet = downloadedOnDeviceIdSet,
                                downloadedTrackIds = downloadedTrackIds,
                                localFavorites = localFavorites,
                                sortedFavorites = sortedFavorites,
                                favoriteTrackIds = favoriteTrackIds,
                                localPlaylists = localPlaylists,
                                currentOrRememberedTrack = currentOrRememberedTrack,
                                isPlaybackPlaying = isPlaybackPlaying,
                                onDeviceListState = onDeviceListState,
                                favoritesListState = favoritesListState,
                                playlistsListState = playlistsListState,
                                headerHeightDp = 0.dp,
                                listContentPadding = listContentPadding,
                                viewModel = viewModel,
                                hasAudioPermission = hasAudioPermission,
                                onRequestAudioPermission = requestAudioPermissionExplicitly,
                                onLibrarySubTabChange = { librarySubTab = it },
                                onLibrarySearchQueryChange = { librarySearchQuery = it },
                                onSetLibrarySearchVisible = { isLibrarySearchVisible = it },
                                onTrackSortOrderChange = { trackSortOrder = it },
                                onToggleMultiSelect = { isMultiSelectMode = !isMultiSelectMode },
                                onSetMultiSelectMode = { isMultiSelectMode = it },
                                onSelectedTrackIdsChange = { selectedTrackIds = it },
                                onExpandedPlaylistIdChange = { expandedPlaylistId = it },
                                onNewPlaylistNameChange = { newPlaylistNameInput = it },
                                onRequestDeleteTracks = { pendingDeleteTracks = it },
                                onRequestDeletePlaylist = { pendingDeletePlaylist = it },
                                onAddTracksToPlaylist = { tracksToAddToPlaylist = it },
                                onPlaySimilar = { similarTracksSeedTrack = it },
                                onOpenExternalPlaylists = { showExternalPlaylistsDialog = true },
                                onOpenNowPlaying = { showNowPlayingSheet = true },
                                handleTrackPlayPause = handleTrackPlayPause
                            )
                        }

                        NavigationTab.PROFILE -> {
                            val serverHostLabel = remember {
                                viewModel.getBaseUrl()
                                    .removePrefix("http://")
                                    .removePrefix("https://")
                                    .trimEnd('/')
                            }
                            IsolatedProfileTab(
                                viewModel = viewModel,
                                currentUser = currentUser,
                                isOnline = isOnline,
                                serverHostLabel = serverHostLabel,
                                favoritesCount = localFavorites.size,
                                playlistsCount = localPlaylists.size,
                                downloadedCount = downloadedTrackIds.size,
                                localTracksCount = localTracks.size,
                                audioEffectsState = audioEffectsState,
                                contentPadding = listContentPadding,
                                onOpenAccount = { showAccountDialog = true },
                                onOpenEqualizer = { showEqualizerDialog = true },
                                onOpenFavorites = {
                                    librarySubTab = LibrarySubTab.FAVORITES
                                    currentTab = NavigationTab.LIBRARY
                                },
                                onOpenPlaylists = {
                                    librarySubTab = LibrarySubTab.PLAYLISTS
                                    currentTab = NavigationTab.LIBRARY
                                },
                                onOpenOnDeviceLibrary = {
                                    librarySubTab = LibrarySubTab.ON_DEVICE
                                    currentTab = NavigationTab.LIBRARY
                                },
                                hasNotificationPermission = hasNotificationPermission,
                                onRequestNotificationPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    requestNotificationPermissionExplicitly
                                } else {
                                    null
                                },
                                hasBluetoothPermission = hasBluetoothPermission,
                                onRequestBluetoothPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    requestBluetoothPermissionExplicitly
                                } else {
                                    null
                                },
                                onCheckForUpdates = {
                                    coroutineScope.launch {
                                        val release = AppUpdateManager.checkForUpdate(context, force = true)
                                        if (release != null) {
                                            availableRelease = release
                                        } else {
                                            Toast.makeText(context, "Встановлено останню версію", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            )
                        }
                        }
                    }
                }
            }
        )

        // BOTTOM DOCK (Contextual notification banner + MiniPlayer + BottomNavBar — solid surface, zero alpha overlay overdraw)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkRefTheme.BackgroundDark)
        ) {
            AnimatedVisibility(
                visible = showNotificationRationaleBanner && !hasNotificationPermission,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = DarkRefTheme.SurfaceCardElevated,
                    border = BorderStroke(1.dp, DarkRefTheme.AccentAmber.copy(alpha = 0.38f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, top = 6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsNone,
                            contentDescription = null,
                            tint = DarkRefTheme.AccentAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.permission_notification_desc),
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            color = DarkRefTheme.TextSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = requestNotificationPermissionExplicitly,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.heightIn(min = 36.dp)
                        ) {
                            Text(
                                text = "Дозволити",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = DarkRefTheme.AccentAmber
                            )
                        }
                        IconButton(
                            onClick = {
                                sessionManager.setPermissionRationaleDismissed("notifications", true)
                                showNotificationRationaleBanner = false
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Не зараз",
                                tint = DarkRefTheme.TextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            if (currentOrRememberedTrack != null) {
                Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    IsolatedMiniPlayer(
                        viewModel = viewModel,
                        currentOrRememberedTrack = currentOrRememberedTrack,
                        rememberedPosition = rememberedPosition,
                        isFavorite = currentOrRememberedTrack.id in favoriteTrackIds,
                        onExpandNowPlaying = { showNowPlayingSheet = true }
                    )
                }
            }

            BottomNavBar(
                selectedTab = currentTab,
                onTabSelected = {
                    currentTab = it
                    isSearchExpanded = false
                    keyboardController?.hide()
                    focusManager.clearFocus()
                }
            )
        }
    }

    // MODAL DIALOGS
    if (showAccountDialog) {
        AuthDialog(
            viewModel = viewModel,
            currentUser = currentUser,
            authStatus = authStatus,
            onDismiss = { showAccountDialog = false }
        )
    }

    if (showEqualizerDialog) {
        val showBtHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !hasBluetoothPermission &&
            SessionManager.decidePermissionAction(
                isGranted = false,
                wasPromptedBefore = sessionManager.wasPermissionPrompted(Manifest.permission.BLUETOOTH_CONNECT),
                shouldShowRationale = shouldShowPermRationale(Manifest.permission.BLUETOOTH_CONNECT),
                isRationaleDismissed = bluetoothHintDismissed,
                explicitUserAction = false
            ) == SessionManager.PermissionPromptDecision.SHOW_CONTEXTUAL_RATIONALE
        EqualizerDialog(
            viewModel = viewModel,
            audioEffectsState = audioEffectsState,
            showBluetoothHint = showBtHint,
            onRequestBluetoothPermission = requestBluetoothPermissionExplicitly,
            onDismissBluetoothHint = {
                sessionManager.setPermissionRationaleDismissed("bluetooth", true)
                bluetoothHintDismissed = true
            },
            onDismiss = { showEqualizerDialog = false }
        )
    }

    if (showWhatsNewDialog && availableRelease == null) {
        val currentVersion = remember { AppUpdateManager.getCurrentVersionName(context) }
        AlertDialog(
            onDismissRequest = {
                AppUpdateManager.markWhatsNewSeen(context)
                showWhatsNewDialog = false
            },
            containerColor = DarkRefTheme.SurfaceCard,
            shape = RoundedCornerShape(22.dp),
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Що нового у v$currentVersion",
                        color = DarkRefTheme.TextPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            AppUpdateManager.markWhatsNewSeen(context)
                            showWhatsNewDialog = false
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Закрити",
                            tint = DarkRefTheme.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppUpdateManager.CURRENT_CHANGELOG_ITEMS.forEach { item ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = "•",
                                color = DarkRefTheme.AccentAmber,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Text(
                                text = item,
                                color = DarkRefTheme.TextSecondary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    availableRelease?.let { release ->
        AlertDialog(
            onDismissRequest = { if (!isDownloadingUpdate) availableRelease = null },
            containerColor = DarkRefTheme.SurfaceCard,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = "Доступне оновлення ${release.tagName}",
                    color = DarkRefTheme.TextPrimary,
                    fontWeight = FontWeight.ExtraBold
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = release.changelog.take(1500),
                        color = DarkRefTheme.TextSecondary,
                        fontSize = 13.sp
                    )
                    if (isDownloadingUpdate) {
                        LinearProgressIndicator(
                            progress = { updateDownloadProgress },
                            color = DarkRefTheme.AccentAmber,
                            trackColor = DarkRefTheme.SurfaceCardElevated,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Завантаження: ${(updateDownloadProgress * 100).toInt()}%",
                            color = DarkRefTheme.AccentAmber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isDownloadingUpdate,
                    onClick = {
                        isDownloadingUpdate = true
                        updateDownloadProgress = 0f
                        coroutineScope.launch {
                            val apk = AppUpdateManager.downloadUpdateApk(
                                context = context,
                                downloadUrl = release.apkDownloadUrl,
                                expectedSizeBytes = release.apkSizeBytes
                            ) { p ->
                                mainHandler.post { updateDownloadProgress = p }
                            }
                            isDownloadingUpdate = false
                            if (apk != null) {
                                if (!AppUpdateManager.canInstallPackages(context)) {
                                    AppUpdateManager.savePendingInstallApk(context, apk)
                                    pendingApkToInstall = apk
                                    availableRelease = null
                                    Toast.makeText(
                                        context,
                                        "Дозвольте встановлення з цього джерела для завершення оновлення",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    runCatching {
                                        unknownSourcesLauncher.launch(AppUpdateManager.buildUnknownSourcesSettingsIntent(context))
                                    }.onFailure {
                                        Toast.makeText(context, "Не вдалося відкрити налаштування встановлення", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    availableRelease = null
                                    if (!AppUpdateManager.launchApkInstaller(context, apk)) {
                                        Toast.makeText(context, "Не вдалося відкрити інсталятор оновлення", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            } else {
                                Toast.makeText(context, "Не вдалося завантажити оновлення", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DarkRefTheme.PrimaryCtaBg,
                        contentColor = DarkRefTheme.PrimaryCtaFg
                    )
                ) {
                    Text(text = if (isDownloadingUpdate) "Завантаження..." else "Оновити", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                if (!isDownloadingUpdate) {
                    TextButton(onClick = { availableRelease = null }) {
                        Text("Пізніше", color = DarkRefTheme.TextSecondary)
                    }
                }
            }
        )
    }

    if (showNowPlayingSheet) {
        val favoriteAudioTracks = remember(localFavorites) { localFavorites.map { it.toAudioTrack() } }
        IsolatedNowPlayingSheet(
            viewModel = viewModel,
            localFavorites = favoriteAudioTracks,
            onDismiss = { showNowPlayingSheet = false },
            onAddToPlaylist = { track -> tracksToAddToPlaylist = listOf(track) }
        )
    }

    if (tracksToAddToPlaylist != null) {
        AddToPlaylistDialog(
            tracks = tracksToAddToPlaylist!!,
            localPlaylists = localPlaylists,
            viewModel = viewModel,
            onDismiss = { tracksToAddToPlaylist = null }
        )
    }

    if (similarTracksSeedTrack != null) {
        SimilarTracksDialog(
            seedTrack = similarTracksSeedTrack!!,
            viewModel = viewModel,
            onDismiss = { similarTracksSeedTrack = null }
        )
    }

    if (showExternalPlaylistsDialog) {
        com.musicplayer.android.ui.screens.ExternalPlaylistsDialog(
            viewModel = viewModel,
            favoriteTrackIds = favoriteTrackIds,
            onAddTrackToPlaylist = { track -> tracksToAddToPlaylist = listOf(track) },
            onPlaySimilar = { track ->
                similarTracksSeedTrack = track
                viewModel.loadSimilarTracks(track)
            },
            onDismiss = { showExternalPlaylistsDialog = false }
        )
    }

    if (pendingDeleteTracks != null) {
        val toDelete = pendingDeleteTracks!!
        val confirmBody = if (toDelete.size == 1) {
            stringResource(R.string.delete_track_confirm_single, toDelete.first().title)
        } else {
            stringResource(R.string.delete_track_confirm_multi, toDelete.size)
        }
        AlertDialog(
            onDismissRequest = { pendingDeleteTracks = null },
            containerColor = DarkRefTheme.SurfaceCardElevated,
            titleContentColor = DarkRefTheme.TextPrimary,
            textContentColor = DarkRefTheme.TextSecondary,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = DarkRefTheme.AccentPink
                )
            },
            title = { Text(stringResource(R.string.delete_track_title), fontWeight = FontWeight.Bold) },
            text = { Text(confirmBody, fontSize = 13.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteTracks = null
                        executeDeviceTrackDeletion(toDelete)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DarkRefTheme.AccentPink),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(stringResource(R.string.btn_delete), color = DarkRefTheme.PrimaryCtaFg, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteTracks = null }) {
                    Text(stringResource(R.string.btn_cancel), color = DarkRefTheme.TextSecondary)
                }
            }
        )
    }

    if (pendingDeletePlaylist != null) {
        val targetPlaylist = pendingDeletePlaylist!!
        AlertDialog(
            onDismissRequest = { pendingDeletePlaylist = null },
            containerColor = DarkRefTheme.SurfaceCardElevated,
            titleContentColor = DarkRefTheme.TextPrimary,
            textContentColor = DarkRefTheme.TextSecondary,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = DarkRefTheme.AccentPink
                )
            },
            title = { Text(stringResource(R.string.delete_playlist_title), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    stringResource(R.string.delete_playlist_confirm, targetPlaylist.name),
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeletePlaylist = null
                        viewModel.deleteLocalPlaylist(targetPlaylist.id)
                        Toast.makeText(context, "Плейліст видалено", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DarkRefTheme.AccentPink),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(stringResource(R.string.btn_delete), color = DarkRefTheme.PrimaryCtaFg, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePlaylist = null }) {
                    Text(stringResource(R.string.btn_cancel), color = DarkRefTheme.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun IsolatedProfileTab(
    viewModel: MainPlayerViewModel,
    currentUser: String?,
    isOnline: Boolean,
    serverHostLabel: String,
    favoritesCount: Int,
    playlistsCount: Int,
    downloadedCount: Int,
    localTracksCount: Int,
    audioEffectsState: com.musicplayer.android.core.audio.AudioEffectsState,
    contentPadding: PaddingValues,
    onOpenAccount: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenOnDeviceLibrary: () -> Unit,
    hasNotificationPermission: Boolean = true,
    onRequestNotificationPermission: (() -> Unit)? = null,
    hasBluetoothPermission: Boolean = true,
    onRequestBluetoothPermission: (() -> Unit)? = null,
    onCheckForUpdates: (() -> Unit)? = null
) {
    val isSleepTimerActive by viewModel.isSleepTimerActive.collectAsStateWithLifecycle()
    val sleepTimerRemainingSeconds by viewModel.sleepTimerRemainingSeconds.collectAsStateWithLifecycle()
    ProfileScreen(
        currentUser = currentUser,
        isOnline = isOnline,
        serverHostLabel = serverHostLabel,
        favoritesCount = favoritesCount,
        playlistsCount = playlistsCount,
        downloadedCount = downloadedCount,
        localTracksCount = localTracksCount,
        audioEffectsState = audioEffectsState,
        isSleepTimerActive = isSleepTimerActive,
        sleepTimerRemainingSeconds = sleepTimerRemainingSeconds,
        contentPadding = contentPadding,
        onOpenAccount = onOpenAccount,
        onLogout = { viewModel.logout() },
        onOpenEqualizer = onOpenEqualizer,
        onStartSleepTimer = { mins -> viewModel.startSleepTimer(mins) },
        onCancelSleepTimer = { viewModel.cancelSleepTimer() },
        onGetAudioCacheSizeBytes = { viewModel.getAudioCacheSizeBytes() },
        onClearAudioCache = {
            viewModel.clearAudioCache()
            viewModel.getAudioCacheSizeBytes()
        },
        onOpenFavorites = onOpenFavorites,
        onOpenPlaylists = onOpenPlaylists,
        onOpenOnDeviceLibrary = onOpenOnDeviceLibrary,
        hasNotificationPermission = hasNotificationPermission,
        onRequestNotificationPermission = onRequestNotificationPermission,
        hasBluetoothPermission = hasBluetoothPermission,
        onRequestBluetoothPermission = onRequestBluetoothPermission,
        onCheckForUpdates = onCheckForUpdates
    )
}

@Composable
private fun IsolatedMiniPlayer(
    viewModel: MainPlayerViewModel,
    currentOrRememberedTrack: AudioTrack,
    rememberedPosition: Long,
    isFavorite: Boolean,
    onExpandNowPlaying: () -> Unit
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val isSleepTimerActive by viewModel.isSleepTimerActive.collectAsStateWithLifecycle()
    val sleepTimerRemainingSeconds by viewModel.sleepTimerRemainingSeconds.collectAsStateWithLifecycle()
    MiniPlayer(
        playbackState = playbackState,
        currentOrRememberedTrack = currentOrRememberedTrack,
        rememberedPosition = rememberedPosition,
        isSleepTimerActive = isSleepTimerActive,
        sleepTimerRemainingSeconds = sleepTimerRemainingSeconds,
        onExpandNowPlaying = onExpandNowPlaying,
        onTogglePlayPause = {
            if (playbackState.isPlaying) viewModel.pause() else viewModel.play()
        },
        onPrevious = { viewModel.playPrevious() },
        onNext = { viewModel.playNext() },
        onToggleFavorite = { viewModel.toggleLocalFavorite(currentOrRememberedTrack) },
        isFavorite = isFavorite
    )
}

@Composable
private fun IsolatedNowPlayingSheet(
    viewModel: MainPlayerViewModel,
    localFavorites: List<AudioTrack>,
    onDismiss: () -> Unit,
    onAddToPlaylist: (AudioTrack) -> Unit
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    NowPlayingSheet(
        playbackState = playbackState,
        viewModel = viewModel,
        localFavorites = localFavorites,
        onDismiss = onDismiss,
        onAddToPlaylist = onAddToPlaylist
    )
}
