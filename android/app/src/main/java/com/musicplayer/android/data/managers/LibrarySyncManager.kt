package com.musicplayer.android.data.managers

import android.util.Log
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.areTrackIdsEqual
import com.musicplayer.android.core.database.AppDatabase
import com.musicplayer.android.core.database.FavoriteTrackEntity
import com.musicplayer.android.core.database.LocalPlaylistEntity
import com.musicplayer.android.core.database.LocalPlaylistTrackEntity
import com.musicplayer.android.core.network.AddFavoriteTrackRequestDto
import com.musicplayer.android.core.network.AddTrackToPlaylistRequestDto
import com.musicplayer.android.core.network.CreatePlaylistRequestDto
import com.musicplayer.android.core.network.FavoriteTrackDto
import com.musicplayer.android.core.network.MusicApiService
import com.musicplayer.android.core.network.PlaylistSummaryDto
import com.musicplayer.android.core.network.TrackSourceResolver
import com.musicplayer.android.core.session.SessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns Room ↔ Backend playlist and favorite synchronization, including explicit
 * local-to-remote playlist mapping and mutex-serialized cloud mutations.
 */
class LibrarySyncManager(
    private val scope: CoroutineScope,
    private val db: AppDatabase,
    private val apiServiceProvider: () -> MusicApiService,
    private val sessionManager: SessionManager,
    private val currentSessionGeneration: () -> Int
) {
    private val _playlists = MutableStateFlow<List<PlaylistSummaryDto>>(emptyList())
    val playlists: StateFlow<List<PlaylistSummaryDto>> = _playlists.asStateFlow()

    val localPlaylists: StateFlow<List<LocalPlaylistEntity>> = db.localPlaylistDao()
        .getAllPlaylists()
        .stateIn(scope, SharingStarted.Lazily, emptyList())

    private val _favoriteTracks = MutableStateFlow<List<FavoriteTrackDto>>(emptyList())
    val favoriteTracks: StateFlow<List<FavoriteTrackDto>> = _favoriteTracks.asStateFlow()

    val localFavorites: StateFlow<List<FavoriteTrackEntity>> = db.favoriteTrackDao()
        .getAllFavorites()
        .stateIn(scope, SharingStarted.Lazily, emptyList())

    private val localToRemotePlaylistIds = ConcurrentHashMap<Long, Int>().apply {
        putAll(sessionManager.getSyncedPlaylistMapping())
    }
    private val playlistSyncMutex = Mutex()
    private val favoriteSyncMutex = Mutex()

    private fun persistPlaylistMapping() {
        sessionManager.saveSyncedPlaylistMapping(localToRemotePlaylistIds)
    }

    fun getTrackedOwnedPlaylistIds(): Set<Long> =
        sessionManager.getAccountOwnedPlaylistIds() + localToRemotePlaylistIds.keys

    fun clearInMemoryAccountState() {
        _playlists.value = emptyList()
        _favoriteTracks.value = emptyList()
        localToRemotePlaylistIds.clear()
    }

    fun loadPlaylists() {
        val gen = currentSessionGeneration()
        val apiService = apiServiceProvider()
        scope.launch {
            try {
                val resp = apiService.getPlaylists()
                if (gen != currentSessionGeneration() || !sessionManager.isLoggedIn()) return@launch
                if (resp.isSuccessful) {
                    val remotePlaylists = resp.body().orEmpty()
                    _playlists.value = remotePlaylists
                    if (remotePlaylists.isNotEmpty()) {
                        syncCloudPlaylistsToLocal(remotePlaylists, apiService)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                e.printStackTrace()
            }
        }
    }

    private suspend fun syncCloudPlaylistsToLocal(
        remotePlaylists: List<PlaylistSummaryDto>,
        apiService: MusicApiService
    ) {
        val remoteDetails = supervisorScope {
            remotePlaylists.map { summary ->
                summary to async(Dispatchers.IO) {
                    runCatching { apiService.getPlaylist(summary.id) }.getOrNull()
                        ?.takeIf { it.isSuccessful }
                        ?.body()
                }
            }.map { (summary, deferred) -> summary to deferred.await() }
        }

        val baseUrl = sessionManager.getBaseUrl()
        withContext(Dispatchers.IO) {
            playlistSyncMutex.withLock {
                if (!sessionManager.isLoggedIn()) return@withLock
                val localList = db.localPlaylistDao().getAllPlaylists().first().toMutableList()
                for ((summary, detail) in remoteDetails) {
                    val cleanName = summary.name.trim().ifBlank { "Playlist" }
                    // Match strictly by explicit local->remote mapping so unlinked local playlists from another account are never mixed
                    val mappedLocalId = localToRemotePlaylistIds.entries.firstOrNull { it.value == summary.id }?.key
                    val matchedLocal = mappedLocalId?.let { id -> localList.firstOrNull { it.id == id } }
                    val localPlaylistId = matchedLocal?.id ?: run {
                        val created = LocalPlaylistEntity(name = cleanName)
                        val newId = db.localPlaylistDao().insertPlaylist(created)
                        localList.add(created.copy(id = newId))
                        sessionManager.addAccountOwnedPlaylistId(newId)
                        newId
                    }
                    localToRemotePlaylistIds[localPlaylistId] = summary.id
                    persistPlaylistMapping()

                    val remoteTracks = detail?.tracks.orEmpty()
                    if (remoteTracks.isEmpty()) continue
                    val existingIds = db.localPlaylistDao().getTracksForPlaylistSync(localPlaylistId)
                        .map { it.trackId }
                        .toMutableList()
                    val toInsert = remoteTracks.mapNotNull { remoteTrack ->
                        val track = TrackSourceResolver.buildAudioTrackFromCloud(
                            source = remoteTrack.source,
                            externalId = remoteTrack.externalId,
                            rawTrackId = remoteTrack.trackId,
                            title = remoteTrack.title,
                            artist = remoteTrack.artist,
                            artworkUrl = remoteTrack.artworkUrl,
                            rawAudioUrl = remoteTrack.audioUrl,
                            durationMs = remoteTrack.durationMs,
                            baseUrl = baseUrl
                        ) ?: return@mapNotNull null
                        if (existingIds.any { areTrackIdsEqual(it, track.id) }) {
                            return@mapNotNull null
                        }
                        existingIds.add(track.id)
                        LocalPlaylistTrackEntity(
                            playlistId = localPlaylistId,
                            trackId = track.id,
                            title = track.title,
                            artist = track.artist,
                            audioUrl = track.audioUrl,
                            artworkUrl = track.artworkUrl,
                            durationMs = track.durationMs,
                            isLocal = false
                        )
                    }
                    if (toInsert.isNotEmpty()) {
                        db.localPlaylistDao().insertTracks(toInsert)
                    }
                }
            }
        }
    }

    fun getPlaylistTracks(playlistId: Long): Flow<List<LocalPlaylistTrackEntity>> {
        return db.localPlaylistDao().getTracksForPlaylist(playlistId)
    }

    fun createLocalPlaylist(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            try {
                val localId = db.localPlaylistDao().insertPlaylist(LocalPlaylistEntity(name = trimmed))
                if (sessionManager.isLoggedIn()) {
                    sessionManager.addAccountOwnedPlaylistId(localId)
                    ensureRemotePlaylistId(localId, trimmed)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun deleteLocalPlaylist(playlistId: Long) {
        scope.launch {
            try {
                val playlistName = db.localPlaylistDao().getPlaylistById(playlistId)?.name
                db.localPlaylistDao().deletePlaylist(playlistId)
                db.localPlaylistDao().deleteTracksForPlaylist(playlistId)

                if (sessionManager.isLoggedIn()) {
                    syncPlaylistDeletionToBackend(playlistId, playlistName)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun addTrackToLocalPlaylist(playlistId: Long, track: AudioTrack) {
        addTracksToLocalPlaylist(playlistId, listOf(track))
    }

    fun addTracksToLocalPlaylist(playlistId: Long, tracks: List<AudioTrack>) {
        if (tracks.isEmpty()) return
        scope.launch {
            try {
                val entities = tracks.map { track ->
                    LocalPlaylistTrackEntity(
                        playlistId = playlistId,
                        trackId = track.id,
                        title = track.title,
                        artist = track.artist,
                        audioUrl = track.audioUrl,
                        artworkUrl = track.artworkUrl,
                        durationMs = track.durationMs,
                        isLocal = track.isLocal
                    )
                }
                db.localPlaylistDao().insertTracks(entities)

                if (sessionManager.isLoggedIn()) {
                    val playlistName = db.localPlaylistDao().getPlaylistById(playlistId)?.name
                    if (!playlistName.isNullOrBlank()) {
                        val remoteId = ensureRemotePlaylistId(playlistId, playlistName)
                        if (remoteId != null) {
                            syncTracksToRemotePlaylist(remoteId, tracks)
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun createLocalPlaylistWithTracks(name: String, tracks: List<AudioTrack>, onCreated: ((Long) -> Unit)? = null) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            try {
                val newPl = LocalPlaylistEntity(name = trimmed)
                val plId = db.localPlaylistDao().insertPlaylist(newPl)
                if (tracks.isNotEmpty()) {
                    val entities = tracks.map { track ->
                        LocalPlaylistTrackEntity(
                            playlistId = plId,
                            trackId = track.id,
                            title = track.title,
                            artist = track.artist,
                            audioUrl = track.audioUrl,
                            artworkUrl = track.artworkUrl,
                            durationMs = track.durationMs,
                            isLocal = track.isLocal
                        )
                    }
                    db.localPlaylistDao().insertTracks(entities)
                }
                onCreated?.invoke(plId)

                if (sessionManager.isLoggedIn()) {
                    sessionManager.addAccountOwnedPlaylistId(plId)
                    val remoteId = ensureRemotePlaylistId(plId, trimmed)
                    if (remoteId != null && tracks.isNotEmpty()) {
                        syncTracksToRemotePlaylist(remoteId, tracks)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun removeTrackFromLocalPlaylist(playlistId: Long, trackId: String, rowId: Long = 0L) {
        scope.launch {
            try {
                val playlistName = db.localPlaylistDao().getPlaylistById(playlistId)?.name
                if (rowId > 0L) {
                    db.localPlaylistDao().removeTrackById(rowId)
                } else {
                    db.localPlaylistDao().removeTrackFromPlaylist(playlistId, trackId)
                }

                if (sessionManager.isLoggedIn()) {
                    syncPlaylistTrackRemovalToBackend(playlistId, playlistName, trackId)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun createPlaylist(name: String) {
        createLocalPlaylist(name)
    }

    fun deletePlaylist(playlistId: Int) {
        scope.launch {
            try {
                val mappedLocalId = localToRemotePlaylistIds.entries.firstOrNull { it.value == playlistId }?.key
                if (mappedLocalId != null) {
                    localToRemotePlaylistIds.remove(mappedLocalId)
                    persistPlaylistMapping()
                    db.localPlaylistDao().deletePlaylist(mappedLocalId)
                    db.localPlaylistDao().deleteTracksForPlaylist(mappedLocalId)
                }
                val deleted = playlistSyncMutex.withLock {
                    if (!sessionManager.isLoggedIn()) return@withLock false
                    val resp = apiServiceProvider().deletePlaylist(playlistId)
                    resp.isSuccessful
                }
                if (deleted) {
                    loadPlaylists()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun addTrackToPlaylist(playlistId: Int, track: AudioTrack, source: String? = null) {
        scope.launch {
            try {
                val ref = TrackSourceResolver.resolveTrackRef(track, explicitSource = source) ?: return@launch
                val resp = apiServiceProvider().addTrackToPlaylist(
                    playlistId = playlistId,
                    request = AddTrackToPlaylistRequestDto(
                        source = ref.source,
                        externalId = ref.externalId,
                        title = ref.title,
                        artist = ref.artist,
                        artworkUrl = ref.artworkUrl,
                        durationMs = ref.durationMs
                    )
                )
                if (resp.isSuccessful) {
                    loadPlaylists()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: Int, trackId: Int) {
        scope.launch {
            try {
                val resp = apiServiceProvider().removeTrackFromPlaylist(playlistId, trackId)
                if (resp.isSuccessful) {
                    loadPlaylists()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun loadFavoriteTracks() {
        val gen = currentSessionGeneration()
        val apiService = apiServiceProvider()
        scope.launch {
            try {
                val resp = apiService.getFavoriteTracks()
                if (gen != currentSessionGeneration() || !sessionManager.isLoggedIn()) return@launch
                if (resp.isSuccessful) {
                    val remoteFavorites = resp.body().orEmpty()
                    _favoriteTracks.value = remoteFavorites
                    if (remoteFavorites.isNotEmpty()) {
                        syncCloudFavoritesToLocal(remoteFavorites)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                e.printStackTrace()
            }
        }
    }

    private suspend fun syncCloudFavoritesToLocal(remoteFavorites: List<FavoriteTrackDto>) {
        val baseUrl = sessionManager.getBaseUrl()
        withContext(Dispatchers.IO) {
            favoriteSyncMutex.withLock {
                if (!sessionManager.isLoggedIn()) return@withLock
                val existingIds = db.favoriteTrackDao().getAllFavorites().first()
                    .map { it.id }
                    .toMutableList()
                for (remoteFav in remoteFavorites) {
                    val track = TrackSourceResolver.buildAudioTrackFromCloud(
                        source = remoteFav.source,
                        externalId = remoteFav.externalId,
                        rawTrackId = remoteFav.trackId,
                        title = remoteFav.title,
                        artist = remoteFav.artist,
                        artworkUrl = remoteFav.artworkUrl,
                        rawAudioUrl = remoteFav.audioUrl,
                        durationMs = remoteFav.durationMs,
                        baseUrl = baseUrl
                    ) ?: continue
                    if (existingIds.any { areTrackIdsEqual(it, track.id) }) continue
                    existingIds.add(track.id)
                    db.favoriteTrackDao().insertFavorite(
                        FavoriteTrackEntity(
                            id = track.id,
                            title = track.title,
                            artist = track.artist,
                            audioUrl = track.audioUrl,
                            artworkUrl = track.artworkUrl,
                            durationMs = track.durationMs
                        )
                    )
                }
            }
        }
    }

    fun toggleLocalFavorite(track: AudioTrack) {
        scope.launch {
            val existingFavs = withContext(Dispatchers.IO) {
                db.favoriteTrackDao().getAllFavorites().first()
            }
            val matching = existingFavs.filter { areTrackIdsEqual(it.id, track.id) }
            if (matching.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    matching.forEach { db.favoriteTrackDao().deleteFavorite(it.id) }
                }
                syncFavoriteRemovalToBackend(track)
            } else {
                db.favoriteTrackDao().insertFavorite(
                    FavoriteTrackEntity(
                        id = track.id,
                        title = track.title,
                        artist = track.artist,
                        audioUrl = track.audioUrl,
                        artworkUrl = track.artworkUrl,
                        durationMs = track.durationMs
                    )
                )
                syncFavoriteAdditionToBackend(track)
            }
        }
    }

    fun addTrackToFavorites(track: AudioTrack, source: String? = null) {
        scope.launch {
            try {
                val ref = TrackSourceResolver.resolveTrackRef(track, explicitSource = source) ?: return@launch
                val resp = apiServiceProvider().addFavoriteTrack(
                    AddFavoriteTrackRequestDto(
                        source = ref.source,
                        externalId = ref.externalId,
                        title = ref.title,
                        artist = ref.artist,
                        artworkUrl = ref.artworkUrl,
                        durationMs = ref.durationMs
                    )
                )
                if (resp.isSuccessful) {
                    loadFavoriteTracks()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun removeFavoriteTrack(id: Int) {
        scope.launch {
            try {
                val resp = apiServiceProvider().removeFavoriteTrack(id)
                if (resp.isSuccessful) {
                    loadFavoriteTracks()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private suspend fun syncFavoriteAdditionToBackend(track: AudioTrack) {
        if (!sessionManager.isLoggedIn()) return
        val ref = TrackSourceResolver.resolveTrackRef(track) ?: return
        val apiService = apiServiceProvider()
        favoriteSyncMutex.withLock {
            if (!sessionManager.isLoggedIn()) return@withLock
            try {
                val resp = apiService.addFavoriteTrack(
                    AddFavoriteTrackRequestDto(
                        source = ref.source,
                        externalId = ref.externalId,
                        title = ref.title,
                        artist = ref.artist,
                        artworkUrl = ref.artworkUrl,
                        durationMs = ref.durationMs
                    )
                )
                if (resp.isSuccessful || resp.code() == 409) {
                    val listResp = apiService.getFavoriteTracks()
                    if (listResp.isSuccessful) {
                        _favoriteTracks.value = listResp.body().orEmpty()
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w("LibrarySyncManager", "Favorite cloud add sync skipped: ${e.message}")
            }
        }
    }

    private suspend fun syncFavoriteRemovalToBackend(track: AudioTrack) {
        if (!sessionManager.isLoggedIn()) return
        val ref = TrackSourceResolver.resolveTrackRef(track) ?: return
        val apiService = apiServiceProvider()
        favoriteSyncMutex.withLock {
            if (!sessionManager.isLoggedIn()) return@withLock
            try {
                var currentRemote = _favoriteTracks.value
                if (currentRemote.isEmpty() || currentRemote.none {
                        it.source.equals(ref.source, ignoreCase = true) && it.externalId == ref.externalId
                    }) {
                    val listResp = apiService.getFavoriteTracks()
                    if (listResp.isSuccessful) {
                        currentRemote = listResp.body().orEmpty()
                        _favoriteTracks.value = currentRemote
                    }
                }
                val remoteMatch = currentRemote.firstOrNull {
                    it.source.equals(ref.source, ignoreCase = true) && it.externalId == ref.externalId
                } ?: return@withLock
                val delResp = apiService.removeFavoriteTrack(remoteMatch.id)
                if (delResp.isSuccessful) {
                    val refreshed = apiService.getFavoriteTracks()
                    if (refreshed.isSuccessful) {
                        _favoriteTracks.value = refreshed.body().orEmpty()
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w("LibrarySyncManager", "Favorite cloud remove sync skipped: ${e.message}")
            }
        }
    }

    private suspend fun ensureRemotePlaylistId(localPlaylistId: Long?, playlistName: String): Int? =
        playlistSyncMutex.withLock {
            val cleanName = playlistName.trim()
            if (cleanName.isEmpty()) return@withLock null
            if (localPlaylistId != null) {
                localToRemotePlaylistIds[localPlaylistId]?.let { cachedId ->
                    return@withLock cachedId
                }
                // Never hijack an existing remote playlist by name for an unlinked local playlist.
                if (localPlaylistId !in sessionManager.getAccountOwnedPlaylistIds()) {
                    return@withLock null
                }
            }

            val apiService = apiServiceProvider()
            val createResp = runCatching {
                apiService.createPlaylist(CreatePlaylistRequestDto(name = cleanName.take(200)))
            }.getOrNull()
            if (createResp?.isSuccessful == true) {
                val created = createResp.body()
                if (created != null) {
                    if (localPlaylistId != null) {
                        localToRemotePlaylistIds[localPlaylistId] = created.id
                        sessionManager.addAccountOwnedPlaylistId(localPlaylistId)
                        persistPlaylistMapping()
                    }
                    runCatching { apiService.getPlaylists() }.getOrNull()?.let { refreshResp ->
                        if (refreshResp.isSuccessful) {
                            _playlists.value = refreshResp.body().orEmpty()
                        }
                    }
                    return@withLock created.id
                }
            }
            null
        }

    private suspend fun syncTracksToRemotePlaylist(remotePlaylistId: Int, tracks: List<AudioTrack>) {
        val apiService = apiServiceProvider()
        playlistSyncMutex.withLock {
            if (!sessionManager.isLoggedIn()) return@withLock
            var syncedAny = false
            for (track in tracks) {
                val ref = TrackSourceResolver.resolveTrackRef(track) ?: continue
                try {
                    val resp = apiService.addTrackToPlaylist(
                        playlistId = remotePlaylistId,
                        request = AddTrackToPlaylistRequestDto(
                            source = ref.source,
                            externalId = ref.externalId,
                            title = ref.title,
                            artist = ref.artist,
                            artworkUrl = ref.artworkUrl,
                            durationMs = ref.durationMs
                        )
                    )
                    if (resp.isSuccessful || resp.code() == 409) {
                        syncedAny = true
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("LibrarySyncManager", "Playlist track sync skipped: ${e.message}")
                }
            }
            if (syncedAny) {
                runCatching { apiService.getPlaylists() }.getOrNull()?.let { refreshResp ->
                    if (refreshResp.isSuccessful) {
                        _playlists.value = refreshResp.body().orEmpty()
                    }
                }
            }
        }
    }

    private suspend fun syncPlaylistTrackRemovalToBackend(
        localPlaylistId: Long,
        @Suppress("UNUSED_PARAMETER") playlistName: String?,
        trackId: String
    ) {
        val (source, externalId) = TrackSourceResolver.resolveFromId(trackId) ?: return
        val apiService = apiServiceProvider()
        playlistSyncMutex.withLock {
            if (!sessionManager.isLoggedIn()) return@withLock
            // Strictly require explicit local->remote playlist linkage; never delete tracks by name match.
            val targetPlaylistId = localToRemotePlaylistIds[localPlaylistId] ?: return@withLock
            try {
                val detailResp = apiService.getPlaylist(targetPlaylistId)
                val remoteTrack = detailResp.body()?.tracks?.firstOrNull {
                    it.source.equals(source, ignoreCase = true) && it.externalId == externalId
                } ?: return@withLock
                val delResp = apiService.removeTrackFromPlaylist(targetPlaylistId, remoteTrack.id)
                if (delResp.isSuccessful) {
                    runCatching { apiService.getPlaylists() }.getOrNull()?.let { refreshResp ->
                        if (refreshResp.isSuccessful) _playlists.value = refreshResp.body().orEmpty()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LibrarySyncManager", "Playlist track removal sync skipped: ${e.message}")
            }
        }
    }

    private suspend fun syncPlaylistDeletionToBackend(
        localPlaylistId: Long,
        @Suppress("UNUSED_PARAMETER") playlistName: String?
    ) {
        val apiService = apiServiceProvider()
        playlistSyncMutex.withLock {
            if (!sessionManager.isLoggedIn()) return@withLock
            // Only delete a remote playlist explicitly linked to this local playlist ID.
            val targetId = localToRemotePlaylistIds.remove(localPlaylistId) ?: return@withLock
            persistPlaylistMapping()
            try {
                val delResp = apiService.deletePlaylist(targetId)
                if (delResp.isSuccessful) {
                    runCatching { apiService.getPlaylists() }.getOrNull()?.let { refreshResp ->
                        if (refreshResp.isSuccessful) _playlists.value = refreshResp.body().orEmpty()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LibrarySyncManager", "Playlist delete sync skipped: ${e.message}")
            }
        }
    }
}
