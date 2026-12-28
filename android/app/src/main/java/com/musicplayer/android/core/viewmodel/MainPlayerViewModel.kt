package com.musicplayer.android.core.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.musicplayer.android.core.audio.AudioCacheManager
import com.musicplayer.android.core.audio.AudioEffectsManager
import com.musicplayer.android.core.audio.AudioEffectsState
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.LocalAudioScanner
import com.musicplayer.android.core.lyrics.LyricsLine
import com.musicplayer.android.core.lyrics.LyricsUiState
import com.musicplayer.android.core.audio.PlaybackState
import com.musicplayer.android.core.audio.PlayerController
import com.musicplayer.android.core.audio.PlayerControllerImpl
import com.musicplayer.android.core.audio.RadioCatalog
import com.musicplayer.android.core.audio.areTrackIdsEqual
import com.musicplayer.android.core.search.mergeYouTubeSearchResults
import com.musicplayer.android.core.search.shouldSupplementYouTubeSearch
import com.musicplayer.android.core.audio.toAudioTrack
import com.musicplayer.android.core.database.AppDatabase
import com.musicplayer.android.core.database.CachedTrackEntity
import com.musicplayer.android.core.database.FavoriteTrackEntity
import com.musicplayer.android.core.database.LocalPlaylistEntity
import com.musicplayer.android.core.database.LocalPlaylistTrackEntity
import com.musicplayer.android.core.database.PlayHistoryEntity
import com.musicplayer.android.core.network.FavoriteTrackDto
import com.musicplayer.android.core.network.LoginRequestDto
import com.musicplayer.android.core.network.MusicApiService
import com.musicplayer.android.core.network.NetworkClient
import com.musicplayer.android.core.network.NetworkConnectivityObserver
import com.musicplayer.android.core.network.PlaylistSummaryDto
import com.musicplayer.android.core.network.RadioStationDto
import com.musicplayer.android.core.network.RefreshTokenRequestDto
import com.musicplayer.android.core.network.RegisterRequestDto
import com.musicplayer.android.core.network.YouTubeTrackDto
import com.musicplayer.android.core.session.SessionManager
import com.musicplayer.android.core.audio.calculateSearchRelevanceScore
import com.musicplayer.android.core.audio.searchDeduplicationKey
import com.musicplayer.android.data.managers.OnlinePlaylistsManager
import com.musicplayer.android.data.managers.LibrarySyncManager
import com.musicplayer.android.data.managers.LyricsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Encapsulates fully ranked and deduplicated search results computed on background Dispatchers.Default.
 * Zero scoring or filtering work occurs on the Main UI thread.
 */
data class SearchUiResults(
    val query: String = "",
    val localTracks: List<AudioTrack> = emptyList(),
    val cachedTracks: List<AudioTrack> = emptyList(),
    val onlineResults: List<AudioTrack> = emptyList()
)

/**
 * Main ViewModel exposing player state, local tracks, playlists, radio stations,
 * Jamendo/Audius streaming, Room DB caching, and persistent session to the UI layer.
 */
@OptIn(FlowPreview::class)
class MainPlayerViewModel(
    application: Application,
    private val playerController: PlayerController = PlayerControllerImpl(application),
    private var apiService: MusicApiService = NetworkClient.createService(
        baseUrl = SessionManager.getInstance(application).getBaseUrl(),
        context = application
    ),
    private val sessionManager: SessionManager = SessionManager.getInstance(application),
    private val ownsPlayerController: Boolean = true
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application,
        PlayerControllerImpl(application),
        NetworkClient.createService(
            baseUrl = SessionManager.getInstance(application).getBaseUrl(),
            context = application
        ),
        SessionManager.getInstance(application),
        true
    )

    private val db = AppDatabase.getDatabase(application)
    private val localScanner = LocalAudioScanner(application)
    private val connectivityObserver = NetworkConnectivityObserver(application)

    // Real-time network connectivity
    val isOnline: StateFlow<Boolean> = connectivityObserver.observe()
        .stateIn(viewModelScope, SharingStarted.Lazily, connectivityObserver.isCurrentlyConnected())

    // Playback state directly from Audio Engine
    val playbackState: StateFlow<PlaybackState> = playerController.playbackState

    // Local device tracks
    private val _localTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val localTracks: StateFlow<List<AudioTrack>> = _localTracks.asStateFlow()

    // YouTube Music online tracks
    private val _searchedYouTubeTracks = MutableStateFlow<List<YouTubeTrackDto>>(emptyList())
    val searchedYouTubeTracks: StateFlow<List<YouTubeTrackDto>> = _searchedYouTubeTracks.asStateFlow()

    // Unified Trending / Popular online tracks (YouTube, Audius, SoundCloud)
    private val _trendingOnlineTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val trendingOnlineTracks: StateFlow<List<AudioTrack>> = _trendingOnlineTracks.asStateFlow()

    private val _onlineSearchError = MutableStateFlow<String?>(null)
    val onlineSearchError: StateFlow<String?> = _onlineSearchError.asStateFlow()

    private val sessionGeneration = java.util.concurrent.atomic.AtomicInteger(0)
    private val accountStateMutex = Mutex()
    private val librarySyncManager = LibrarySyncManager(
        scope = viewModelScope,
        db = db,
        apiServiceProvider = { apiService },
        sessionManager = sessionManager,
        currentSessionGeneration = { sessionGeneration.get() }
    )

    // Playlists & Favorites (backed by LibrarySyncManager)
    val playlists: StateFlow<List<PlaylistSummaryDto>> = librarySyncManager.playlists
    val localPlaylists: StateFlow<List<LocalPlaylistEntity>> = librarySyncManager.localPlaylists
    val favoriteTracks: StateFlow<List<FavoriteTrackDto>> = librarySyncManager.favoriteTracks

    // Offline / Cached tracks from Room DB
    val cachedTracks: StateFlow<List<CachedTrackEntity>> = db.cachedTrackDao()
        .getAllCachedTracks()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // Physically downloaded tracks verified off the Main thread (avoids File.exists() in Compose)
    val downloadedTracks: StateFlow<List<CachedTrackEntity>> = db.cachedTrackDao()
        .getAllCachedTracks()
        .map { entries -> entries.filter { it.hasValidDownloadedFile() } }
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // Tracks physically downloaded onto device storage (excludes search/suggestion metadata rows)
    val downloadedTrackIds: StateFlow<Set<String>> = downloadedTracks
        .map { entries -> entries.map { it.id }.toSet() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptySet())

    private val userManuallyPaused = java.util.concurrent.atomic.AtomicBoolean(false)

    private suspend fun clearAccountLocalState(previousAccountPlaylistIds: Set<Long>) {
        playerController.pause()
        playerController.setQueue(emptyList())
        lastSavedQueueSignature = null
        lastPositionSaveTimeMs = 0L
        _searchHistory.value = emptyList()
        sessionManager.clearPlaybackSession()
        sessionManager.clearSearchHistory()
        sessionManager.clearAccountOwnedPlaylistTracking()
        librarySyncManager.clearInMemoryAccountState()
        com.musicplayer.android.ui.widget.MusicWidgetProvider.clearWidgetState(getApplication())
        NetworkClient.clearHttpCache()
        withContext(Dispatchers.IO) {
            runCatching { db.favoriteTrackDao().clearAll() }
            runCatching { db.playHistoryDao().clearAllHistory() }
            if (previousAccountPlaylistIds.isNotEmpty()) {
                runCatching { db.localPlaylistDao().deletePlaylistsByIds(previousAccountPlaylistIds.toList()) }
            }
        }
    }

    // Audio Effects & Hardware Equalizer
    val audioEffectsState: StateFlow<AudioEffectsState> = AudioEffectsManager.effectsState

    // Local Favorites & Play History from Room DB
    val localFavorites: StateFlow<List<FavoriteTrackEntity>> = librarySyncManager.localFavorites

    val playHistory: StateFlow<List<PlayHistoryEntity>> = db.playHistoryDao()
        .getRecentHistory(50)
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // Auth & User Management
    private val _currentUser = MutableStateFlow<String?>(null)
    val currentUser: StateFlow<String?> = _currentUser.asStateFlow()

    private val _authStatusMessage = MutableStateFlow<String?>(null)
    val authStatusMessage: StateFlow<String?> = _authStatusMessage.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val playHistoryMutex = Mutex()
    private var validateSessionJob: Job? = null
    private var loadBackendDataJob: Job? = null
    private var coverBackfillJob: Job? = null
    private var youtubeSearchJob: Job? = null
    private var lastPositionSaveTimeMs = 0L
    private var lastSavedQueueSignature: String? = null

    // ─── Unified multi-source search state (ТЗ Section 3) ─────────────────────
    private val _unifiedSearchResults = MutableStateFlow<List<com.musicplayer.android.core.audio.UnifiedTrack>>(emptyList())
    val unifiedSearchResults: StateFlow<List<com.musicplayer.android.core.audio.UnifiedTrack>> = _unifiedSearchResults.asStateFlow()

    private val _unifiedSearchErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val unifiedSearchErrors: StateFlow<Map<String, String>> = _unifiedSearchErrors.asStateFlow()

    private val _isUnifiedSearchOffline = MutableStateFlow(false)
    val isUnifiedSearchOffline: StateFlow<Boolean> = _isUnifiedSearchOffline.asStateFlow()

    private var unifiedSearchJob: Job? = null
    private var onlineMergeJob: Job? = null

    @Volatile
    private var musicSearchUseCaseCache: com.musicplayer.android.core.search.MusicSearchUseCase? = null

    private fun getMusicSearchUseCase(): com.musicplayer.android.core.search.MusicSearchUseCase {
        return musicSearchUseCaseCache ?: com.musicplayer.android.core.search.MusicSearchUseCase(
            apiService = apiService,
            cachedTrackDao = db.cachedTrackDao(),
            isOnline = { isOnline.value }
        ).also { musicSearchUseCaseCache = it }
    }

    // ─── High-performance Background Search Pipeline ──────────────────────────
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchUiResults = MutableStateFlow(SearchUiResults())
    val searchUiResults: StateFlow<SearchUiResults> = _searchUiResults.asStateFlow()

    private val _searchSuggestions = MutableStateFlow<List<String>>(emptyList())
    val searchSuggestions: StateFlow<List<String>> = _searchSuggestions.asStateFlow()

    private val _searchHistory = MutableStateFlow(sessionManager.getSearchHistory())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    private var searchPipelineJob: Job? = null
    private var suggestionJob: Job? = null
    // ──────────────────────────────────────────────────────────────────────────

    // ─── Autoplay (Smart Queue Extension) ─────────────────────────────────────
    private val _autoplayEnabled = MutableStateFlow(sessionManager.getAutoplayEnabled())
    val autoplayEnabled: StateFlow<Boolean> = _autoplayEnabled.asStateFlow()

    private val _isLoadingAutoplay = MutableStateFlow(false)
    val isLoadingAutoplay: StateFlow<Boolean> = _isLoadingAutoplay.asStateFlow()

    private var autoplayJob: Job? = null
    // ──────────────────────────────────────────────────────────────────────────

    // ─── Synchronized Lyrics (delegated to LyricsManager) ────────────────
    private val lyricsManager = LyricsManager(
        application = application,
        scope = viewModelScope,
        playbackState = playbackState,
        sessionManager = sessionManager,
        onSeekTo = { positionMs -> seekTo(positionMs) }
    )
    val lyricsState: StateFlow<LyricsUiState> = lyricsManager.lyricsState
    val activeLyricLineIndex: StateFlow<Int> = lyricsManager.activeLyricLineIndex
    // ──────────────────────────────────────────────────────────────────────────

    // ─── Categories, Curated & External Playlists (OnlinePlaylistsManager)
    private val onlinePlaylistsManager = OnlinePlaylistsManager(
        scope = viewModelScope,
        sessionManager = sessionManager,
        onPlayQueue = { tracks, startIndex -> playQueue(tracks, startIndex) },
        onCreateLocalPlaylistWithTracks = { name, tracks, onCreated ->
            createLocalPlaylistWithTracks(name, tracks, onCreated)
        }
    )

    val musicGenres: List<com.musicplayer.android.core.online.MusicGenre> =
        onlinePlaylistsManager.musicGenres
    val curatedPlaylists: StateFlow<List<com.musicplayer.android.core.online.CuratedPlaylist>> =
        onlinePlaylistsManager.curatedPlaylists

    val artists: StateFlow<List<com.musicplayer.android.core.online.ArtistInfo>> = _localTracks
        .map { tracks ->
            com.musicplayer.android.core.online.CuratedMusicRepository.extractArtists(tracks)
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val curatedTracksLoading: StateFlow<Boolean> = onlinePlaylistsManager.curatedTracksLoading
    val playlistSearchSourceFilter: StateFlow<com.musicplayer.android.core.online.ExternalPlaylistSource> =
        onlinePlaylistsManager.playlistSearchSourceFilter
    val featuredYouTubePlaylists: StateFlow<List<com.musicplayer.android.core.online.ExternalPlaylistSummary>> =
        onlinePlaylistsManager.featuredYouTubePlaylists
    val isLoadingFeaturedPlaylists: StateFlow<Boolean> =
        onlinePlaylistsManager.isLoadingFeaturedPlaylists
    val searchedExternalPlaylists: StateFlow<List<com.musicplayer.android.core.online.ExternalPlaylistSummary>> =
        onlinePlaylistsManager.searchedExternalPlaylists
    val isSearchingExternalPlaylists: StateFlow<Boolean> =
        onlinePlaylistsManager.isSearchingExternalPlaylists
    val externalPlaylistSearchError: StateFlow<String?> =
        onlinePlaylistsManager.externalPlaylistSearchError
    val openedPlaylistDetails: StateFlow<com.musicplayer.android.core.online.ExternalPlaylistDetails?> =
        onlinePlaylistsManager.openedPlaylistDetails
    val isLoadingOpenedPlaylist: StateFlow<Boolean> =
        onlinePlaylistsManager.isLoadingOpenedPlaylist
    val openedPlaylistError: StateFlow<String?> =
        onlinePlaylistsManager.openedPlaylistError
    // ──────────────────────────────────────────────────────────────────────────

    // ─── Home Contextual Recommendations (Variant 2) ──────────────────
    private val _homeSimilarTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val homeSimilarTracks: StateFlow<List<AudioTrack>> = _homeSimilarTracks.asStateFlow()

    private val _homeSimilarSeedTitle = MutableStateFlow<String?>(null)
    val homeSimilarSeedTitle: StateFlow<String?> = _homeSimilarSeedTitle.asStateFlow()

    private val _isHomeSimilarLoading = MutableStateFlow(false)
    val isHomeSimilarLoading: StateFlow<Boolean> = _isHomeSimilarLoading.asStateFlow()

    private var homeSimilarJob: Job? = null
    private val homeSimilarCache: MutableMap<String, List<AudioTrack>> =
        java.util.Collections.synchronizedMap(
            object : LinkedHashMap<String, List<AudioTrack>>(32, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<AudioTrack>>?): Boolean =
                    size > MAX_HOME_SIMILAR_CACHE_ENTRIES
            }
        )
    // ──────────────────────────────────────────────────────────────────────────

    // ─── Similar Tracks for Any Song (Song Radio / Схожі треки) ────────────────
    private val _similarTracks = MutableStateFlow<List<AudioTrack>>(emptyList())
    val similarTracks: StateFlow<List<AudioTrack>> = _similarTracks.asStateFlow()

    private val _isLoadingSimilarTracks = MutableStateFlow(false)
    val isLoadingSimilarTracks: StateFlow<Boolean> = _isLoadingSimilarTracks.asStateFlow()

    private val _selectedSimilarSeedTrack = MutableStateFlow<AudioTrack?>(null)
    val selectedSimilarSeedTrack: StateFlow<AudioTrack?> = _selectedSimilarSeedTrack.asStateFlow()

    private var similarTracksJob: Job? = null

    init {
        com.musicplayer.android.core.audio.MusicPlayerService.isUiAutoplayObserverActive = true
        // Bind SessionManager for automatic JWT refresh and wire 401 expiry fallback
        NetworkClient.bindSessionManager(sessionManager)
        NetworkClient.authInterceptor.onUnauthorizedListener = {
            handleSessionExpired()
        }

        // Restore saved player preferences
        val savedShuffle = sessionManager.getShuffleMode()
        val savedRepeat = sessionManager.getRepeatMode()
        if (savedShuffle) {
            playerController.setShuffleMode(savedShuffle)
        }
        if (savedRepeat != PlaybackState.REPEAT_MODE_OFF) {
            playerController.setRepeatMode(savedRepeat)
        }

        // Restore saved session on launch
        if (sessionManager.isLoggedIn()) {
            val savedToken = sessionManager.getToken()
            NetworkClient.authInterceptor.authToken = savedToken
            _currentUser.value = sessionManager.getUsername() ?: sessionManager.getEmail()
            _authStatusMessage.value = "Авторизовано: ${_currentUser.value}"
            validateSession()
            loadBackendData()
        }

        // Restore persisted Equalizer & Bass Boost preferences
        AudioEffectsManager.restorePersistedState(application)

        // Clean up any incomplete .tmp download files from interrupted sessions
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.musicplayer.android.core.download.TrackDownloadManager.cleanupOrphanTempFiles(application)
        }

        // Fix #10: Debounce media changes by 1500ms to avoid 30 redundant scans per download
        loadLocalTracks()
        loadTrendingOnlineTracks()

        // Reactively hide tracks that are marked unplayable (removed, private, geo-blocked, or failed playback)
        viewModelScope.launch {
            com.musicplayer.android.core.audio.UnplayableTrackRegistry.unplayableIds.collect { blocked ->
                if (blocked.isEmpty()) return@collect
                _localTracks.update { list ->
                    list.filterNot { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id) }
                }
                _trendingOnlineTracks.update { list ->
                    list.filterNot { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id) }
                }
                _homeSimilarTracks.update { list ->
                    list.filterNot { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id) }
                }
                _similarTracks.update { list ->
                    list.filterNot { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id) }
                }
                _searchUiResults.update { res ->
                    val filteredOnline = res.onlineResults.filterNot {
                        com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id)
                    }
                    val filteredLocal = res.localTracks.filterNot {
                        com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id)
                    }
                    if (filteredOnline.size == res.onlineResults.size && filteredLocal.size == res.localTracks.size) {
                        res
                    } else {
                        res.copy(onlineResults = filteredOnline, localTracks = filteredLocal)
                    }
                }
                onlinePlaylistsManager.pruneUnplayable { id ->
                    com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(id)
                }
            }
        }

        // Automatic Similar Songs (Contextual Recommendations) Observer:
        // Automatically updates "Схоже за контекстом" whenever a new track plays,
        // with an 800ms debounce to prevent lag during rapid skipping.
        var currentSimilarSeedId: String? = null
        var autoSimilarJob: Job? = null
        viewModelScope.launch {
            playerController.playbackState
                .map { it.currentTrack }
                .distinctUntilChanged { old, new -> old?.id == new?.id }
                .collect { track ->
                    if (track != null) {
                        if (track.id != currentSimilarSeedId) {
                            autoSimilarJob?.cancel()
                            autoSimilarJob = launch {
                                kotlinx.coroutines.delay(800L)
                                currentSimilarSeedId = track.id
                                refreshHomeSimilarTracks(track)
                            }
                        }
                    } else if (_homeSimilarTracks.value.isEmpty()) {
                        refreshHomeSimilarTracks(null)
                    }
                }
        }
        viewModelScope.launch {
            try {
                localScanner.observeMediaChanges()
                    .debounce(1500L)
                    .collect {
                        com.musicplayer.android.core.audio.AudioArtworkFetcher.clearCache()
                        loadLocalTracks()
                    }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // Automatic Queue Persistence (only when current track or queue changes, not on every progress tick)
        viewModelScope.launch {
            playerController.playbackState
                .map { it.currentTrack to it.queue }
                .distinctUntilChanged()
                .collect { (track, queue) ->
                    if (track != null && queue.isNotEmpty()) {
                        persistQueueIfChanged(playerController.playbackState.value, track)
                    }
                }
        }

        // Automatic Play History Recording & Position Bookmarking
        var lastRecordedTrackId: String? = null
        viewModelScope.launch {
            playerController.playbackState.collect { state ->
                val track = state.currentTrack
                if (track != null) {
                    // Fix #7: Throttle disk writes to at most once per 5 seconds (not every 500ms)
                    val now = System.currentTimeMillis()
                    if ((state.currentPositionMs > 500L || state.isPlaying) &&
                        now - lastPositionSaveTimeMs >= 5_000L) {
                        lastPositionSaveTimeMs = now
                        sessionManager.saveLastPlayedTrack(track, state.currentPositionMs)
                    }
                    // Fix #15: Deduplicate history entries sequentially via mutex inside viewModelScope
                    if (state.isPlaying && track.id != lastRecordedTrackId) {
                        lastRecordedTrackId = track.id
                        val recordedPos = state.currentPositionMs
                        viewModelScope.launch(Dispatchers.IO) {
                            playHistoryMutex.withLock {
                                try {
                                    db.playHistoryDao().deleteTrackHistory(track.id)
                                    db.playHistoryDao().insertHistory(
                                        PlayHistoryEntity(
                                            trackId = track.id,
                                            title = track.title,
                                            artist = track.artist,
                                            audioUrl = track.audioUrl,
                                            artworkUrl = track.artworkUrl,
                                            durationMs = track.durationMs,
                                            lastPositionMs = recordedPos,
                                            playedAtTimestamp = System.currentTimeMillis()
                                        )
                                    )
                                    db.playHistoryDao().trimOldHistory()
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                }
                            }
                        }
                    }
                }
            }
        }

        // ─── Autoplay Observer: extend queue when last track finishes ─────────
        // Fires when:
        //   • Autoplay is ON
        //   • Repeat mode is OFF (repeat-all/one loops by itself, no need to extend)
        //   • hasNext == false (we are at the end of the queue)
        //   • The track is playing (not just paused at end)
        //   • The track is NOT a radio live stream
        var lastAutoplayTriggeredForTrackId: String? = null
        var lastAutoplayTrackId: String? = null
        var lastAutoplayRetryOnEndedDone = false
        viewModelScope.launch {
            playerController.playbackState.collect { state ->
                val track = state.currentTrack ?: return@collect
                if (track.id != lastAutoplayTrackId) {
                    lastAutoplayTrackId = track.id
                    lastAutoplayTriggeredForTrackId = null
                    lastAutoplayRetryOnEndedDone = false
                }
                val repeatOff = state.repeatMode == PlaybackState.REPEAT_MODE_OFF
                val autoplayOn = _autoplayEnabled.value
                val effectiveDuration = state.durationMs.takeIf { it > 0L } ?: track.durationMs
                val isNearEnd = effectiveDuration > 0L && state.currentPositionMs >= (effectiveDuration - 20_000L)
                val shouldRetryEnded = state.isEnded && !lastAutoplayRetryOnEndedDone
                val shouldTrigger = (track.id != lastAutoplayTriggeredForTrackId) || shouldRetryEnded

                if (autoplayOn && repeatOff && !state.hasNext &&
                    !track.isLiveStream &&
                    (state.isPlaying || state.isEnded) &&
                    (isNearEnd || state.isEnded) &&
                    shouldTrigger &&
                    autoplayJob?.isActive != true
                ) {
                    if (state.isEnded) lastAutoplayRetryOnEndedDone = true
                    lastAutoplayTriggeredForTrackId = track.id
                    triggerAutoplay(track, state.queue)
                }
            }
        }
        // ─────────────────────────────────────────────────────────────────────

        // ─── Auto-load Lyrics when current track changes ──────────────────────
        lyricsManager.startObservingCurrentTrack()
        // ─────────────────────────────────────────────────────────────────────
    }

    private fun handleSessionExpired() {
        sessionGeneration.incrementAndGet()
        validateSessionJob?.cancel()
        validateSessionJob = null
        loadBackendDataJob?.cancel()
        loadBackendDataJob = null
        viewModelScope.launch {
            accountStateMutex.withLock {
                val ownedIds = librarySyncManager.getTrackedOwnedPlaylistIds()
                sessionManager.clearSession()
                NetworkClient.authInterceptor.authToken = null
                _currentUser.value = null
                clearAccountLocalState(ownedIds)
                sessionManager.saveLastAccountUserId(null)
                _authStatusMessage.value = "Сесія закінчилась (401). Будь ласка, увійдіть знову"
            }
        }
    }

    private fun validateSession() {
        val gen = sessionGeneration.get()
        validateSessionJob?.cancel()
        validateSessionJob = viewModelScope.launch {
            try {
                val resp = apiService.getCurrentUser()
                if (gen != sessionGeneration.get() || !sessionManager.isLoggedIn()) return@launch
                if (resp.isSuccessful && resp.body() != null) {
                    val user = resp.body()!!
                    _currentUser.value = user.username
                    sessionManager.updateUserProfile(
                        userId = user.id,
                        username = user.username,
                        email = user.email
                    )
                } else if (resp.code() == 401) {
                    handleSessionExpired()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // If offline, keep local session cached
            }
        }
    }

    // ─── Autoplay: extend queue with similar tracks ───────────────────────────

    private fun buildAutoplayExclusions(
        currentTrack: AudioTrack,
        currentQueue: List<AudioTrack>
    ): Pair<Set<String>, Set<String>> {
        val recentHistory = playHistory.value.take(25)
        val existingIds = (currentQueue.map { it.id } + recentHistory.map { it.trackId } + currentTrack.id).toSet()
        val excludedSignatures = (
            currentQueue.map { com.musicplayer.android.core.audio.AutoplayService.buildTrackSignature(it.artist, it.title) } +
                recentHistory.map { com.musicplayer.android.core.audio.AutoplayService.buildTrackSignature(it.artist, it.title) } +
                com.musicplayer.android.core.audio.AutoplayService.buildTrackSignature(currentTrack.artist, currentTrack.title)
            ).filter { it.isNotBlank() }.toSet()
        return existingIds to excludedSignatures
    }

    private suspend fun pickOfflineAutoplayFallback(
        existingIds: Set<String>,
        excludedSignatures: Set<String>,
        limit: Int = 12
    ): List<AudioTrack> = withContext(Dispatchers.IO) {
        val cachedDownloaded = runCatching {
            db.cachedTrackDao().getDownloadedTracksSync()
                .filter { it.hasValidDownloadedFile() }
                .map { it.toAudioTrack() }
        }.getOrDefault(emptyList())
        val pool = (cachedDownloaded + _localTracks.value)
            .distinctBy {
                com.musicplayer.android.core.audio.AutoplayService.buildTrackSignature(it.artist, it.title).ifBlank { it.id }
            }
            .filterNot { candidate ->
                candidate.id in existingIds ||
                    com.musicplayer.android.core.audio.AutoplayService.buildTrackSignature(candidate.artist, candidate.title) in excludedSignatures
            }
        pool.shuffled().take(limit)
    }

    /**
     * Fetches similar tracks and appends them to the current queue.
     * Falls back to unplayed local/downloaded tracks if offline or no online matches.
     */
    private fun triggerAutoplay(currentTrack: AudioTrack, currentQueue: List<AudioTrack>) {
        autoplayJob?.cancel()
        autoplayJob = viewModelScope.launch {
            _isLoadingAutoplay.value = true
            try {
                val (existingIds, excludedSignatures) = buildAutoplayExclusions(currentTrack, currentQueue)
                var similar = com.musicplayer.android.core.audio.AutoplayService.fetchSimilarTracks(
                    currentTrack = currentTrack,
                    existingIds = existingIds,
                    limit = 12,
                    excludedSignatures = excludedSignatures
                )
                if (similar.isEmpty()) {
                    similar = pickOfflineAutoplayFallback(existingIds, excludedSignatures, limit = 12)
                }
                if (similar.isNotEmpty()) {
                    playerController.addTracksToQueue(similar)
                    android.util.Log.i("Autoplay", "Added ${similar.size} similar tracks to queue")
                    val st = playbackState.value
                    if (shouldAutoplayAdvanceAfterAppend(st.isEnded, st.isPlaying, userManuallyPaused.get())) {
                        delay(150)
                        playerController.playNext()
                    }
                } else {
                    android.util.Log.w("Autoplay", "No similar tracks found for ${currentTrack.title}")
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("Autoplay", "Failed to fetch autoplay tracks: ${e.message}")
                }
            } finally {
                if (autoplayJob === currentCoroutineContext()[Job]) {
                    _isLoadingAutoplay.value = false
                }
            }
        }
    }

    /**
     * Triggered when the user explicitly taps "Next" on the last song in the queue.
     * Fetches similar tracks (with offline fallback), appends them, and immediately advances playback.
     */
    fun playNextWithAutoplay(currentTrack: AudioTrack, currentQueue: List<AudioTrack>) {
        if (currentTrack.isLiveStream) return
        autoplayJob?.cancel()
        autoplayJob = viewModelScope.launch {
            _isLoadingAutoplay.value = true
            try {
                val (existingIds, excludedSignatures) = buildAutoplayExclusions(currentTrack, currentQueue)
                var similar = com.musicplayer.android.core.audio.AutoplayService.fetchSimilarTracks(
                    currentTrack = currentTrack,
                    existingIds = existingIds,
                    limit = 15,
                    excludedSignatures = excludedSignatures
                )
                if (similar.isEmpty()) {
                    similar = pickOfflineAutoplayFallback(existingIds, excludedSignatures, limit = 15)
                }
                if (similar.isNotEmpty()) {
                    playerController.addTracksToQueue(similar)
                    android.util.Log.i("Autoplay", "Explicit Next: appended ${similar.size} similar tracks")
                    playerController.playNext()
                } else if (currentQueue.size > 1) {
                    playerController.setQueue(currentQueue, startIndex = 0, autoPlay = true)
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("Autoplay", "Failed to fetch autoplay on Next: ${e.message}")
                }
            } finally {
                if (autoplayJob === currentCoroutineContext()[Job]) {
                    _isLoadingAutoplay.value = false
                }
            }
        }
    }


    /**
     * Loads or refreshes the contextual recommendations block on the HOME screen (Variant 2).
     * Automatically picks the best seed: current playing track, most recent history, or first favorite.
     */
    fun refreshHomeSimilarTracks(seedTrack: AudioTrack? = null, forceRefresh: Boolean = false) {
        val effectiveSeed = seedTrack
            ?: playbackState.value.currentTrack
            ?: playHistory.value.firstOrNull()?.toAudioTrack()
            ?: localFavorites.value.firstOrNull()?.toAudioTrack()
            ?: trendingOnlineTracks.value.firstOrNull()

        if (effectiveSeed == null) {
            _homeSimilarTracks.value = emptyList()
            _homeSimilarSeedTitle.value = null
            return
        }

        val (artist, title) = com.musicplayer.android.core.audio.AutoplayService.extractCleanMetadata(effectiveSeed)
        _homeSimilarSeedTitle.value = "$artist — $title"

        // 0ms instant cache hit on automatic navigation
        if (!forceRefresh) {
            val cached = homeSimilarCache[effectiveSeed.id]
                ?.filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
            if (!cached.isNullOrEmpty()) {
                _homeSimilarTracks.value = cached
                _isHomeSimilarLoading.value = false
                return
            }
        }

        homeSimilarJob?.cancel()
        homeSimilarJob = viewModelScope.launch {
            _isHomeSimilarLoading.value = true
            try {
                val results = com.musicplayer.android.core.audio.AutoplayService.fetchContextualSimilarTracks(
                    seedTrack = effectiveSeed,
                    apiService = apiService,
                    backendBaseUrl = sessionManager.getBaseUrl(),
                    limit = 16
                ).filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
                if (results.isNotEmpty()) {
                    homeSimilarCache[effectiveSeed.id] = results
                    _homeSimilarTracks.value = results
                    // Persist metadata to Room so stream resolvers know title & artist
                    try {
                        for (track in results) {
                            db.cachedTrackDao().insertMetadataIfAbsent(
                                CachedTrackEntity(
                                    id = track.id,
                                    title = track.title,
                                    artist = track.artist,
                                    localFilePath = null,
                                    originalUrl = track.audioUrl,
                                    artworkUrl = track.artworkUrl,
                                    durationMs = track.durationMs,
                                    cachedAtTimestamp = System.currentTimeMillis()
                                )
                            )
                        }
                    } catch (e: Exception) {
                        // ignore DB caching errors
                    }
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("MainPlayerViewModel", "Error fetching home similar tracks: ${e.message}")
                }
            } finally {
                if (homeSimilarJob === currentCoroutineContext()[Job]) {
                    _isHomeSimilarLoading.value = false
                }
            }
        }
    }

    /**
     * Loads a list of similar tracks for the given seed track to display in UI.
     */
    fun loadSimilarTracks(seedTrack: AudioTrack) {
        if (_selectedSimilarSeedTrack.value?.id == seedTrack.id && _similarTracks.value.isNotEmpty()) {
            return
        }
        _selectedSimilarSeedTrack.value = seedTrack
        _similarTracks.value = emptyList()
        similarTracksJob?.cancel()
        similarTracksJob = viewModelScope.launch {
            _isLoadingSimilarTracks.value = true
            try {
                val results = com.musicplayer.android.core.audio.AutoplayService.fetchContextualSimilarTracks(
                    seedTrack = seedTrack,
                    apiService = apiService,
                    backendBaseUrl = sessionManager.getBaseUrl(),
                    existingIds = setOf(seedTrack.id),
                    limit = 20
                ).filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
                _similarTracks.value = results
                val upcomingIds = results.take(3).map { it.id }.filter { it.startsWith("youtube_") || it.contains("youtu") }
                com.musicplayer.android.core.online.YouTubeExtractorService.prefetchNextTracks(upcomingIds)
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("Autoplay", "Failed to load similar tracks: ${e.message}")
                }
            } finally {
                if (similarTracksJob === currentCoroutineContext()[Job]) {
                    _isLoadingSimilarTracks.value = false
                }
            }
        }
    }

    /**
     * Creates an instant radio queue based on the seed track (seed + 20 similar songs)
     * and starts playback immediately.
     */
    fun playSimilarTracks(seedTrack: AudioTrack) {
        similarTracksJob?.cancel()
        similarTracksJob = viewModelScope.launch {
            _isLoadingSimilarTracks.value = true
            try {
                val results = com.musicplayer.android.core.audio.AutoplayService.fetchContextualSimilarTracks(
                    seedTrack = seedTrack,
                    apiService = apiService,
                    backendBaseUrl = sessionManager.getBaseUrl(),
                    existingIds = setOf(seedTrack.id),
                    limit = 20
                ).filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
                if (results.isNotEmpty()) {
                    val fullQueue = listOf(seedTrack) + results
                    playQueue(fullQueue, startIndex = 0)
                } else {
                    playTrack(seedTrack)
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("Autoplay", "Failed to play similar mix: ${e.message}")
                }
                playTrack(seedTrack)
            } finally {
                if (similarTracksJob === currentCoroutineContext()[Job]) {
                    _isLoadingSimilarTracks.value = false
                }
            }
        }
    }

    /**
     * Appends all currently loaded similar tracks to the current playback queue.
     */
    fun addLoadedSimilarTracksToQueue() {
        val tracks = _similarTracks.value
        if (tracks.isNotEmpty()) {
            tracks.forEach { playerController.addToQueue(it) }
        }
    }

    fun clearSimilarTracks() {
        _selectedSimilarSeedTrack.value = null
        _similarTracks.value = emptyList()
    }

    /** Toggle the Autoplay setting and persist it. */
    fun toggleAutoplay() {
        val next = !_autoplayEnabled.value
        _autoplayEnabled.value = next
        sessionManager.saveAutoplayEnabled(next)
    }

    /** Set Autoplay explicitly and persist it. */
    fun setAutoplayEnabled(enabled: Boolean) {
        _autoplayEnabled.value = enabled
        sessionManager.saveAutoplayEnabled(enabled)
    }

    // ─────────────────────────────────────────────────────────────────────────

    private fun persistQueueIfChanged(state: com.musicplayer.android.core.audio.PlaybackState, track: AudioTrack) {
        if (state.queue.isEmpty()) return
        val currentIdx = state.queue.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
        val queueSig = buildQueuePersistenceSignature(state.queue, currentIdx)
        if (queueSig != lastSavedQueueSignature) {
            lastSavedQueueSignature = queueSig
            sessionManager.savePlaybackQueue(state.queue, currentIdx)
        }
    }

    // Player Actions
    fun play() {
        userManuallyPaused.set(false)
        if (playbackState.value.currentTrack != null) {
            playerController.play()
        } else {
            // Memory: Restore full playback queue, current index, and position from last session
            val lastSession = sessionManager.getLastPlaybackSession()
            if (lastSession != null && lastSession.queue.isNotEmpty()) {
                val targetTrack = lastSession.queue.getOrNull(lastSession.startIndex)
                val startPos = if (lastSession.positionMs > 1000L && targetTrack?.isLiveStream != true) {
                    lastSession.positionMs
                } else {
                    0L
                }
                playerController.setQueue(
                    tracks = lastSession.queue,
                    startIndex = lastSession.startIndex,
                    autoPlay = true,
                    startPositionMs = startPos
                )
            } else {
                // If nothing in memory, start playing the first local song!
                val firstTrack = _localTracks.value.firstOrNull()
                if (firstTrack != null) {
                    playLocalTrack(firstTrack)
                } else {
                    playerController.play()
                }
            }
        }
    }

    fun getLastPlayedTrack(): Pair<AudioTrack, Long>? = sessionManager.getLastPlayedTrack()

    fun pause() {
        userManuallyPaused.set(true)
        // Immediately persist current position and queue upon pausing to never lose playback state
        val state = playbackState.value
        val track = state.currentTrack
        if (track != null) {
            persistQueueIfChanged(state, track)
            if (state.currentPositionMs > 0L) {
                sessionManager.saveLastPlayedTrack(track, state.currentPositionMs)
            }
        }
        playerController.pause()
    }

    fun playNext() {
        userManuallyPaused.set(false)
        val current = playbackState.value.currentTrack
        val state = playbackState.value
        // When user taps "Next" on the last song in queue, respect autoplay setting
        if (!state.hasNext) {
            if (state.repeatMode == PlaybackState.REPEAT_MODE_ALL && state.queue.isNotEmpty()) {
                playerController.setQueue(state.queue, startIndex = 0, autoPlay = true)
                return
            }
            if (_autoplayEnabled.value && current != null && !current.isLiveStream) {
                playNextWithAutoplay(current, state.queue)
                return
            }
            return
        }
        playerController.playNext()
    }

    fun playPrevious() {
        userManuallyPaused.set(false)
        val state = playbackState.value
        if (state.currentPositionMs > 3_500L) {
            playerController.seekTo(0L)
            return
        }
        if (state.hasPrevious) {
            playerController.playPrevious()
            return
        }
        val current = state.currentTrack
        val baseQueue = state.queue.ifEmpty { listOfNotNull(current) }
        val prevFromHistory = pickPreviousHistoryTrack(
            history = playHistory.value.map { it.toAudioTrack() },
            currentTrack = current,
            currentQueue = baseQueue
        )
        if (prevFromHistory != null) {
            playerController.setQueue(listOf(prevFromHistory) + baseQueue, startIndex = 0, autoPlay = true)
        } else {
            playerController.seekTo(0L)
        }
    }

    fun seekTo(positionMs: Long) = playerController.seekTo(positionMs)

    fun loadLyricsForCurrentTrack(forceRefresh: Boolean = false) =
        lyricsManager.loadLyricsForCurrentTrack(forceRefresh)

    fun seekToLyricLine(line: LyricsLine) = lyricsManager.seekToLyricLine(line)

    fun hasSeenLyricsHint(): Boolean = lyricsManager.hasSeenLyricsHint()

    fun markLyricsHintSeen() = lyricsManager.markLyricsHintSeen()

    fun adjustLyricsSyncOffset(deltaMs: Long) = lyricsManager.adjustLyricsSyncOffset(deltaMs)

    fun setLyricsViewVisible(visible: Boolean) = lyricsManager.setLyricsViewVisible(visible)

    fun resetLyricsSyncOffset() = lyricsManager.resetLyricsSyncOffset()

    fun importLyricsForCurrentTrack(lrcContent: String) =
        lyricsManager.importLyricsForCurrentTrack(lrcContent)

    fun toggleShuffle() {
        val nextMode = !playbackState.value.shuffleModeEnabled
        playerController.setShuffleMode(nextMode)
        sessionManager.saveShuffleMode(nextMode)
    }

    fun setShuffleMode(enabled: Boolean) {
        playerController.setShuffleMode(enabled)
        sessionManager.saveShuffleMode(enabled)
    }

    fun setRepeatMode(repeatMode: Int) {
        playerController.setRepeatMode(repeatMode)
        sessionManager.saveRepeatMode(repeatMode)
    }

    fun cycleRepeatMode() {
        val nextMode = when (playbackState.value.repeatMode) {
            PlaybackState.REPEAT_MODE_OFF -> PlaybackState.REPEAT_MODE_ALL
            PlaybackState.REPEAT_MODE_ALL -> PlaybackState.REPEAT_MODE_ONE
            else -> PlaybackState.REPEAT_MODE_OFF
        }
        setRepeatMode(nextMode)
    }

    // Audio Cache Management
    fun getAudioCacheSizeBytes(): Long {
        return AudioCacheManager.getCacheSizeBytes(getApplication())
    }

    fun clearAudioCache() {
        AudioCacheManager.clearCache(getApplication())
    }

    private fun cancelPendingAutoplay() {
        autoplayJob?.cancel()
        autoplayJob = null
        _isLoadingAutoplay.value = false
    }

    // Dynamic Server Base URL Configuration
    fun setBaseUrl(newUrl: String) {
        val normalized = if (newUrl.endsWith("/")) newUrl else "$newUrl/"
        sessionManager.saveBaseUrl(normalized)
        apiService = NetworkClient.createService(normalized, getApplication())
        musicSearchUseCaseCache = null
        loadTrendingOnlineTracks()
        if (sessionManager.isLoggedIn()) {
            validateSession()
            loadBackendData()
        }
    }

    fun getBaseUrl(): String = sessionManager.getBaseUrl()

    fun playTrack(track: AudioTrack) {
        userManuallyPaused.set(false)
        cancelPendingAutoplay()
        val currentTrack = playbackState.value.currentTrack
        if (currentTrack != null && areTrackIdsEqual(track.id, currentTrack.id)) {
            if (playbackState.value.isPlaying) {
                pause()
            } else {
                play()
            }
            return
        }

        // If the track belongs to local favorites and current queue doesn't contain it, play the favorites queue
        val favs = localFavorites.value
        val favIndex = favs.indexOfFirst { areTrackIdsEqual(it.id, track.id) }
        if (favIndex >= 0 && (playbackState.value.queue.isEmpty() || playbackState.value.queue.none { areTrackIdsEqual(it.id, track.id) })) {
            val favTracks = favs.map { it.toAudioTrack() }
            playQueue(favTracks, favIndex)
            return
        }

        // If the track is among local tracks and queue is empty, play local tracks queue
        val locals = _localTracks.value
        val localIndex = locals.indexOfFirst { areTrackIdsEqual(it.id, track.id) }
        if (localIndex >= 0 && (playbackState.value.queue.isEmpty() || playbackState.value.queue.none { areTrackIdsEqual(it.id, track.id) })) {
            playQueue(locals, localIndex)
            return
        }

        playerController.playTrack(track)
    }

    fun playLocalTrack(track: AudioTrack) {
        userManuallyPaused.set(false)
        cancelPendingAutoplay()
        val currentTrack = playbackState.value.currentTrack
        if (currentTrack != null && areTrackIdsEqual(track.id, currentTrack.id)) {
            if (playbackState.value.isPlaying) {
                pause()
            } else {
                play()
            }
            return
        }
        val tracks = _localTracks.value
        if (tracks.isNotEmpty()) {
            val index = tracks.indexOfFirst { areTrackIdsEqual(it.id, track.id) }.coerceAtLeast(0)
            playQueue(tracks, index)
        } else {
            playTrack(track)
        }
    }

    fun playQueue(tracks: List<AudioTrack>, startIndex: Int = 0) {
        userManuallyPaused.set(false)
        cancelPendingAutoplay()
        playerController.setQueue(tracks, startIndex, autoPlay = true)
    }

    fun playRadioStation(station: RadioStationDto) {
        val countryStations = RadioCatalog.DEFAULT_UA_RADIO_STATIONS
        val sourceList = if (countryStations.any { it.stationId == station.stationId }) {
            countryStations
        } else {
            listOf(station) + countryStations
        }
        val tracks = sourceList.map { AudioTrack.fromRadio(it) }
        val index = sourceList.indexOfFirst { it.stationId == station.stationId }.coerceAtLeast(0)
        playQueue(tracks, index)
    }

    fun playYouTubeTrack(track: com.musicplayer.android.core.network.YouTubeTrackDto) {
        val baseUrl = sessionManager.getBaseUrl()
        val allYouTube = _searchedYouTubeTracks.value
        if (allYouTube.isNotEmpty()) {
            val audioTracks = allYouTube.map { AudioTrack.fromYouTube(it, baseUrl) }
            val index = allYouTube.indexOfFirst { it.externalId == track.externalId }.coerceAtLeast(0)
            playQueue(audioTracks, index)
        } else {
            playTrack(AudioTrack.fromYouTube(track, baseUrl))
        }
    }

    // Audio Effects & Equalizer Controls
    fun setEqualizerEnabled(enabled: Boolean): Boolean {
        return AudioEffectsManager.setEnabled(enabled, getApplication())
    }

    fun setEqualizerPreset(presetName: String) {
        AudioEffectsManager.setPreset(presetName, getApplication())
    }

    fun setBassBoostStrength(strength: Short) {
        AudioEffectsManager.setBassBoost(strength, getApplication())
    }

    fun setEqualizerBandLevel(band: Short, level: Short) {
        AudioEffectsManager.setBandLevel(band, level, getApplication())
    }

    fun setLoudnessEnhancerGain(gainMb: Int) {
        AudioEffectsManager.setLoudnessEnhancerGain(gainMb, getApplication())
    }

    fun resetEqualizer() {
        AudioEffectsManager.resetToFlat(getApplication())
    }

    // Queue Management
    fun addToQueue(track: AudioTrack) {
        playerController.addToQueue(track)
    }

    fun addTracksToQueue(tracks: List<AudioTrack>) {
        playerController.addTracksToQueue(tracks)
    }

    fun removeFromQueue(index: Int) {
        playerController.removeFromQueue(index)
    }

    fun skipToQueueItem(index: Int) {
        playerController.skipToQueueItem(index)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        playerController.moveQueueItem(fromIndex, toIndex)
    }

    // Sleep Timer Controls
    val sleepTimerRemainingSeconds: StateFlow<Long> = com.musicplayer.android.core.audio.SleepTimer.remainingSeconds
    val isSleepTimerActive: StateFlow<Boolean> = com.musicplayer.android.core.audio.SleepTimer.isActive

    fun startSleepTimer(minutes: Int) {
        com.musicplayer.android.core.audio.SleepTimer.start(minutes) {
            val svc = com.musicplayer.android.core.audio.MusicPlayerService.activeInstance
            if (svc != null) svc.pauseFromSleepTimer() else pause()
        }
    }

    fun cancelSleepTimer() {
        com.musicplayer.android.core.audio.SleepTimer.cancel()
    }

    // Local Favorites & History Management (favorites delegated to LibrarySyncManager)
    fun toggleLocalFavorite(track: AudioTrack) = librarySyncManager.toggleLocalFavorite(track)

    fun clearPlayHistory() {
        viewModelScope.launch {
            db.playHistoryDao().clearAllHistory()
        }
    }

    // Data Loading & API Calls
    fun loadLocalTracks() {
        viewModelScope.launch {
            try {
                val scanned = localScanner.getLocalAudioTracks()
                val appCtx = getApplication<Application>()
                val cachedDownloaded = withContext(Dispatchers.IO) {
                    runCatching {
                        db.cachedTrackDao().getDownloadedTracksSync().filter { it.hasValidDownloadedFile() }
                    }.getOrDefault(emptyList())
                }
                val filteredLocals = scanned
                    .filterNot { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isUnplayable(it.id) }
                val enriched = com.musicplayer.android.core.download.TrackDownloadManager
                    .enrichLocalTracksWithCachedArtwork(filteredLocals, cachedDownloaded)
                _localTracks.value = enriched

                // Backfill missing offline covers for previously downloaded tracks in background
                val missingOfflineCovers = cachedDownloaded.filter { entity ->
                    val art = entity.artworkUrl.orEmpty()
                    val needsDownload = art.startsWith("http://") || art.startsWith("https://") ||
                        (art.isBlank() && entity.id.startsWith("youtube_"))
                    needsDownload && com.musicplayer.android.core.download.TrackDownloadManager.findOfflineCoverFile(appCtx, entity.id) == null
                }
                if (missingOfflineCovers.isNotEmpty() && isOnline.value) {
                    coverBackfillJob?.cancel()
                    coverBackfillJob = viewModelScope.launch(Dispatchers.IO) {
                        var anyUpdated = false
                        for (entity in missingOfflineCovers.take(15)) {
                            currentCoroutineContext().ensureActive()
                            val localCoverUri = com.musicplayer.android.core.download.TrackDownloadManager
                                .downloadArtworkToOfflineCache(appCtx, entity.id, entity.artworkUrl)
                            if (!localCoverUri.isNullOrBlank() && localCoverUri.startsWith("file://")) {
                                runCatching {
                                    // Atomic column update never overwrites localFilePath with stale snapshot data
                                    if (db.cachedTrackDao().updateArtworkUrl(entity.id, localCoverUri) > 0) {
                                        anyUpdated = true
                                    }
                                }
                            }
                        }
                        if (anyUpdated) {
                            com.musicplayer.android.core.audio.AudioArtworkFetcher.clearCache()
                            val refreshedCached = runCatching {
                                db.cachedTrackDao().getDownloadedTracksSync().filter { it.hasValidDownloadedFile() }
                            }.getOrDefault(emptyList())
                            val reEnriched = com.musicplayer.android.core.download.TrackDownloadManager
                                .enrichLocalTracksWithCachedArtwork(_localTracks.value, refreshedCached)
                            _localTracks.value = reEnriched
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun loadBackendData() {
        loadBackendDataJob?.cancel()
        loadBackendDataJob = viewModelScope.launch {
            try {
                loadPlaylists()
                loadFavoriteTracks()
                loadTrendingOnlineTracks()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /**
     * Fix #25: Debounced Jamendo search (400ms delay) to prevent hammering the network.
     */
    private fun notifyOnlineSearchError(e: Throwable) {
        if (e is CancellationException) return
        val url = sessionManager.getBaseUrl()
        _onlineSearchError.value = "Сервер недоступний ($url). Перевірте підключення до бекенду або адресу в Налаштуваннях."
    }


    fun searchYouTube(query: String, limit: Int = 20) {
        youtubeSearchJob?.cancel()
        _onlineSearchError.value = null
        if (query.isBlank()) {
            _searchedYouTubeTracks.value = emptyList()
            refreshOnlineSearchResults("")
            return
        }
        youtubeSearchJob = viewModelScope.launch(Dispatchers.Default) {
            delay(350L)
            try {
                // 1. Client-side NewPipe extractor runs concurrently on device network (~0.8s)
                val newPipeDeferred = async(Dispatchers.IO) {
                    com.musicplayer.android.core.online.YouTubeExtractorService.search(query.trim(), limit)
                }

                // 2. Fast-timeout backend probe (fails in 2.5s if server unreachable, never hangs!)
                val backendDeferred = async(Dispatchers.IO) {
                    try {
                        withTimeoutOrNull(2500L) {
                            val response = apiService.searchYouTubeTracks(query.trim(), limit)
                            if (response.isSuccessful) response.body().orEmpty() else emptyList()
                        } ?: emptyList()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        emptyList()
                    }
                }

                val supplementalTracks = newPipeDeferred.await()
                val primaryTracks = backendDeferred.await()
                currentCoroutineContext().ensureActive()

                val tracks = mergeYouTubeSearchResults(query, primaryTracks, supplementalTracks, limit)
                currentCoroutineContext().ensureActive()

                _searchedYouTubeTracks.value = tracks
                if (tracks.isNotEmpty()) {
                    _onlineSearchError.value = null
                }
                refreshOnlineSearchResults(query.trim())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
                _searchedYouTubeTracks.value = emptyList()
                notifyOnlineSearchError(e)
            }
        }
    }


    fun loadTrendingOnlineTracks() {
        viewModelScope.launch {
            try {
                val baseUrl = getBaseUrl()
                val tracks = kotlinx.coroutines.coroutineScope {
                    val ytDeferred = async(Dispatchers.IO) {
                        val list = mutableListOf<AudioTrack>()
                        try {
                            var ytTracks: List<YouTubeTrackDto>? = kotlinx.coroutines.withTimeoutOrNull(2500L) {
                                try {
                                    val ytResp = apiService.searchYouTubeTracks("Ukraine Top Hits", 15)
                                    if (ytResp.isSuccessful && !ytResp.body().isNullOrEmpty()) ytResp.body() else null
                                } catch (_: Exception) {
                                    null
                                }
                            }
                            if (ytTracks.isNullOrEmpty()) {
                                ytTracks = com.musicplayer.android.core.online.YouTubeExtractorService.search("Ukraine Top Hits", 15)
                            }
                            if (!ytTracks.isNullOrEmpty()) {
                                list.addAll(ytTracks.map { AudioTrack.fromYouTube(it, baseUrl) })
                            }
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                        list
                    }

                    val scDeferred = async(Dispatchers.IO) {
                        val list = mutableListOf<AudioTrack>()
                        kotlinx.coroutines.withTimeoutOrNull(2500L) {
                            try {
                                val scResp = apiService.searchSoundCloudTracks("Top Hits", 10)
                                if (scResp.isSuccessful && !scResp.body().isNullOrEmpty()) {
                                    list.addAll(scResp.body()!!.map { AudioTrack.fromSoundCloud(it, baseUrl) })
                                }
                            } catch (_: Exception) {
                            }
                        }
                        list
                    }

                    ytDeferred.await() + scDeferred.await()
                }

                val playableTracks = tracks.filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }
                if (playableTracks.isNotEmpty()) {
                    _trendingOnlineTracks.value = playableTracks
                    val upcomingIds = playableTracks.take(8).map { it.id }.filter { it.startsWith("youtube_") || it.contains("youtu") }
                    com.musicplayer.android.core.online.YouTubeExtractorService.prefetchNextTracks(upcomingIds)
                    if (_homeSimilarTracks.value.isEmpty() && !_isHomeSimilarLoading.value) {
                        refreshHomeSimilarTracks(seedTrack = null)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /**
     * Unified multi-source search (ТЗ Section 3).
     * Queries SoundCloud, Audius and Jamendo in parallel with 400ms debounce.
     * Merges results in order SC → Audius → Jamendo, deduplicates by source+externalId.
     * Per-source errors do NOT block other sources.
     * On offline: returns Room-cached tracks instead.
     */
    fun searchAllSources(query: String, limit: Int = 20) {
        unifiedSearchJob?.cancel()
        if (!com.musicplayer.android.core.audio.hasSearchableQueryContent(query)) {
            _unifiedSearchResults.value = emptyList()
            _unifiedSearchErrors.value = emptyMap()
            _isUnifiedSearchOffline.value = false
            _isLoading.value = false
            refreshOnlineSearchResults("")
            return
        }
        _unifiedSearchErrors.value = emptyMap()
        _isUnifiedSearchOffline.value = false
        unifiedSearchJob = viewModelScope.launch(Dispatchers.Default) {
            delay(350L)
            _isLoading.value = true
            try {
                val result = withContext(Dispatchers.IO) {
                    getMusicSearchUseCase().search(
                        query = query,
                        limit = limit,
                        backendBaseUrl = sessionManager.getBaseUrl()
                    )
                }
                _unifiedSearchResults.value = result.tracks
                _unifiedSearchErrors.value = result.errors.mapValues { it.value.message.orEmpty() }
                _isUnifiedSearchOffline.value = result.isOfflineFallback
                refreshOnlineSearchResults(query.trim())

                if (result.allSourcesFailed) {
                    android.util.Log.w("MainPlayerViewModel", "Search sources failed for query: '$query'")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("MainPlayerViewModel", "searchAllSources error: ${e.message}", e)
                _unifiedSearchErrors.value = mapOf("all" to (e.message ?: "Unknown error"))
            } finally {
                if (unifiedSearchJob === currentCoroutineContext()[Job]) {
                    _isLoading.value = false
                }
            }
        }
    }


    fun saveSearchToHistory(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) return
        _searchHistory.value = sessionManager.addSearchHistory(clean)
    }

    fun removeSearchHistoryItem(query: String) {
        _searchHistory.value = sessionManager.removeSearchHistoryItem(query)
    }

    fun clearSearchHistory() {
        sessionManager.clearSearchHistory()
        _searchHistory.value = emptyList()
    }

    /**
     * Updates unified search query and performs lightning-fast background filtering
     * on Dispatchers.Default. Zero UI thread work ensures 120 FPS typing.
     */
    fun updateSearchQuery(query: String) {
        val q = query.trim()
        _searchQuery.value = q
        if (!com.musicplayer.android.core.audio.hasSearchableQueryContent(q)) {
            searchPipelineJob?.cancel()
            suggestionJob?.cancel()
            youtubeSearchJob?.cancel()
            unifiedSearchJob?.cancel()
            onlineMergeJob?.cancel()
            _isLoading.value = false
            _searchSuggestions.value = emptyList()
            _searchedYouTubeTracks.value = emptyList()
            _unifiedSearchResults.value = emptyList()
            _searchUiResults.value = SearchUiResults(query = if (q.isBlank()) "" else q)
            return
        }

        // Clear stale online results immediately so cross-query / offline results never mix
        youtubeSearchJob?.cancel()
        unifiedSearchJob?.cancel()
        onlineMergeJob?.cancel()
        _searchedYouTubeTracks.value = emptyList()
        _unifiedSearchResults.value = emptyList()
        _searchUiResults.value = _searchUiResults.value.copy(onlineResults = emptyList())

        // Real-time suggestions from Google/YouTube Suggest API (~50ms)
        suggestionJob?.cancel()
        suggestionJob = viewModelScope.launch(Dispatchers.IO) {
            delay(100L)
            val suggestions = com.musicplayer.android.core.search.SearchSuggestionService.getSuggestions(q)
            if (_searchQuery.value == q) {
                _searchSuggestions.value = suggestions
            }
        }

        searchPipelineJob?.cancel()
        searchPipelineJob = viewModelScope.launch(Dispatchers.Default) {
            // Instant local and cached tracks relevance filtering on Dispatchers.Default
            val loc = _localTracks.value
                .map { it to it.calculateSearchRelevanceScore(q) }
                .filter { it.second >= 0 }
                .sortedByDescending { it.second }
                .map { it.first }

            val cac = cachedTracks.value
                .filter { it.hasValidDownloadedFile() }
                .map { it.toAudioTrack() }
                .map { it to it.calculateSearchRelevanceScore(q) }
                .filter { it.second >= 0 }
                .sortedByDescending { it.second }
                .map { it.first }

            if (_searchQuery.value != q) return@launch
            _searchUiResults.value = _searchUiResults.value.copy(
                query = q,
                localTracks = loc,
                cachedTracks = cac
            )

            // Trigger debounced online searches concurrently
            if (isOnline.value) {
                searchYouTube(q)
                searchAllSources(q)
            }
        }
    }

    private fun refreshOnlineSearchResults(query: String) {
        onlineMergeJob?.cancel()
        if (query.isBlank()) {
            _searchUiResults.value = _searchUiResults.value.copy(onlineResults = emptyList())
            return
        }
        val currentYt = _searchedYouTubeTracks.value
        val currentUnified = _unifiedSearchResults.value
        val baseUrl = getBaseUrl()

        onlineMergeJob = viewModelScope.launch(Dispatchers.Default) {
            val rawOnline = (currentYt.map { AudioTrack.fromYouTube(it, baseUrl) } +
                currentUnified.map { it.toAudioTrack(baseUrl) })
                .filter { com.musicplayer.android.core.audio.UnplayableTrackRegistry.isTrackDisplayable(it) }

            val onl = rawOnline.withIndex()
                .map { indexed ->
                    val rawScore = indexed.value.calculateSearchRelevanceScore(query)
                    // If exact/strong title/artist match, give high score.
                    // Otherwise, preserve natural YouTube AI streaming order so thematic/genre songs remain at top.
                    val effectiveScore = if (rawScore >= 250) rawScore else (150 - indexed.index.coerceAtMost(100))
                    Triple(
                        indexed.value,
                        effectiveScore,
                        indexed.index
                    )
                }
                .sortedWith(
                    compareByDescending<Triple<AudioTrack, Int, Int>> { it.second }
                        .thenBy { it.third }
                )
                .distinctBy { result ->
                    result.first.searchDeduplicationKey().ifBlank { "id:${result.first.id}" }
                }
                .map { it.first }

            if (_searchQuery.value != query) return@launch
            _searchUiResults.value = _searchUiResults.value.copy(
                onlineResults = onl
            )
            val upcomingIds = onl.take(3).map { it.id }.filter { it.startsWith("youtube_") || it.contains("youtu") }
            com.musicplayer.android.core.online.YouTubeExtractorService.prefetchNextTracks(upcomingIds)
        }
    }

    // ─── Playlists & Favorites (delegated to LibrarySyncManager) ──────────
    fun loadPlaylists() = librarySyncManager.loadPlaylists()

    fun getPlaylistTracks(playlistId: Long): Flow<List<LocalPlaylistTrackEntity>> =
        librarySyncManager.getPlaylistTracks(playlistId)

    fun createLocalPlaylist(name: String) = librarySyncManager.createLocalPlaylist(name)

    fun deleteLocalPlaylist(playlistId: Long) = librarySyncManager.deleteLocalPlaylist(playlistId)

    fun addTrackToLocalPlaylist(playlistId: Long, track: AudioTrack) =
        librarySyncManager.addTrackToLocalPlaylist(playlistId, track)

    fun addTracksToLocalPlaylist(playlistId: Long, tracks: List<AudioTrack>) =
        librarySyncManager.addTracksToLocalPlaylist(playlistId, tracks)

    fun createLocalPlaylistWithTracks(name: String, tracks: List<AudioTrack>, onCreated: ((Long) -> Unit)? = null) =
        librarySyncManager.createLocalPlaylistWithTracks(name, tracks, onCreated)

    fun removeTrackFromLocalPlaylist(playlistId: Long, trackId: String, rowId: Long = 0L) =
        librarySyncManager.removeTrackFromLocalPlaylist(playlistId, trackId, rowId)

    fun playLocalPlaylist(playlistId: Long, startIndex: Int = 0) {
        userManuallyPaused.set(false)
        cancelPendingAutoplay()
        viewModelScope.launch {
            try {
                val tracks = db.localPlaylistDao().getTracksForPlaylistSync(playlistId).map { it.toAudioTrack() }
                if (tracks.isNotEmpty()) {
                    playerController.setQueue(tracks, startIndex)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun createPlaylist(name: String) = librarySyncManager.createPlaylist(name)

    fun deletePlaylist(playlistId: Int) = librarySyncManager.deletePlaylist(playlistId)

    fun addTrackToPlaylist(playlistId: Int, track: AudioTrack, source: String? = null) =
        librarySyncManager.addTrackToPlaylist(playlistId, track, source)

    fun removeTrackFromPlaylist(playlistId: Int, trackId: Int) =
        librarySyncManager.removeTrackFromPlaylist(playlistId, trackId)

    fun loadFavoriteTracks() = librarySyncManager.loadFavoriteTracks()

    fun addTrackToFavorites(track: AudioTrack, source: String? = null) =
        librarySyncManager.addTrackToFavorites(track, source)

    fun removeFavoriteTrack(id: Int) = librarySyncManager.removeFavoriteTrack(id)

    // Active download jobs & progress
    private val activeDownloadJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val _downloadProgress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Int>> = _downloadProgress.asStateFlow()

    // Direct Device Downloading & Room DB operations
    fun downloadTrackToDevice(track: AudioTrack) {
        // Rule 1: Never download live streams
        if (track.isLiveStream) {
            _authStatusMessage.value = "Неможливо завантажити прямий радіоефір"
            return
        }

        // Cancel previous job for the same track if any
        activeDownloadJobs[track.id]?.cancel()
        _downloadProgress.update { it + (track.id to 0) }

        val job = viewModelScope.launch {
            try {
                _authStatusMessage.value = "Завантаження: ${track.title} розпочато..."
                val downloadedFile = com.musicplayer.android.core.download.TrackDownloadManager.downloadTrackToDevice(
                    context = getApplication(),
                    track = track,
                    backendBaseUrl = sessionManager.getBaseUrl(),
                    onProgress = { progress ->
                        _downloadProgress.update { it + (track.id to progress) }
                    }
                )

                if (downloadedFile != null && downloadedFile.exists() && downloadedFile.length() >= 51_200L) {
                    val localCoverUri = com.musicplayer.android.core.download.TrackDownloadManager
                        .downloadArtworkToOfflineCache(getApplication(), track.id, track.artworkUrl)
                        ?: track.artworkUrl
                    db.cachedTrackDao().insertTrack(
                        CachedTrackEntity(
                            id = track.id,
                            title = track.title,
                            artist = track.artist,
                            localFilePath = downloadedFile.absolutePath,
                            originalUrl = track.audioUrl,
                            artworkUrl = localCoverUri,
                            durationMs = track.durationMs,
                            cachedAtTimestamp = System.currentTimeMillis()
                        )
                    )
                    com.musicplayer.android.core.audio.AudioArtworkFetcher.clearCache()
                    loadLocalTracks()
                    _authStatusMessage.value = "Завантажено на пристрій: ${track.artist} - ${track.title}"
                } else {
                    _authStatusMessage.value = "Не вдалося завантажити трек: помилка мережі"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("MainPlayerViewModel", "Error downloading track: ${e.message}", e)
                _authStatusMessage.value = "Помилка завантаження: ${e.message}"
            } finally {
                val selfJob = currentCoroutineContext()[Job]
                if (activeDownloadJobs[track.id] === selfJob) {
                    activeDownloadJobs.remove(track.id)
                    _downloadProgress.update { it - track.id }
                }
            }
        }
        activeDownloadJobs[track.id] = job
    }

    /** Backwards compatibility alias for caching/downloading */
    fun cacheTrack(track: AudioTrack) = downloadTrackToDevice(track)

    fun cancelDownload(trackId: String) {
        activeDownloadJobs[trackId]?.cancel()
        activeDownloadJobs.remove(trackId)
        _downloadProgress.update { it - trackId }
    }

    data class DeviceDeleteResult(
        val deletedCount: Int = 0,
        val pendingIntentSender: android.content.IntentSender? = null,
        val pendingTracks: List<AudioTrack> = emptyList()
    )

    fun removeCachedTrack(trackId: String) {
        viewModelScope.launch {
            try {
                val existing = db.cachedTrackDao().getTrackById(trackId)
                if (existing == null || !existing.hasValidDownloadedFile()) {
                    com.musicplayer.android.core.download.TrackDownloadManager.deleteOfflineCoverForTrack(
                        getApplication(),
                        trackId
                    )
                    db.cachedTrackDao().deleteTrack(trackId)
                } else {
                    deleteDeviceTracks(listOf(existing.toAudioTrack()))
                }
            } catch (e: Exception) {
                android.util.Log.e("MainPlayerViewModel", "Error removing cached track: ${e.message}", e)
            }
        }
    }

    /**
     * Deletes on-device / downloaded tracks cleanly across active playback queue,
     * app-downloaded files + Room [CachedTrackEntity], and Android MediaStore.
     * Tracks requiring Android 10+ user consent are NOT detached from queue or wiped
     * from Room/private storage until consent succeeds in [completePendingDeviceTrackDeletion].
     */
    suspend fun deleteDeviceTracks(tracks: List<AudioTrack>): DeviceDeleteResult {
        if (tracks.isEmpty()) return DeviceDeleteResult()
        val appContext = getApplication<Application>()

        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val allCached = try {
                db.cachedTrackDao().getDownloadedTracksSync()
            } catch (e: Exception) {
                emptyList()
            }

            var deletedCount = 0
            val deletedTracks = mutableListOf<AudioTrack>()
            val consentUris = mutableListOf<android.net.Uri>()
            var recoverableSender: android.content.IntentSender? = null
            val pendingConsentTracks = mutableListOf<AudioTrack>()

            for (track in tracks) {
                var removedForThisTrack = false
                var needsConsentForThisTrack = false

                val matchingCached = allCached.filter {
                    com.musicplayer.android.core.download.TrackDownloadManager.doesCachedEntityMatchLocalTrack(it, track)
                }

                // 1. Check/delete public MediaStore URIs first so consent-gated tracks stay intact on cancel
                for (entity in matchingCached) {
                    if (!track.id.startsWith("local_")) {
                        val exportedUris = com.musicplayer.android.core.download.TrackDownloadManager
                            .findPublicMediaStoreUrisForEntity(appContext, entity)
                        for (exportedUri in exportedUris) {
                            when (val res = com.musicplayer.android.core.download.TrackDownloadManager.tryDeleteMediaUri(appContext, exportedUri)) {
                                com.musicplayer.android.core.download.TrackDownloadManager.UriDeleteOutcome.Deleted -> {
                                    removedForThisTrack = true
                                }
                                is com.musicplayer.android.core.download.TrackDownloadManager.UriDeleteOutcome.NeedsConsent -> {
                                    consentUris.add(res.uri)
                                    if (recoverableSender == null) recoverableSender = res.recoverableIntentSender
                                    needsConsentForThisTrack = true
                                }
                                com.musicplayer.android.core.download.TrackDownloadManager.UriDeleteOutcome.Failed -> Unit
                            }
                        }
                    }
                }

                val url = track.audioUrl
                if (url.startsWith("content://")) {
                    val uri = android.net.Uri.parse(url)
                    when (val res = com.musicplayer.android.core.download.TrackDownloadManager.tryDeleteMediaUri(appContext, uri)) {
                        com.musicplayer.android.core.download.TrackDownloadManager.UriDeleteOutcome.Deleted -> {
                            removedForThisTrack = true
                        }
                        is com.musicplayer.android.core.download.TrackDownloadManager.UriDeleteOutcome.NeedsConsent -> {
                            consentUris.add(res.uri)
                            if (recoverableSender == null) recoverableSender = res.recoverableIntentSender
                            needsConsentForThisTrack = true
                        }
                        com.musicplayer.android.core.download.TrackDownloadManager.UriDeleteOutcome.Failed -> Unit
                    }
                }

                if (needsConsentForThisTrack) {
                    pendingConsentTracks.add(track)
                    continue
                }

                // 2. No consent required: delete matching CachedTrackEntity & private offline files
                for (entity in matchingCached) {
                    val fileRemoved = com.musicplayer.android.core.download.TrackDownloadManager.deleteDownloadedTrack(
                        entity.localFilePath
                    )
                    com.musicplayer.android.core.download.TrackDownloadManager.deleteOfflineCoverForTrack(
                        appContext,
                        entity.id
                    )
                    db.cachedTrackDao().deleteTrack(entity.id)
                    if (fileRemoved) removedForThisTrack = true
                }

                if (url.startsWith("file://") || url.startsWith("/")) {
                    val path = if (url.startsWith("file://")) {
                        com.musicplayer.android.core.download.TrackDownloadManager.resolveLocalFileFromUriString(url)?.absolutePath
                    } else url
                    if (com.musicplayer.android.core.download.TrackDownloadManager.deleteDownloadedTrack(path)) {
                        removedForThisTrack = true
                    }
                }

                if (removedForThisTrack) {
                    deletedCount++
                    deletedTracks.add(track)
                }
            }

            if (deletedTracks.isNotEmpty()) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    detachTracksFromPlaybackQueue(deletedTracks)
                }
            }

            // Refresh device scan list immediately for any directly deleted tracks
            loadLocalTracks()

            val batchIntentSender = when {
                consentUris.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R -> {
                    try {
                        android.provider.MediaStore.createDeleteRequest(
                            appContext.contentResolver,
                            consentUris.distinct()
                        ).intentSender
                    } catch (e: Exception) {
                        android.util.Log.e("MainPlayerViewModel", "createDeleteRequest failed: ${e.message}", e)
                        recoverableSender
                    }
                }
                else -> recoverableSender
            }

            DeviceDeleteResult(
                deletedCount = deletedCount,
                pendingIntentSender = batchIntentSender,
                pendingTracks = pendingConsentTracks.distinctBy { it.id }
            )
        }
    }

    suspend fun completePendingDeviceTrackDeletion(tracks: List<AudioTrack>) {
        if (tracks.isEmpty()) return
        kotlinx.coroutines.withContext(Dispatchers.Main) {
            detachTracksFromPlaybackQueue(tracks)
        }
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val allCached = try {
                db.cachedTrackDao().getDownloadedTracksSync()
            } catch (e: Exception) {
                emptyList()
            }
            for (track in tracks) {
                allCached
                    .filter { com.musicplayer.android.core.download.TrackDownloadManager.doesCachedEntityMatchLocalTrack(it, track) }
                    .forEach { entity ->
                        com.musicplayer.android.core.download.TrackDownloadManager.deleteDownloadedTrack(entity.localFilePath)
                        db.cachedTrackDao().deleteTrack(entity.id)
                    }
            }
            loadLocalTracks()
        }
    }

    private fun detachTracksFromPlaybackQueue(tracks: List<AudioTrack>) {
        val state = playbackState.value
        val activeId = state.currentTrack?.id
        val isDeletingActive = activeId != null && tracks.any {
            areTrackIdsEqual(it.id, activeId) || it.audioUrl == state.currentTrack.audioUrl
        }
        if (isDeletingActive && state.isPlaying) {
            playerController.pause()
        }
        val indicesToRemove = state.queue.mapIndexedNotNull { idx, qTrack ->
            val matches = tracks.any {
                areTrackIdsEqual(it.id, qTrack.id) || it.audioUrl == qTrack.audioUrl
            }
            if (matches) idx else null
        }.sortedDescending()
        indicesToRemove.forEach { idx ->
            playerController.removeFromQueue(idx)
        }
    }

    // Auth actions
    fun login(email: String, pass: String) {
        viewModelScope.launch {
            try {
                _authStatusMessage.value = "Вхід..."
                val resp = apiService.login(LoginRequestDto(email = email.trim(), password = pass))
                if (resp.isSuccessful && resp.body() != null) {
                    val authData = resp.body()!!
                    val token = authData.resolvedAccessToken()
                    if (!token.isNullOrBlank()) {
                        accountStateMutex.withLock {
                            val prevUserId = sessionManager.getLastAccountUserId() ?: sessionManager.getUserId()
                            val newUserId = authData.userId
                            if (prevUserId != null && newUserId != null && prevUserId != newUserId) {
                                val ownedIds = librarySyncManager.getTrackedOwnedPlaylistIds()
                                clearAccountLocalState(ownedIds)
                            }
                            NetworkClient.authInterceptor.authToken = token
                            sessionManager.saveSession(
                                token = token,
                                userId = newUserId,
                                username = authData.username,
                                email = authData.email ?: email,
                                refreshToken = authData.refreshToken
                            )
                            sessionManager.saveLastAccountUserId(newUserId)
                            _currentUser.value = authData.username ?: authData.email ?: email
                            _authStatusMessage.value = "Авторизовано: ${_currentUser.value}"
                            sessionGeneration.incrementAndGet()
                            loadBackendData()
                        }
                    } else {
                        _authStatusMessage.value = "Помилка: відсутній токен авторизації"
                    }
                } else {
                    _authStatusMessage.value = "Помилка входу: HTTP ${resp.code()}"
                }
            } catch (e: Exception) {
                _authStatusMessage.value = "Сервер недоступний: ${e.message}"
            }
        }
    }

    fun register(username: String, email: String, pass: String) {
        viewModelScope.launch {
            try {
                _authStatusMessage.value = "Реєстрація..."
                val resp = apiService.register(RegisterRequestDto(username = username.trim(), email = email.trim(), password = pass))
                if (resp.isSuccessful) {
                    val user = resp.body()
                    val accessToken = user?.resolvedAccessToken()
                    if (!accessToken.isNullOrBlank()) {
                        accountStateMutex.withLock {
                            val prevUserId = sessionManager.getLastAccountUserId() ?: sessionManager.getUserId()
                            val newUserId = user.id
                            if (prevUserId != null && prevUserId != newUserId) {
                                val ownedIds = librarySyncManager.getTrackedOwnedPlaylistIds()
                                clearAccountLocalState(ownedIds)
                            }
                            NetworkClient.authInterceptor.authToken = accessToken
                            sessionManager.saveSession(
                                token = accessToken,
                                userId = newUserId,
                                username = user.username,
                                email = user.email,
                                refreshToken = user.refreshToken
                            )
                            sessionManager.saveLastAccountUserId(newUserId)
                            _currentUser.value = user.username
                            _authStatusMessage.value = "Реєстрація успішна! Авторизовано: ${user.username}"
                            sessionGeneration.incrementAndGet()
                            loadBackendData()
                        }
                    } else {
                        _authStatusMessage.value = "Реєстрація успішна! Входимо..."
                        login(email, pass)
                    }
                } else {
                    _authStatusMessage.value = "Помилка реєстрації: HTTP ${resp.code()}"
                }
            } catch (e: Exception) {
                _authStatusMessage.value = "Сервер недоступний: ${e.message}"
            }
        }
    }

    fun logout() {
        sessionGeneration.incrementAndGet()
        validateSessionJob?.cancel()
        validateSessionJob = null
        loadBackendDataJob?.cancel()
        loadBackendDataJob = null
        val currentRefresh = sessionManager.getRefreshToken()
        val ownedIds = librarySyncManager.getTrackedOwnedPlaylistIds()
        NetworkClient.authInterceptor.authToken = null
        sessionManager.clearSession()
        sessionManager.saveLastAccountUserId(null)
        _currentUser.value = null
        librarySyncManager.clearInMemoryAccountState()
        _authStatusMessage.value = "Ви вийшли з акаунту"

        viewModelScope.launch {
            accountStateMutex.withLock {
                clearAccountLocalState(ownedIds)
            }
            if (!currentRefresh.isNullOrBlank()) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        apiService.revokeToken(RefreshTokenRequestDto(refreshToken = currentRefresh))
                    }
                }
            }
        }
    }

    // ─── Curated & External Playlists (delegated to OnlinePlaylistsManager)
    fun playCuratedPlaylist(playlist: com.musicplayer.android.core.online.CuratedPlaylist, startIndex: Int = 0) =
        onlinePlaylistsManager.playCuratedPlaylist(playlist, startIndex)

    fun playGenre(genre: com.musicplayer.android.core.online.MusicGenre) =
        onlinePlaylistsManager.playGenre(genre)

    fun playArtistTracks(artist: com.musicplayer.android.core.online.ArtistInfo, startIndex: Int = 0) =
        onlinePlaylistsManager.playArtistTracks(artist, startIndex)

    fun loadFeaturedYouTubePlaylistsIfNeeded(force: Boolean = false) =
        onlinePlaylistsManager.loadFeaturedYouTubePlaylistsIfNeeded(force)

    fun setPlaylistSearchSourceFilter(filter: com.musicplayer.android.core.online.ExternalPlaylistSource) =
        onlinePlaylistsManager.setPlaylistSearchSourceFilter(filter)

    fun searchExternalPlaylists(
        query: String,
        sourceFilter: com.musicplayer.android.core.online.ExternalPlaylistSource = com.musicplayer.android.core.online.ExternalPlaylistSource.YOUTUBE
    ) = onlinePlaylistsManager.searchExternalPlaylists(query, sourceFilter)

    fun openExternalPlaylist(summary: com.musicplayer.android.core.online.ExternalPlaylistSummary) =
        onlinePlaylistsManager.openExternalPlaylist(summary)

    fun openExternalPlaylist(
        urlOrId: String,
        sourceHint: String? = null,
        titleHint: String? = null,
        authorHint: String? = null,
        artworkHint: String? = null
    ) = onlinePlaylistsManager.openExternalPlaylist(urlOrId, sourceHint, titleHint, authorHint, artworkHint)

    fun openCuratedPlaylistDetails(playlist: com.musicplayer.android.core.online.CuratedPlaylist) =
        onlinePlaylistsManager.openCuratedPlaylistDetails(playlist)

    fun openGenrePlaylistDetails(genre: com.musicplayer.android.core.online.MusicGenre) =
        onlinePlaylistsManager.openGenrePlaylistDetails(genre)

    fun clearOpenedExternalPlaylist() = onlinePlaylistsManager.clearOpenedExternalPlaylist()

    fun saveOpenedPlaylistToLibrary(customName: String? = null, onSaved: ((Long, String) -> Unit)? = null) =
        onlinePlaylistsManager.saveOpenedPlaylistToLibrary(customName, onSaved)

    override fun onCleared() {
        super.onCleared()
        com.musicplayer.android.core.audio.MusicPlayerService.isUiAutoplayObserverActive = false
        NetworkClient.authInterceptor.onUnauthorizedListener = null
        val state = playbackState.value
        val track = state.currentTrack
        if (track != null) {
            persistQueueIfChanged(state, track)
            if (state.currentPositionMs > 0L) {
                sessionManager.saveLastPlayedTrack(track, state.currentPositionMs)
            }
        }
        if (ownsPlayerController) {
            playerController.release()
        }
        // Keep SleepTimer alive if background MusicPlayerService is still active
        if (com.musicplayer.android.core.audio.MusicPlayerService.activeInstance == null) {
            com.musicplayer.android.core.audio.SleepTimer.cancel()
        }
    }

    companion object {
        private const val MAX_HOME_SIMILAR_CACHE_ENTRIES = 30

        internal fun shouldAutoplayAdvanceAfterAppend(
            isEnded: Boolean,
            isPlaying: Boolean,
            userManuallyPaused: Boolean
        ): Boolean = isEnded && !isPlaying && !userManuallyPaused

        internal fun buildQueuePersistenceSignature(queue: List<AudioTrack>, currentIndex: Int): String {
            var hash = 1
            for (t in queue) {
                hash = 31 * hash + t.id.hashCode()
                hash = 31 * hash + t.audioUrl.hashCode()
                hash = 31 * hash + (t.artworkUrl?.hashCode() ?: 0)
            }
            return "${queue.size}:$hash:$currentIndex"
        }

        internal fun pickPreviousHistoryTrack(
            history: List<AudioTrack>,
            currentTrack: AudioTrack?,
            currentQueue: List<AudioTrack>
        ): AudioTrack? = history.firstOrNull { entry ->
            (currentTrack == null || !areTrackIdsEqual(entry.id, currentTrack.id)) &&
                currentQueue.none { areTrackIdsEqual(it.id, entry.id) }
        }

        val DEFAULT_UA_RADIO_STATIONS: List<RadioStationDto>
            get() = RadioCatalog.DEFAULT_UA_RADIO_STATIONS
    }
}
