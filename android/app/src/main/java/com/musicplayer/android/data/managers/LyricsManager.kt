package com.musicplayer.android.data.managers

import android.app.Application
import android.util.Log
import com.musicplayer.android.core.lyrics.AndroidAudioEnvelopeReader
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.lyrics.LrcParser
import com.musicplayer.android.core.lyrics.LyricsAlignmentEngine
import com.musicplayer.android.core.lyrics.LyricsCandidate
import com.musicplayer.android.core.lyrics.LyricsFetchResult
import com.musicplayer.android.core.lyrics.LyricsLine
import com.musicplayer.android.core.lyrics.LyricsService
import com.musicplayer.android.core.lyrics.LyricsSource
import com.musicplayer.android.core.lyrics.LyricsUiState
import com.musicplayer.android.core.audio.PlaybackState
import com.musicplayer.android.core.audio.areTrackIdsEqual
import com.musicplayer.android.core.network.NetworkClient
import com.musicplayer.android.core.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Coordinates synchronized lyrics fetching, caching, custom LRC import,
 * manual offset persistence, duration re-resolution, and audio-envelope calibration.
 */
class LyricsManager(
    private val application: Application,
    private val scope: CoroutineScope,
    private val playbackState: StateFlow<PlaybackState>,
    private val sessionManager: SessionManager,
    private val onSeekTo: (Long) -> Unit
) {
    private val lyricsService: LyricsService by lazy {
        LyricsService(
            httpClient = NetworkClient.getExternalOkHttpClient(application),
            cacheRootDir = application.filesDir,
            context = application
        )
    }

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
    private var lyricsCalibrationJob: Job? = null
    private var isLyricsPanelVisible: Boolean = false

    private data class PendingLyricsCalibration(
        val track: AudioTrack,
        val result: LyricsFetchResult.Found,
        val durationMs: Long
    )

    private var pendingCalibrationData: PendingLyricsCalibration? = null

    private data class ActiveLyricsContext(
        val trackId: String,
        val baseSyncedLines: List<LyricsLine>,
        val plainLyrics: String?,
        val source: LyricsSource,
        val isInstrumental: Boolean,
        val autoOffsetMs: Long = 0L,
        val tempoScale: Double = 1.0,
        val isAudioCalibrated: Boolean = false
    )

    private var activeLyricsContext: ActiveLyricsContext? = null

    // MUST keep exact SharedPreferences name "lyrics_sync_offsets" and trackId keys.
    private val lyricsSyncPrefs by lazy {
        application.getSharedPreferences("lyrics_sync_offsets", Application.MODE_PRIVATE)
    }

    fun startObservingCurrentTrack() {
        scope.launch {
            playbackState
                .map { it.currentTrack }
                .distinctUntilChanged { old, new -> old?.id == new?.id }
                .collect { track ->
                    if (track == null) {
                        lyricsJob?.cancel()
                        activeLyricsContext = null
                        _lyricsState.value = LyricsUiState.Idle
                    } else {
                        loadLyricsForTrack(track, forceRefresh = false)
                    }
                }
        }
    }

    fun loadLyricsForCurrentTrack(forceRefresh: Boolean = false) {
        val track = playbackState.value.currentTrack ?: return
        loadLyricsForTrack(track, forceRefresh)
    }

    fun seekToLyricLine(line: LyricsLine) {
        onSeekTo(line.timestampMs)
    }

    fun hasSeenLyricsHint(): Boolean = sessionManager.hasSeenLyricsHint()

    fun markLyricsHintSeen() {
        sessionManager.markLyricsHintSeen()
    }

    fun adjustLyricsSyncOffset(deltaMs: Long) {
        val ctx = activeLyricsContext ?: return
        val currentUserOffset = lyricsSyncPrefs.getLong(ctx.trackId, 0L)
        val newUserOffset = (currentUserOffset + deltaMs).coerceIn(-30_000L, 30_000L)
        lyricsSyncPrefs.edit().putLong(ctx.trackId, newUserOffset).apply()
        emitReadyLyricsState(ctx, newUserOffset)
    }

    fun setLyricsViewVisible(visible: Boolean) {
        isLyricsPanelVisible = visible
        if (visible) {
            triggerPendingLyricsCalibrationIfNeeded()
        }
    }

    private fun triggerPendingLyricsCalibrationIfNeeded() {
        if (!isLyricsPanelVisible) return
        val pending = pendingCalibrationData ?: return
        if (!areTrackIdsEqual(playbackState.value.currentTrack?.id, pending.track.id)) return
        if (activeLyricsContext?.isAudioCalibrated == true &&
            areTrackIdsEqual(activeLyricsContext?.trackId, pending.track.id)
        ) {
            return
        }
        lyricsCalibrationJob?.cancel()
        lyricsCalibrationJob = scope.launch {
            calibrateLyricsAgainstAudio(pending.track, pending.result, pending.durationMs)
        }
    }

    fun resetLyricsSyncOffset() {
        val ctx = activeLyricsContext ?: return
        lyricsSyncPrefs.edit().remove(ctx.trackId).apply()
        val resetCtx = ctx.copy(autoOffsetMs = 0L)
        activeLyricsContext = resetCtx
        emitReadyLyricsState(resetCtx, 0L)
    }

    private fun emitReadyLyricsState(ctx: ActiveLyricsContext, userOffsetMs: Long) {
        val totalOffsetMs = ctx.autoOffsetMs + userOffsetMs
        val transformed = LrcParser.transformLines(
            lines = ctx.baseSyncedLines,
            tempoScale = ctx.tempoScale,
            offsetMs = totalOffsetMs
        )
        _lyricsState.value = LyricsUiState.Ready(
            trackId = ctx.trackId,
            syncedLines = transformed,
            plainLyrics = ctx.plainLyrics,
            source = ctx.source,
            isInstrumental = ctx.isInstrumental,
            syncOffsetMs = totalOffsetMs,
            tempoScale = ctx.tempoScale,
            isAudioCalibrated = ctx.isAudioCalibrated
        )
    }

    fun importLyricsForCurrentTrack(lrcContent: String) {
        val track = playbackState.value.currentTrack ?: return
        val liveDur = playbackState.value.durationMs.takeIf { it > 0L } ?: track.durationMs
        val effectiveTrack = if (liveDur > 0L && liveDur != track.durationMs) track.copy(durationMs = liveDur) else track
        lyricsJob?.cancel()
        lyricsCalibrationJob?.cancel()
        pendingCalibrationData = null
        lyricsJob = scope.launch {
            activeLyricsContext = null
            _lyricsState.value = LyricsUiState.Loading(effectiveTrack.id)
            when (val result = lyricsService.saveCustomLrc(effectiveTrack, lrcContent)) {
                is LyricsFetchResult.Found -> {
                    val ctx = ActiveLyricsContext(
                        trackId = effectiveTrack.id,
                        baseSyncedLines = result.syncedLines,
                        plainLyrics = result.plainLyrics,
                        source = result.source,
                        isInstrumental = result.isInstrumental
                    )
                    activeLyricsContext = ctx
                    emitReadyLyricsState(ctx, lyricsSyncPrefs.getLong(effectiveTrack.id, 0L))
                }
                LyricsFetchResult.NotFound -> _lyricsState.value = LyricsUiState.NotFound(effectiveTrack.id)
                is LyricsFetchResult.Error -> _lyricsState.value = LyricsUiState.Error(effectiveTrack.id, result.message)
            }
        }
    }

    private fun loadLyricsForTrack(track: AudioTrack, forceRefresh: Boolean) {
        lyricsJob?.cancel()
        lyricsCalibrationJob?.cancel()
        pendingCalibrationData = null
        if (track.isLiveStream) {
            activeLyricsContext = null
            _lyricsState.value = LyricsUiState.NotFound(track.id)
            return
        }
        lyricsJob = scope.launch {
            activeLyricsContext = null
            _lyricsState.value = LyricsUiState.Loading(track.id)

            fun currentPlayerDurationMs(): Long {
                val state = playbackState.value
                return if (areTrackIdsEqual(state.currentTrack?.id, track.id) && state.durationMs > 0L) {
                    state.durationMs
                } else 0L
            }

            var usedDurationMs = when {
                currentPlayerDurationMs() > 0L -> currentPlayerDurationMs()
                track.durationMs > 0L -> track.durationMs
                else -> withTimeoutOrNull(500L) {
                    playbackState.first { state ->
                        areTrackIdsEqual(state.currentTrack?.id, track.id) && state.durationMs > 0L
                    }.durationMs
                } ?: 0L
            }

            suspend fun attemptFetch(durationMs: Long): LyricsFetchResult {
                val effectiveTrack = if (durationMs > 0L && durationMs != track.durationMs) {
                    track.copy(durationMs = durationMs)
                } else {
                    track
                }
                return lyricsService.fetchLyrics(effectiveTrack, forceRefresh = forceRefresh)
            }

            var result = attemptFetch(usedDurationMs)

            // If duration was unavailable during initial lookup and lookup missed, wait once for ExoPlayer duration
            if (result == LyricsFetchResult.NotFound && usedDurationMs <= 0L) {
                val lateState = withTimeoutOrNull(4_000L) {
                    playbackState.first { state ->
                        !areTrackIdsEqual(state.currentTrack?.id, track.id) || state.durationMs > 0L
                    }
                }
                if (lateState != null && areTrackIdsEqual(lateState.currentTrack?.id, track.id) && lateState.durationMs > 0L) {
                    usedDurationMs = lateState.durationMs
                    result = attemptFetch(usedDurationMs)
                }
            }

            when (result) {
                is LyricsFetchResult.Found -> {
                    val userOffset = lyricsSyncPrefs.getLong(track.id, 0L)
                    val initialTempoScale = computeInitialTempoScale(result, usedDurationMs)
                    val initialCtx = ActiveLyricsContext(
                        trackId = track.id,
                        baseSyncedLines = result.syncedLines,
                        plainLyrics = result.plainLyrics,
                        source = result.source,
                        isInstrumental = result.isInstrumental,
                        autoOffsetMs = 0L,
                        tempoScale = initialTempoScale,
                        isAudioCalibrated = false
                    )
                    activeLyricsContext = initialCtx
                    emitReadyLyricsState(initialCtx, userOffset)

                    if (result.syncedLines.isNotEmpty() && !track.isLiveStream && !result.isInstrumental) {
                        pendingCalibrationData = PendingLyricsCalibration(track, result, usedDurationMs)
                        triggerPendingLyricsCalibrationIfNeeded()
                    }
                }
                LyricsFetchResult.NotFound -> _lyricsState.value = LyricsUiState.NotFound(track.id)
                is LyricsFetchResult.Error -> _lyricsState.value = LyricsUiState.Error(track.id, result.message)
            }

            // Re-resolve if ExoPlayer subsequently resolves or changes duration by > 3.5s
            // (e.g., SoundCloud DRM fallback to YouTube or late stream metadata).
            playbackState
                .filter { state -> areTrackIdsEqual(state.currentTrack?.id, track.id) && state.durationMs > 0L }
                .map { it.durationMs }
                .distinctUntilChanged()
                .collect { liveDurMs ->
                    val significantChange = (usedDurationMs <= 0L) ||
                        (kotlin.math.abs(liveDurMs - usedDurationMs) > 3_500L)
                    if (!significantChange) return@collect

                    usedDurationMs = liveDurMs
                    lyricsCalibrationJob?.cancel()
                    pendingCalibrationData = null
                    val updatedResult = attemptFetch(liveDurMs)
                    if (updatedResult is LyricsFetchResult.Found) {
                        val userOffset = lyricsSyncPrefs.getLong(track.id, 0L)
                        val initialScale = computeInitialTempoScale(updatedResult, liveDurMs)
                        val updatedCtx = ActiveLyricsContext(
                            trackId = track.id,
                            baseSyncedLines = updatedResult.syncedLines,
                            plainLyrics = updatedResult.plainLyrics,
                            source = updatedResult.source,
                            isInstrumental = updatedResult.isInstrumental,
                            autoOffsetMs = 0L,
                            tempoScale = initialScale,
                            isAudioCalibrated = false
                        )
                        activeLyricsContext = updatedCtx
                        emitReadyLyricsState(updatedCtx, userOffset)

                        if (updatedResult.syncedLines.isNotEmpty() && !track.isLiveStream && !updatedResult.isInstrumental) {
                            pendingCalibrationData = PendingLyricsCalibration(track, updatedResult, liveDurMs)
                            triggerPendingLyricsCalibrationIfNeeded()
                        }
                    }
                }
        }
    }

    private fun computeInitialTempoScale(result: LyricsFetchResult.Found, durationMs: Long): Double {
        if (!result.isTempoModified || durationMs <= 0L) return 1.0
        val candDur = result.candidateDurationSec ?: return 1.0
        if (candDur <= 10.0) return 1.0
        val ratio = (durationMs / 1000.0) / candDur
        return if (ratio in 0.72..1.35 && kotlin.math.abs(ratio - 1.0) > 0.02) ratio else 1.0
    }

    private suspend fun calibrateLyricsAgainstAudio(
        track: AudioTrack,
        result: LyricsFetchResult.Found,
        knownDurationMs: Long
    ) {
        val currentDur = playbackState.value.let { st ->
            if (areTrackIdsEqual(st.currentTrack?.id, track.id) && st.durationMs > 0L) st.durationMs else knownDurationMs
        }
        val effectiveTrack = if (currentDur > 0L) track.copy(durationMs = currentDur) else track
        val envelope = AndroidAudioEnvelopeReader.readVocalEnvelope(
            context = application,
            track = effectiveTrack,
            backendBaseUrl = sessionManager.getBaseUrl()
        ) ?: return

        val stepMs = LyricsAlignmentEngine.FINE_STEP_MS
        val actualDurMs = playbackState.value.let { st ->
            if (areTrackIdsEqual(st.currentTrack?.id, track.id) && st.durationMs > 0L) st.durationMs else knownDurationMs
        }.takeIf { it > 0L } ?: (envelope.size * stepMs)

        val candidates = if (result.alternateCandidates.isNotEmpty()) {
            result.alternateCandidates
        } else {
            listOf(
                LyricsCandidate(
                    id = -1L,
                    syncedLines = result.syncedLines,
                    plainLyrics = result.plainLyrics,
                    source = result.source,
                    durationSec = result.candidateDurationSec,
                    isInstrumental = result.isInstrumental
                )
            )
        }

        val (chosen, align, refinedBaseLines) = withContext(Dispatchers.Default) {
            var bestCandidate = candidates.first()
            if (candidates.size > 1) {
                var bestCandScore = Double.NEGATIVE_INFINITY
                candidates.forEachIndexed { idx, cand ->
                    val baseBonus = if (idx == 0) 0.03 else 0.0
                    val s = LyricsAlignmentEngine.scoreCandidateMatch(
                        lines = cand.syncedLines,
                        envelope = envelope,
                        actualDurationMs = actualDurMs,
                        candidateDurationSec = cand.durationSec ?: result.candidateDurationSec,
                        isTempoModified = result.isTempoModified,
                        stepMs = stepMs
                    ) + baseBonus
                    if (s > bestCandScore) {
                        bestCandScore = s
                        bestCandidate = cand
                    }
                }
            }

            val computedAlign = LyricsAlignmentEngine.align(
                lines = bestCandidate.syncedLines,
                envelope = envelope,
                actualDurationMs = actualDurMs,
                candidateDurationSec = bestCandidate.durationSec ?: result.candidateDurationSec,
                isTempoModified = result.isTempoModified,
                stepMs = stepMs
            )
            val computedRefined = LyricsAlignmentEngine.refineLineEndings(
                lines = bestCandidate.syncedLines,
                envelope = envelope,
                tempoScale = computedAlign.tempoScale,
                offsetMs = computedAlign.offsetMs,
                stepMs = stepMs
            )
            Triple(bestCandidate, computedAlign, computedRefined)
        }

        Log.d(
            "LyricsManager",
            "Lyrics calibrated for ${track.id}: offset=${align.offsetMs}ms scale=${align.tempoScale} z=${align.zeroCorr} b=${align.bestCorr} bins=${envelope.size}"
        )

        if (areTrackIdsEqual(pendingCalibrationData?.track?.id, track.id)) {
            pendingCalibrationData = null
        }

        val ctx = ActiveLyricsContext(
            trackId = track.id,
            baseSyncedLines = refinedBaseLines,
            plainLyrics = chosen.plainLyrics ?: result.plainLyrics,
            source = chosen.source,
            isInstrumental = chosen.isInstrumental,
            autoOffsetMs = align.offsetMs,
            tempoScale = align.tempoScale,
            isAudioCalibrated = true
        )
        if (areTrackIdsEqual(playbackState.value.currentTrack?.id, track.id)) {
            activeLyricsContext = ctx
            emitReadyLyricsState(ctx, lyricsSyncPrefs.getLong(track.id, 0L))
        }
    }
}
