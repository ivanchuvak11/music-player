package com.musicplayer.android.data.managers

import android.util.Log
import com.musicplayer.android.core.online.ArtistInfo
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.online.CuratedMusicRepository
import com.musicplayer.android.core.online.CuratedPlaylist
import com.musicplayer.android.core.online.ExternalPlaylistDetails
import com.musicplayer.android.core.online.ExternalPlaylistService
import com.musicplayer.android.core.online.ExternalPlaylistSource
import com.musicplayer.android.core.online.ExternalPlaylistSummary
import com.musicplayer.android.core.online.MusicGenre
import com.musicplayer.android.core.audio.UnplayableTrackRegistry
import com.musicplayer.android.core.online.YouTubeExtractorService
import com.musicplayer.android.core.audio.toAudioTrack
import com.musicplayer.android.core.session.SessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manages curated genres/playlists, featured YouTube playlists, external playlist search,
 * detail fetching, and saving external playlists to the local library.
 */
class OnlinePlaylistsManager(
    private val scope: CoroutineScope,
    private val sessionManager: SessionManager,
    private val onPlayMix: (List<AudioTrack>, Int) -> Unit,
    private val onPlayQueue: (List<AudioTrack>, Int) -> Unit,
    private val onCreateLocalPlaylistWithTracks: (String, List<AudioTrack>, ((Long) -> Unit)?) -> Unit
) {
    val musicGenres: List<MusicGenre> = CuratedMusicRepository.predefinedGenres

    private val _curatedPlaylists = MutableStateFlow<List<CuratedPlaylist>>(
        CuratedMusicRepository.predefinedPlaylists
    )
    val curatedPlaylists: StateFlow<List<CuratedPlaylist>> = _curatedPlaylists.asStateFlow()

    private val _curatedTracksLoading = MutableStateFlow(false)
    val curatedTracksLoading: StateFlow<Boolean> = _curatedTracksLoading.asStateFlow()

    private val _playlistSearchSourceFilter = MutableStateFlow(ExternalPlaylistSource.YOUTUBE)
    val playlistSearchSourceFilter: StateFlow<ExternalPlaylistSource> =
        _playlistSearchSourceFilter.asStateFlow()

    private val _featuredYouTubePlaylists = MutableStateFlow<List<ExternalPlaylistSummary>>(emptyList())
    val featuredYouTubePlaylists: StateFlow<List<ExternalPlaylistSummary>> =
        _featuredYouTubePlaylists.asStateFlow()

    private val _isLoadingFeaturedPlaylists = MutableStateFlow(false)
    val isLoadingFeaturedPlaylists: StateFlow<Boolean> =
        _isLoadingFeaturedPlaylists.asStateFlow()

    private val _searchedExternalPlaylists = MutableStateFlow<List<ExternalPlaylistSummary>>(emptyList())
    val searchedExternalPlaylists: StateFlow<List<ExternalPlaylistSummary>> =
        _searchedExternalPlaylists.asStateFlow()

    private val _isSearchingExternalPlaylists = MutableStateFlow(false)
    val isSearchingExternalPlaylists: StateFlow<Boolean> = _isSearchingExternalPlaylists.asStateFlow()

    private val _externalPlaylistSearchError = MutableStateFlow<String?>(null)
    val externalPlaylistSearchError: StateFlow<String?> = _externalPlaylistSearchError.asStateFlow()

    private val _openedPlaylistDetails = MutableStateFlow<ExternalPlaylistDetails?>(null)
    val openedPlaylistDetails: StateFlow<ExternalPlaylistDetails?> =
        _openedPlaylistDetails.asStateFlow()

    private val _isLoadingOpenedPlaylist = MutableStateFlow(false)
    val isLoadingOpenedPlaylist: StateFlow<Boolean> = _isLoadingOpenedPlaylist.asStateFlow()

    private val _openedPlaylistError = MutableStateFlow<String?>(null)
    val openedPlaylistError: StateFlow<String?> = _openedPlaylistError.asStateFlow()

    private var externalPlaylistSearchJob: Job? = null
    private var featuredPlaylistsJob: Job? = null
    private var openPlaylistJob: Job? = null
    private var lastPlaylistSearchQuery: String = ""

    fun pruneUnplayable(isUnplayable: (String) -> Boolean) {
        _openedPlaylistDetails.update { details ->
            if (details == null) null else {
                val filteredTracks = details.tracks.filterNot { isUnplayable(it.id) }
                if (filteredTracks.size == details.tracks.size) details else details.copy(tracks = filteredTracks)
            }
        }
    }

    fun playCuratedPlaylist(playlist: CuratedPlaylist, startIndex: Int = 0) {
        scope.launch {
            if (playlist.tracks.isNotEmpty()) {
                onPlayMix(playlist.tracks, startIndex)
                return@launch
            }
            if (playlist.searchQuery.isNotBlank()) {
                _curatedTracksLoading.value = true
                try {
                    val dtoList = withContext(Dispatchers.IO) {
                        YouTubeExtractorService.search(playlist.searchQuery, limit = 40)
                    }
                    val tracks = dtoList.map { it.toAudioTrack(sessionManager.getBaseUrl()) }
                    if (tracks.isNotEmpty()) {
                        _curatedPlaylists.value = _curatedPlaylists.value.map {
                            if (it.id == playlist.id) it.copy(tracks = tracks) else it
                        }
                        onPlayMix(tracks, startIndex)
                    }
                } catch (e: Exception) {
                    Log.e("ExternalPlaylistsCoord", "Failed to load curated playlist: ${playlist.title}", e)
                } finally {
                    _curatedTracksLoading.value = false
                }
            }
        }
    }

    fun playGenre(genre: MusicGenre) {
        scope.launch {
            _curatedTracksLoading.value = true
            try {
                val dtoList = withContext(Dispatchers.IO) {
                    YouTubeExtractorService.search(genre.searchQuery, limit = 40)
                }
                val tracks = dtoList.map { it.toAudioTrack(sessionManager.getBaseUrl()) }
                if (tracks.isNotEmpty()) {
                    onPlayMix(tracks, 0)
                }
            } catch (e: Exception) {
                Log.e("ExternalPlaylistsCoord", "Failed to load genre tracks: ${genre.name}", e)
            } finally {
                _curatedTracksLoading.value = false
            }
        }
    }

    fun playArtistTracks(artist: ArtistInfo, startIndex: Int = 0) {
        if (artist.tracks.isNotEmpty()) {
            onPlayQueue(artist.tracks, startIndex)
        }
    }

    fun loadFeaturedYouTubePlaylistsIfNeeded(force: Boolean = false) {
        if (!force && (_featuredYouTubePlaylists.value.isNotEmpty() || _isLoadingFeaturedPlaylists.value)) return
        featuredPlaylistsJob?.cancel()
        featuredPlaylistsJob = scope.launch {
            _isLoadingFeaturedPlaylists.value = true
            try {
                val results = ExternalPlaylistService.fetchFeaturedYouTubePlaylists(limit = 32)
                if (results.isNotEmpty()) {
                    _featuredYouTubePlaylists.value = results
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ExternalPlaylistsCoord", "Featured YouTube playlists load failed: ${e.message}")
            } finally {
                if (featuredPlaylistsJob === currentCoroutineContext()[Job]) {
                    _isLoadingFeaturedPlaylists.value = false
                }
            }
        }
    }

    fun setPlaylistSearchSourceFilter(filter: ExternalPlaylistSource) {
        if (_playlistSearchSourceFilter.value == filter) return
        _playlistSearchSourceFilter.value = filter
        if (lastPlaylistSearchQuery.isNotBlank()) {
            searchExternalPlaylists(lastPlaylistSearchQuery, filter)
        }
    }

    fun searchExternalPlaylists(
        query: String,
        sourceFilter: ExternalPlaylistSource = ExternalPlaylistSource.YOUTUBE
    ) {
        val clean = query.trim()
        lastPlaylistSearchQuery = clean
        externalPlaylistSearchJob?.cancel()
        _externalPlaylistSearchError.value = null
        if (clean.isBlank()) {
            _searchedExternalPlaylists.value = emptyList()
            _isSearchingExternalPlaylists.value = false
            return
        }

        externalPlaylistSearchJob = scope.launch {
            _isSearchingExternalPlaylists.value = true
            try {
                val results = ExternalPlaylistService.searchPlaylists(
                    query = clean,
                    sourceFilter = sourceFilter,
                    limitPerSource = ExternalPlaylistService.DEFAULT_SEARCH_LIMIT
                )
                _searchedExternalPlaylists.value = results
                if (results.isEmpty()) {
                    _externalPlaylistSearchError.value = "Плейлисти за запитом «$clean» не знайдено"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _searchedExternalPlaylists.value = emptyList()
                _externalPlaylistSearchError.value = "Не вдалося знайти плейлисти: ${e.message ?: "помилка мережі"}"
            } finally {
                if (externalPlaylistSearchJob === currentCoroutineContext()[Job]) {
                    _isSearchingExternalPlaylists.value = false
                }
            }
        }
    }

    fun openExternalPlaylist(summary: ExternalPlaylistSummary) {
        openExternalPlaylist(
            urlOrId = summary.url,
            sourceHint = summary.source,
            titleHint = summary.title,
            authorHint = summary.author,
            artworkHint = summary.artworkUrl
        )
    }

    fun openExternalPlaylist(
        urlOrId: String,
        sourceHint: String? = null,
        titleHint: String? = null,
        authorHint: String? = null,
        artworkHint: String? = null
    ) {
        val clean = urlOrId.trim()
        if (clean.isBlank()) return
        openPlaylistJob?.cancel()
        _openedPlaylistError.value = null
        _isLoadingOpenedPlaylist.value = true
        _openedPlaylistDetails.value = ExternalPlaylistDetails(
            summary = ExternalPlaylistSummary(
                id = clean,
                source = sourceHint
                    ?: ExternalPlaylistService.parsePlaylistUrlOrId(clean)?.source
                    ?: ExternalPlaylistSource.YOUTUBE.id,
                title = titleHint?.takeIf { it.isNotBlank() } ?: "Завантаження плейлиста...",
                author = authorHint?.takeIf { it.isNotBlank() } ?: "",
                url = clean,
                artworkUrl = artworkHint
            ),
            tracks = emptyList()
        )

        openPlaylistJob = scope.launch {
            try {
                val details = ExternalPlaylistService.fetchPlaylistDetails(
                    playlistUrlOrId = clean,
                    sourceHint = sourceHint,
                    titleHint = titleHint,
                    authorHint = authorHint,
                    artworkHint = artworkHint
                )
                if (details != null && details.tracks.isNotEmpty()) {
                    val playableTracks = details.tracks.filter {
                        UnplayableTrackRegistry.isTrackDisplayable(it)
                    }
                    if (playableTracks.isNotEmpty()) {
                        _openedPlaylistDetails.value = details.copy(tracks = playableTracks)
                        _openedPlaylistError.value = null
                        val upcomingYt = playableTracks.take(6).map { it.id }.filter { it.startsWith("youtube_") }
                        YouTubeExtractorService.prefetchNextTracks(upcomingYt)
                    } else {
                        _openedPlaylistError.value = "У плейлисті немає доступних для відтворення треків"
                    }
                } else {
                    _openedPlaylistError.value = "Плейлист порожній або не підтримується"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _openedPlaylistError.value = "Помилка завантаження плейлиста: ${e.message ?: "перевірте посилання"}"
            } finally {
                if (openPlaylistJob === currentCoroutineContext()[Job]) {
                    _isLoadingOpenedPlaylist.value = false
                }
            }
        }
    }

    fun openCuratedPlaylistDetails(playlist: CuratedPlaylist) {
        openPlaylistJob?.cancel()
        _openedPlaylistError.value = null
        val summary = ExternalPlaylistSummary(
            id = playlist.id,
            source = ExternalPlaylistSource.CURATED.id,
            title = playlist.title,
            author = playlist.description,
            url = playlist.searchQuery,
            trackCount = playlist.tracks.size
        )
        if (playlist.tracks.isNotEmpty()) {
            val playable = playlist.tracks.filter { UnplayableTrackRegistry.isTrackDisplayable(it) }
            _openedPlaylistDetails.value = ExternalPlaylistDetails(summary.copy(trackCount = playable.size), playable)
            _isLoadingOpenedPlaylist.value = false
            return
        }

        _openedPlaylistDetails.value = ExternalPlaylistDetails(summary, emptyList())
        _isLoadingOpenedPlaylist.value = true
        openPlaylistJob = scope.launch {
            try {
                val dtoList = withContext(Dispatchers.IO) {
                    YouTubeExtractorService.search(playlist.searchQuery, limit = 40)
                }
                val tracks = dtoList.map { it.toAudioTrack(sessionManager.getBaseUrl()) }
                    .filter { UnplayableTrackRegistry.isTrackDisplayable(it) }
                if (tracks.isNotEmpty()) {
                    _curatedPlaylists.value = _curatedPlaylists.value.map {
                        if (it.id == playlist.id) it.copy(tracks = tracks) else it
                    }
                    _openedPlaylistDetails.value = ExternalPlaylistDetails(
                        summary = summary.copy(trackCount = tracks.size, artworkUrl = tracks.firstOrNull()?.artworkUrl),
                        tracks = tracks
                    )
                    val upcomingYt = tracks.take(6).map { it.id }.filter { it.startsWith("youtube_") }
                    YouTubeExtractorService.prefetchNextTracks(upcomingYt)
                } else {
                    _openedPlaylistError.value = "Не вдалося завантажити треки добірки"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _openedPlaylistError.value = "Помилка завантаження добірки: ${e.message}"
            } finally {
                if (openPlaylistJob === currentCoroutineContext()[Job]) {
                    _isLoadingOpenedPlaylist.value = false
                }
            }
        }
    }

    fun openGenrePlaylistDetails(genre: MusicGenre) {
        openPlaylistJob?.cancel()
        _openedPlaylistError.value = null
        val summary = ExternalPlaylistSummary(
            id = "genre_${genre.id}",
            source = ExternalPlaylistSource.CURATED.id,
            title = genre.name,
            author = "Жанрова добірка",
            url = genre.searchQuery
        )
        _openedPlaylistDetails.value = ExternalPlaylistDetails(summary, emptyList())
        _isLoadingOpenedPlaylist.value = true
        openPlaylistJob = scope.launch {
            try {
                val dtoList = withContext(Dispatchers.IO) {
                    YouTubeExtractorService.search(genre.searchQuery, limit = 40)
                }
                val tracks = dtoList.map { it.toAudioTrack(sessionManager.getBaseUrl()) }
                    .filter { UnplayableTrackRegistry.isTrackDisplayable(it) }
                if (tracks.isNotEmpty()) {
                    _openedPlaylistDetails.value = ExternalPlaylistDetails(
                        summary = summary.copy(trackCount = tracks.size, artworkUrl = tracks.firstOrNull()?.artworkUrl),
                        tracks = tracks
                    )
                    val upcomingYt = tracks.take(6).map { it.id }.filter { it.startsWith("youtube_") }
                    YouTubeExtractorService.prefetchNextTracks(upcomingYt)
                } else {
                    _openedPlaylistError.value = "Треки для жанру не знайдено"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _openedPlaylistError.value = "Помилка завантаження жанру: ${e.message}"
            } finally {
                if (openPlaylistJob === currentCoroutineContext()[Job]) {
                    _isLoadingOpenedPlaylist.value = false
                }
            }
        }
    }

    fun clearOpenedExternalPlaylist() {
        openPlaylistJob?.cancel()
        _isLoadingOpenedPlaylist.value = false
        _openedPlaylistError.value = null
        _openedPlaylistDetails.value = null
    }

    fun saveOpenedPlaylistToLibrary(customName: String? = null, onSaved: ((Long, String) -> Unit)? = null) {
        val details = _openedPlaylistDetails.value ?: return
        if (details.tracks.isEmpty()) return
        val finalName = customName?.trim()?.takeIf { it.isNotBlank() } ?: details.summary.title
        onCreateLocalPlaylistWithTracks(finalName, details.tracks) { id ->
            onSaved?.invoke(id, finalName)
        }
    }
}
