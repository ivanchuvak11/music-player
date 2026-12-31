package com.musicplayer.android.data.managers

import android.app.Application
import com.musicplayer.android.core.lyrics.LocalLyrics
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.lyrics.LrcParser
import com.musicplayer.android.core.lyrics.LyricsFetchResult
import com.musicplayer.android.core.lyrics.LyricsLine
import com.musicplayer.android.core.lyrics.LyricsService
import com.musicplayer.android.core.lyrics.LyricsUiState
import com.musicplayer.android.core.audio.PlaybackState
import com.musicplayer.android.core.network.NetworkClient
import com.musicplayer.android.core.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import com.musicplayer.android.core.lyrics.LyricsPlayback
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Coordinates synchronized lyrics fetching, caching, custom LRC import,
 * manual offsets and duration changes.
 */
class LyricsManager internal constructor(
    private val scope: CoroutineScope,
    private val playbackState: StateFlow<PlaybackState>,
    private val onSeekTo: (Long) -> Unit,
    service: () -> LyricsService,
    private val sessionManager: SessionManager? = null,
    preferences: () -> android.content.SharedPreferences? = { null }
) {
    constructor(application: Application, scope: CoroutineScope, playbackState: StateFlow<PlaybackState>,
                sessionManager: SessionManager, onSeekTo: (Long) -> Unit) :
        this(scope, playbackState, onSeekTo, {
            LyricsService(NetworkClient.getExternalOkHttpClient(application),application.filesDir,context = application)
        },sessionManager,{ application.getSharedPreferences("lyrics_sync_offsets", Application.MODE_PRIVATE) })

    private val lyricsService by lazy(service)
    private val preferences by lazy(preferences)

    private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
    val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

    val activeLyricLineIndex: StateFlow<Int> = combine(
        _lyricsState,
        playbackState.map { it.currentPositionMs }.distinctUntilChanged()
    ) { state, positionMs ->
        if (state is LyricsUiState.Ready && state.syncedLines.isNotEmpty()) {
            LrcParser.findActiveLineIndex(state.syncedLines, positionMs)
        } else {
            -1
        }
    }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Lazily, -1)

    private var lyricsJob: Job? = null
    private var saveJob: Job? = null
    private var active: Pair<AudioTrack, LyricsFetchResult.Found>? = null

    private fun effective(state: PlaybackState): AudioTrack? = state.currentTrack?.let { track ->
        val resolved = LyricsPlayback.recording(track)
        if (state.durationMs > 0 && state.durationMs != resolved.durationMs) resolved.copy(durationMs = state.durationMs)
        else resolved
    }

    private fun same(a: AudioTrack?, b: AudioTrack?): Boolean {
        if (a == null || b == null) return a == b
        return a.id == b.id && a.title == b.title && a.artist == b.artist && a.isLocal == b.isLocal &&
            (!a.isLocal || a.audioUrl == b.audioUrl) && a.isLiveStream == b.isLiveStream &&
            LocalLyrics.compatible(a.durationMs,b.durationMs)
    }

    fun startObservingCurrentTrack() {
        scope.launch {
            combine(playbackState,LyricsPlayback.replacements) { state,_ -> effective(state) }
                .distinctUntilChanged { a,b -> same(a,b) && ((a?.durationMs ?: 0)>0) == ((b?.durationMs ?: 0)>0) }
                .collect { track ->
                    load(track)
                }
        }
    }

    fun loadLyricsForCurrentTrack(forceRefresh: Boolean = false) = load(effective(playbackState.value),forceRefresh)

    fun importLyricsForCurrentTrack(lrcContent: String, expected: PlaybackState, expectedKey: String): Boolean {
        val track = effective(playbackState.value) ?: return false
        if (!same(track,effective(expected)) || LocalLyrics.key(track) != expectedKey ||
            LocalLyrics.parse(track,lrcContent) !is LyricsFetchResult.Found) return false
        val previous = saveJob
        // A committed import belongs to its captured recording. Switching only cancels the reader.
        val save = scope.async {
            previous?.join()
            try {
                lyricsService.saveCustomLrc(track,lrcContent)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                LyricsFetchResult.Error("Не вдалося зберегти текст")
            }
        }
        saveJob = save
        load(track,imported = save)
        return true
    }

    fun confirmLyrics(expected: LyricsUiState.Ready) {
        val track = effective(playbackState.value) ?: return
        if (!same(track,active?.first) || !canApproveLyrics(expected,_lyricsState.value,LocalLyrics.key(track))) return
        // Re-read the exact preview, including a possibly replaced sibling file. Never save on approval.
        load(track, approval = expected)
    }

    fun hasSeenLyricsHint() = sessionManager?.hasSeenLyricsHint() == true
    fun markLyricsHintSeen() = sessionManager?.markLyricsHintSeen()
    fun setLyricsViewVisible(visible: Boolean) {
        if (visible && lyricsJob?.isActive != true) loadLyricsForCurrentTrack()
    }

    private fun load(track: AudioTrack?, refresh: Boolean = false, imported: Deferred<LyricsFetchResult>? = null,
                     approval: LyricsUiState.Ready? = null) {
        lyricsJob?.cancel()
        active = null
        if (track == null) {
            _lyricsState.value = LyricsUiState.Idle
            return
        }
        val pending = saveJob
        val displayed = playbackState.value.currentTrack ?: return
        val uiId = displayed.id
        _lyricsState.value = LyricsUiState.Loading(uiId)
        lyricsJob = scope.launch {
            val result = try {
                pending?.join()
                imported?.await() ?: lyricsService.fetchLyrics(track,refresh,displayed.durationMs)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                LyricsFetchResult.Error("Не вдалося прочитати текст")
            }
            if (!same(effective(playbackState.value),track) || !isActive) return@launch
            when (result) {
                is LyricsFetchResult.Found -> {
                    active = track to result
                    val key = LocalLyrics.key(track)
                    val offset = preferences?.let { prefs -> prefs.getLong(key,prefs.getLong(LocalLyrics.legacyKey(track),
                        prefs.getLong(LocalLyrics.legacyKey(track.copy(durationMs=0)),0L))) } ?: 0L
                    show(track,result,offset,matchesApproval(approval,key,result))
                }
                LyricsFetchResult.NotFound -> _lyricsState.value = if (imported == null) LyricsUiState.NotFound(uiId)
                    else LyricsUiState.Error(uiId, "Перевірте назву, виконавця й часові мітки")
                is LyricsFetchResult.Error -> _lyricsState.value = LyricsUiState.Error(uiId, result.message)
            }
        }
    }

    private fun show(track: AudioTrack, result: LyricsFetchResult.Found, offset: Long, verified: Boolean) {
        val lines = if (!verified) emptyList() else LrcParser.transformLines(result.syncedLines,1.0,offset)
        _lyricsState.value = LyricsUiState.Ready(playbackState.value.currentTrack?.id ?: return,
            lines,result.plainLyrics ?: if (!verified) result.syncedLines.joinToString("\n") { it.text } else null,
            result.source,result.isInstrumental,syncOffsetMs = offset,originalText = result.originalText,
            verified = verified,recordingKey = LocalLyrics.key(track))
    }

    fun seekToLyricLine(line: LyricsLine) {
        val state = _lyricsState.value as? LyricsUiState.Ready ?: return
        if (same(active?.first,effective(playbackState.value)) && state.syncedLines.any { it === line }) onSeekTo(line.timestampMs)
    }

    fun adjustLyricsSyncOffset(deltaMs: Long) = updateOffset(deltaMs)
    fun resetLyricsSyncOffset() = updateOffset(null)
    private fun updateOffset(delta: Long?) {
        val (track, result) = active ?: return
        if (!same(effective(playbackState.value),track) || (_lyricsState.value as? LyricsUiState.Ready)?.verified != true || result.syncedLines.isEmpty()) return
        val key = LocalLyrics.key(track)
        val current = (_lyricsState.value as? LyricsUiState.Ready)?.syncOffsetMs ?: return
        val offset = if (delta == null) 0L else (current + delta).coerceIn(-30000L,30000L)
        preferences?.edit()?.putLong(key,offset)?.apply()
        show(track,result,offset,verified = true)
    }
}

internal fun canApproveLyrics(expected: LyricsUiState.Ready, current: LyricsUiState, key: String) =
    expected === current && !expected.verified && key == expected.recordingKey && !expected.originalText.isNullOrBlank()

internal fun matchesApproval(approval: LyricsUiState.Ready?, key: String, result: LyricsFetchResult.Found) =
    approval != null && approval.recordingKey == key && !approval.originalText.isNullOrBlank() &&
        approval.originalText == result.originalText && approval.source == result.source
