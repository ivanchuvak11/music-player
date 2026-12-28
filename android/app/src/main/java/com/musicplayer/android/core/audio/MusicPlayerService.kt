package com.musicplayer.android.core.audio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import com.musicplayer.android.core.download.TrackDownloadManager
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.musicplayer.android.MainActivity
import com.musicplayer.android.R
import com.musicplayer.android.core.database.AppDatabase
import com.musicplayer.android.core.network.NetworkClient
import com.musicplayer.android.core.session.SessionManager
import com.musicplayer.android.ui.widget.MusicWidgetProvider
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.musicplayer.android.core.online.ExternalPlaylistService
import com.musicplayer.android.core.online.YouTubeExtractorService

/**
 * Checks whether a Media3 PlaybackException was caused by an expired CDN URL (HTTP 403/410).
 */
@OptIn(UnstableApi::class)
internal fun isExpiredStreamPlaybackError(error: PlaybackException): Boolean {
    var cause: Throwable? = error
    var depth = 0
    while (cause != null && depth < 12) {
        if (cause is HttpDataSource.InvalidResponseCodeException &&
            (cause.responseCode == 403 || cause.responseCode == 410)
        ) {
            return true
        }
        cause = cause.cause
        depth++
    }
    return error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS &&
        (error.message?.contains("403") == true || error.message?.contains("410") == true)
}

/**
 * Tracks whether playback was paused specifically by a Bluetooth disconnect event
 * so reconnecting a headset never unexpectedly resumes music that the user paused manually.
 */
internal class BluetoothAutoResumeGuard {
    @Volatile
    private var pausedByBluetoothDisconnect: Boolean = false

    fun onBluetoothDisconnected(wasPlaying: Boolean) {
        if (wasPlaying) {
            pausedByBluetoothDisconnect = true
        }
    }

    fun onPlaybackStarted() {
        pausedByBluetoothDisconnect = false
    }

    fun onManualPause() {
        pausedByBluetoothDisconnect = false
    }

    fun consumeAutoResumeAllowed(btAutoResumeEnabled: Boolean): Boolean {
        val allowed = btAutoResumeEnabled && pausedByBluetoothDisconnect
        pausedByBluetoothDisconnect = false
        return allowed
    }
}

/**
 * Background MediaSessionService managing ExoPlayer lifecycle, caching, audio focus, WakeLock,
 * widget cold-start playback, and system audio session.
 */
class MusicPlayerService : MediaSessionService() {

    companion object {
        const val ACTION_WIDGET_PLAY_PAUSE = "com.musicplayer.personal.service.WIDGET_PLAY_PAUSE"
        const val ACTION_WIDGET_NEXT = "com.musicplayer.personal.service.WIDGET_NEXT"
        const val ACTION_WIDGET_PREV = "com.musicplayer.personal.service.WIDGET_PREV"
        const val ACTION_WIDGET_SHUFFLE = "com.musicplayer.personal.service.WIDGET_SHUFFLE"
        const val ACTION_WIDGET_REPEAT = "com.musicplayer.personal.service.WIDGET_REPEAT"
        internal const val EXTRA_INTERNAL_TOKEN = "com.musicplayer.personal.extra.INTERNAL_TOKEN"
        internal val internalActionToken: String = java.util.UUID.randomUUID().toString()
        private const val WIDGET_BOOTSTRAP_CHANNEL_ID = "music_widget_control"
        private const val WIDGET_BOOTSTRAP_NOTIF_ID = 4099
        private const val STREAM_PROBE_CACHE_TTL_MS = 20_000L
        @Volatile var activeInstance: MusicPlayerService? = null
        @Volatile var isUiAutoplayObserverActive: Boolean = false

        private val inFlightFallbackIds = ConcurrentHashMap.newKeySet<String>()
        private val streamProbeCache = ConcurrentHashMap<String, Pair<StreamProbeResult, Long>>()

        internal class HlsUpgradeRequiredException(val streamUrl: String) :
            java.io.IOException("HLS stream detected; upgrade MediaSource required")

        internal fun isAuthorizedWidgetIntent(intent: Intent?): Boolean {
            return intent?.getStringExtra(EXTRA_INTERNAL_TOKEN) == internalActionToken
        }

        internal fun getCachedProbeResult(
            url: String,
            nowMs: Long = System.currentTimeMillis()
        ): StreamProbeResult? {
            val entry = streamProbeCache[url] ?: return null
            return if (nowMs - entry.second in 0L until STREAM_PROBE_CACHE_TTL_MS) {
                entry.first
            } else {
                streamProbeCache.remove(url, entry)
                null
            }
        }

        internal fun putCachedProbeResultForTesting(
            url: String,
            result: StreamProbeResult,
            cachedAtMs: Long = System.currentTimeMillis()
        ) {
            streamProbeCache[url] = result to cachedAtMs
        }

        internal fun clearProbeCacheForTesting() {
            streamProbeCache.clear()
        }

        fun isFallbackInFlightFor(mediaId: String?): Boolean =
            !mediaId.isNullOrBlank() && mediaId in inFlightFallbackIds

        internal enum class StreamProbeResult {
            PLAYABLE_PROGRESSIVE,
            PLAYABLE_HLS,
            UNPLAYABLE
        }

        internal fun classifyStreamResponse(
            statusCode: Int,
            contentType: String?,
            headBytes: ByteArray
        ): StreamProbeResult {
            if (statusCode !in 200..399) return StreamProbeResult.UNPLAYABLE
            if (headBytes.isEmpty()) return StreamProbeResult.UNPLAYABLE
            val ct = contentType.orEmpty().lowercase()
            if (ct.contains("text/html") || ct.contains("application/json")) {
                return StreamProbeResult.UNPLAYABLE
            }
            val headText = String(headBytes, Charsets.UTF_8)
            val trimmedHead = headText.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            if (ct.contains("mpegurl") || trimmedHead.startsWith("#EXTM3U", ignoreCase = true)) {
                return if (HlsManifestValidator.hasUnsupportedEncryption(headText)) {
                    StreamProbeResult.UNPLAYABLE
                } else {
                    StreamProbeResult.PLAYABLE_HLS
                }
            }
            return StreamProbeResult.PLAYABLE_PROGRESSIVE
        }

        internal fun sanitizeUrlForLog(url: String?): String {
            if (url.isNullOrBlank()) return "<empty>"
            return try {
                val parsed = java.net.URI(url)
                val scheme = parsed.scheme
                val host = parsed.host
                if (scheme.isNullOrBlank() || host.isNullOrBlank()) {
                    url.substringBefore('?').substringBefore('#').take(120)
                } else {
                    val path = parsed.rawPath.orEmpty()
                    "$scheme://$host$path"
                }
            } catch (_: Exception) {
                url.substringBefore('?').substringBefore('#').take(120)
            }
        }
    }

    private var btReceiver: android.content.BroadcastReceiver? = null
    private val btResumeGuard = BluetoothAutoResumeGuard()
    private var widgetProgressJob: Job? = null
    private var widgetSyncJob: Job? = null
    private var bootstrapClearJob: Job? = null
    private var serviceAutoplayJob: Job? = null
    private var hasBootstrapForeground = false
    private val mediaMetadataIndex = ConcurrentHashMap<String, Pair<String, String>>()

    fun pauseFromSleepTimer() {
        btResumeGuard.onManualPause()
        serviceScope.launch(Dispatchers.Main) {
            mediaSession?.player?.pause()
        }
    }

    private fun indexPlayerMediaItems(player: Player) {
        if (mediaMetadataIndex.size > 500) {
            mediaMetadataIndex.clear()
        }
        val count = player.mediaItemCount
        for (i in 0 until count) {
            val item = player.getMediaItemAt(i)
            val id = item.mediaId
            if (id.isBlank()) continue
            val title = item.mediaMetadata.title?.toString().orEmpty()
            val artist = item.mediaMetadata.artist?.toString().orEmpty()
            if (title.isNotBlank() || artist.isNotBlank()) {
                mediaMetadataIndex[id] = title to artist
            }
        }
    }

    private var mediaSession: MediaSession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val attemptedSoundCloudFallbackIds = HashSet<String>()

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        PlaybackSettingsStore.init(this)
        activeInstance = this
        // Purge any stale #EXTM3U entries cached under soundcloud_* keys by previous builds
        serviceScope.launch(Dispatchers.IO) {
            AudioCacheManager.evictSoundCloudPoisonedCache(this@MusicPlayerService)
        }
        // C1 FIX: Pass cache DataSource DIRECTLY to constructor so caching actually works
        val baseCacheDataSourceFactory = AudioCacheManager.buildCacheDataSourceFactory(this)

        // ResolvingDataSource: intercepts track URIs, resolves direct CDN audio streams on client,
        // and falls back gracefully to YouTube stream search if external/proxy sources fail (e.g. SoundCloud 502).
        val resolvingDataSourceFactory = androidx.media3.datasource.ResolvingDataSource.Factory(
            baseCacheDataSourceFactory,
            androidx.media3.datasource.ResolvingDataSource.Resolver { dataSpec ->
                val uri = dataSpec.uri
                // 1. Перевіряємо, чи трек вже збережений офлайн у filesDir/offline_tracks
                val rawKey = dataSpec.key ?: YouTubeExtractorService.extractVideoIdFromUri(uri)?.let { "youtube_$it" }
                if (!rawKey.isNullOrBlank()) {
                    val safeFileName = rawKey.replace(Regex("[^a-zA-Z0-9_-]"), "_") + ".mp3"
                    val offlineFile = File(TrackDownloadManager.getOfflineTracksDirectory(this@MusicPlayerService), safeFileName)
                    if (offlineFile.exists() && offlineFile.length() >= 51_200L) {
                        return@Resolver dataSpec.buildUpon()
                            .setUri(Uri.fromFile(offlineFile))
                            .build()
                    }

                    // 1b. Перевіряємо, чи збережено файл на пристрої у Room CachedTrackDao
                    try {
                        val db = AppDatabase.getDatabase(this@MusicPlayerService)
                        val cachedEntity = db.cachedTrackDao().getTrackByIdDirect(rawKey)
                        if (cachedEntity?.localFilePath != null) {
                            val deviceFile = File(cachedEntity.localFilePath)
                            if (deviceFile.exists() && deviceFile.length() >= 51_200L) {
                                return@Resolver dataSpec.buildUpon()
                                    .setUri(Uri.fromFile(deviceFile))
                                    .build()
                            }
                        }
                    } catch (e: Exception) {
                        Log.w("MusicPlayerService", "Could not check cached track in DB: ${e.message}")
                    }
                }

                // 2. Якщо це YouTube-потік — резолвимо через NewPipeExtractor
                val uriStrForYt = uri.toString()
                val videoId = YouTubeExtractorService.extractVideoIdFromUri(uri)
                    ?: rawKey?.takeIf {
                        it.startsWith("youtube_") && (
                            HlsManifestValidator.isDirectGoogleVideoUrl(uriStrForYt) ||
                            uriStrForYt.isBlank() ||
                            uriStrForYt.startsWith("youtube://", ignoreCase = true)
                        )
                    }?.removePrefix("youtube_")?.trim()?.takeIf { it.isNotBlank() }
                if (videoId != null) {
                    val resolvedUrl = YouTubeExtractorService.resolveAudioStreamUrlSync(videoId)
                    if (!resolvedUrl.isNullOrBlank()) {
                        return@Resolver dataSpec.buildUpon()
                            .setUri(Uri.parse(resolvedUrl))
                            .setKey("youtube_$videoId")
                            .build()
                    }
                }

                // 3. Fallback для зовнішніх/проксі-потоків (SoundCloud, backend stream proxy)
                val uriStr = uri.toString()
                if (ExternalPlaylistService.decodeSoundCloudStreamUri(uriStr) != null) {
                    val resolvedScUrl = ExternalPlaylistService.resolveSoundCloudAudioStreamUrlSync(uriStr)
                    if (!resolvedScUrl.isNullOrBlank()) {
                        return@Resolver dataSpec.buildUpon()
                            .setUri(Uri.parse(resolvedScUrl))
                            .setKey(rawKey ?: "soundcloud_${uriStr.hashCode()}")
                            .build()
                    }
                }
                val isProxyStream = uriStr.startsWith("soundcloud://") ||
                    uriStr.contains("/api/soundcloud/") ||
                    uriStr.contains("/api/") ||
                    rawKey?.startsWith("soundcloud_") == true
                if (isProxyStream) {
                    val probeResult = if (uriStr.startsWith("soundcloud://")) {
                        StreamProbeResult.UNPLAYABLE
                    } else {
                        probeStreamUri(uriStr)
                    }
                    if (probeResult == StreamProbeResult.PLAYABLE_HLS && uriStr.contains("/api/soundcloud/", ignoreCase = true)) {
                        throw HlsUpgradeRequiredException(uriStr)
                    }
                    val isPlayable = probeResult == StreamProbeResult.PLAYABLE_PROGRESSIVE
                    if (!isPlayable) {
                        Log.w("MusicPlayerService", "Stream proxy unreachable: ${sanitizeUrlForLog(uriStr)}. Attempting YouTube fallback...")
                        val cleanKey = rawKey ?: ""
                        val db = try { AppDatabase.getDatabase(this@MusicPlayerService) } catch (e: Exception) { null }
                        val cachedEntity = if (cleanKey.isNotBlank()) db?.cachedTrackDao()?.getTrackByIdDirect(cleanKey) else null
                        val indexedMeta = mediaMetadataIndex[cleanKey]
                        val title = cachedEntity?.title ?: indexedMeta?.first
                        val artist = cachedEntity?.artist ?: indexedMeta?.second

                        if (!title.isNullOrBlank()) {
                            val searchResults = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                                YouTubeExtractorService.searchForFallback(title, artist.orEmpty(), limit = 5)
                            }
                            for (candidate in searchResults) {
                                val ytStreamUrl = YouTubeExtractorService.resolveAudioStreamUrlSync(candidate.externalId)
                                if (!ytStreamUrl.isNullOrBlank()) {
                                    Log.i("MusicPlayerService", "Resolved fallback stream for '$title': ${sanitizeUrlForLog(ytStreamUrl)}")
                                    return@Resolver dataSpec.buildUpon()
                                        .setUri(Uri.parse(ytStreamUrl))
                                        .setKey("youtube_${candidate.externalId}")
                                        .build()
                                }
                            }
                        }
                    }
                }

                dataSpec
            }
        )

        val progressiveMediaSourceFactory = DefaultMediaSourceFactory(resolvingDataSourceFactory)
        val hlsHttpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)
        val hlsMediaSourceFactory = HlsMediaSource.Factory(hlsHttpDataSourceFactory)
            .setAllowChunklessPreparation(true)

        val mediaSourceFactory = object : MediaSource.Factory {
            override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
                progressiveMediaSourceFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
                hlsMediaSourceFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
                return this
            }

            override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
                progressiveMediaSourceFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                hlsMediaSourceFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                return this
            }

            override fun getSupportedTypes(): IntArray {
                return progressiveMediaSourceFactory.supportedTypes
            }

            override fun createMediaSource(mediaItem: MediaItem): MediaSource {
                var effectiveItem = mediaItem
                val uriStr = effectiveItem.localConfiguration?.uri?.toString().orEmpty()
                val isSoundCloudId = effectiveItem.mediaId.startsWith("soundcloud_")
                if (isSoundCloudId && !uriStr.startsWith("file://") && !uriStr.startsWith("content://")) {
                    val safeBase = effectiveItem.mediaId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
                    val offlineDir = TrackDownloadManager.getOfflineTracksDirectory(this@MusicPlayerService)
                    val offlineFile = listOf(".mp3", ".m4a", ".webm", ".ogg", ".flac", ".wav")
                        .map { File(offlineDir, "$safeBase$it") }
                        .firstOrNull { it.exists() && it.length() >= 51_200L }
                    if (offlineFile != null) {
                        val offlineItem = effectiveItem.buildUpon()
                            .setUri(Uri.fromFile(offlineFile))
                            .setMimeType(null)
                            .build()
                        return progressiveMediaSourceFactory.createMediaSource(offlineItem)
                    }
                    if (!isResolvedSoundCloudUri(uriStr)) {
                        SoundCloudExtractorService.getCachedStream(effectiveItem.mediaId)?.let { cached ->
                            effectiveItem = applyResolvedSoundCloudStream(effectiveItem, cached)
                        }
                    }
                }
                val effectiveUri = effectiveItem.localConfiguration?.uri?.toString().orEmpty()
                val effectiveMime = effectiveItem.localConfiguration?.mimeType
                if (effectiveMime == androidx.media3.common.MimeTypes.APPLICATION_M3U8 || HlsManifestValidator.isHlsUrl(effectiveUri)) {
                    return hlsMediaSourceFactory.createMediaSource(effectiveItem)
                }
                // Never perform synchronous HTTP I/O on Main Thread inside createMediaSource.
                // Use cached probe result if already known; otherwise start with progressive and
                // upgrade to HlsMediaSource from the IO resolver thread if an #EXTM3U manifest is returned.
                return when (getCachedProbeResult(effectiveUri)) {
                    StreamProbeResult.PLAYABLE_HLS -> hlsMediaSourceFactory.createMediaSource(effectiveItem)
                    else -> progressiveMediaSourceFactory.createMediaSource(effectiveItem)
                }
            }
        }

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        // Ultra-low latency LoadControl: starts playback almost immediately (~250ms buffer) and reduces RAM usage
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 10_000,
                /* maxBufferMs = */ 15_000,
                /* bufferForPlaybackMs = */ 250,
                /* bufferForPlaybackAfterRebufferMs = */ 500
            )
            .setTargetBufferBytes(2 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        // Core Optimization: Pure Audio Lean RenderersFactory
        val renderersFactory = androidx.media3.exoplayer.DefaultRenderersFactory(this)
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableAudioTrackPlaybackParams(true)

        val player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus= */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        val sessionManager = SessionManager.getInstance(this)
        if (sessionManager.getShuffleMode()) {
            player.shuffleModeEnabled = true
        }
        player.repeatMode = mapAppRepeatToPlayer(sessionManager.getRepeatMode())

        var recoveredExpiredMediaId: String? = null
        var upgradedHlsMediaId: String? = null
        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                indexPlayerMediaItems(player)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    btResumeGuard.onPlaybackStarted()
                    scheduleClearBootstrapForeground()
                    startWidgetProgressLoop(player)
                } else {
                    stopWidgetProgressLoop()
                }
                syncWidgetFromPlayer(player)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                    btResumeGuard.onManualPause()
                } else if (playWhenReady) {
                    btResumeGuard.onPlaybackStarted()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                syncWidgetFromPlayer(player)
                if (playbackState == Player.STATE_ENDED &&
                    !player.hasNextMediaItem() &&
                    player.repeatMode == Player.REPEAT_MODE_OFF &&
                    sessionManager.getAutoplayEnabled()
                ) {
                    if (isUiAutoplayObserverActive) {
                        serviceScope.launch(Dispatchers.Main) {
                            delay(1500L)
                            if (player.playbackState == Player.STATE_ENDED &&
                                !player.hasNextMediaItem() &&
                                player.repeatMode == Player.REPEAT_MODE_OFF &&
                                sessionManager.getAutoplayEnabled()
                            ) {
                                extendQueueInService(player, advanceImmediately = true)
                            }
                        }
                    } else {
                        extendQueueInService(player, advanceImmediately = true)
                    }
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                sessionManager.saveShuffleMode(shuffleModeEnabled)
                syncWidgetFromPlayer(player)
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                sessionManager.saveRepeatMode(mapPlayerRepeatToApp(repeatMode))
                syncWidgetFromPlayer(player)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                indexPlayerMediaItems(player)
                if (mediaItem?.mediaId != recoveredExpiredMediaId) {
                    recoveredExpiredMediaId = null
                }
                if (mediaItem?.mediaId != upgradedHlsMediaId) {
                    upgradedHlsMediaId = null
                }
                val activeId = mediaItem?.mediaId
                if (activeId != null) {
                    attemptedSoundCloudFallbackIds.retainAll(setOf(activeId))
                }
                // Prefetch next 3 upcoming SoundCloud items in queue
                val curIdx = player.currentMediaItemIndex
                if (curIdx >= 0 && curIdx < player.mediaItemCount - 1) {
                    val upcoming = mutableListOf<MediaItem>()
                    for (i in (curIdx + 1) until minOf(player.mediaItemCount, curIdx + 4)) {
                        upcoming.add(player.getMediaItemAt(i))
                    }
                    SoundCloudExtractorService.prefetchMediaItems(upcoming)
                }
                // If transitioned onto an unresolved SoundCloud item, resolve it on IO and replace seamlessly
                if (mediaItem != null && mediaItem.mediaId.startsWith("soundcloud_")) {
                    val uriStr = mediaItem.localConfiguration?.uri?.toString().orEmpty()
                    if (!isResolvedSoundCloudUri(uriStr) && !uriStr.startsWith("file://") && !uriStr.startsWith("content://")) {
                        val expectedIndex = curIdx
                        serviceScope.launch(Dispatchers.IO) {
                            val resolved = resolveSoundCloudMediaItemSync(mediaItem)
                            withContext(Dispatchers.Main) {
                                if (resolved !== mediaItem &&
                                    player.currentMediaItemIndex == expectedIndex &&
                                    player.currentMediaItem?.mediaId == mediaItem.mediaId
                                ) {
                                    val shouldPlay = player.playWhenReady
                                    val pos = player.currentPosition.coerceAtLeast(0L)
                                    player.replaceMediaItem(expectedIndex, resolved)
                                    player.seekTo(expectedIndex, pos)
                                    player.prepare()
                                    if (shouldPlay) player.play()
                                }
                            }
                        }
                    }
                }
                syncWidgetFromPlayer(player)
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                val currentItem = player.currentMediaItem ?: return
                if (!currentItem.mediaId.startsWith("soundcloud_")) return
                if (tracks.groups.isEmpty()) return
                val hasAudioGroup = tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }
                val hasSelectedAudioGroup = tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                // FairPlay DRM (SAMPLE-AES / skd://) often drops audio silently instead of throwing onPlayerError.
                if (hasAudioGroup && !hasSelectedAudioGroup) {
                    triggerSoundCloudYoutubeFallback(player, currentItem, "unsupported_drm_audio_track")
                }
            }

            private fun triggerSoundCloudYoutubeFallback(
                activePlayer: ExoPlayer,
                currentItem: MediaItem,
                reason: String
            ): Boolean {
                val uriStr = currentItem.localConfiguration?.uri?.toString().orEmpty()
                if (!currentItem.mediaId.startsWith("soundcloud_") ||
                    uriStr.startsWith("file://") ||
                    uriStr.startsWith("content://") ||
                    HlsManifestValidator.isDirectGoogleVideoUrl(uriStr) ||
                    !attemptedSoundCloudFallbackIds.add(currentItem.mediaId)
                ) {
                    return false
                }
                val mediaId = currentItem.mediaId
                val resumePos = activePlayer.currentPosition.coerceAtLeast(0L)
                val shouldPlay = activePlayer.playWhenReady
                val index = activePlayer.currentMediaItemIndex.coerceAtLeast(0)
                val title = currentItem.mediaMetadata.title?.toString().orEmpty()
                val artist = currentItem.mediaMetadata.artist?.toString().orEmpty()

                inFlightFallbackIds.add(mediaId)
                Log.w("MusicPlayerService", "SoundCloud stream fallback ($reason) for $mediaId; trying YouTube for '$artist - $title'")
                serviceScope.launch(Dispatchers.IO) {
                    try {
                        AudioCacheManager.evictKey(this@MusicPlayerService, currentItem.mediaId)
                        var resolvedYtUrl: String? = null
                        var resolvedYtId: String? = null
                        if (title.isNotBlank()) {
                            val candidates = YouTubeExtractorService.searchForFallback(title, artist, limit = 5)
                            for (cand in candidates) {
                                val ytUrl = YouTubeExtractorService.resolveAudioStreamUrlSync(cand.externalId)
                                if (!ytUrl.isNullOrBlank()) {
                                    resolvedYtUrl = ytUrl
                                    resolvedYtId = cand.externalId
                                    break
                                }
                            }
                        }
                        withContext(Dispatchers.Main) {
                            if (resolvedYtUrl != null && resolvedYtId != null &&
                                activePlayer.currentMediaItemIndex == index &&
                                activePlayer.currentMediaItem?.mediaId == currentItem.mediaId
                            ) {
                                // Clear any stale HLS MIME type when switching to a progressive YouTube stream
                                val replacement = currentItem.buildUpon()
                                    .setUri(Uri.parse(resolvedYtUrl))
                                    .setMimeType(null)
                                    .setCustomCacheKey("youtube_$resolvedYtId")
                                    .build()
                                activePlayer.replaceMediaItem(index, replacement)
                                activePlayer.seekTo(index, resumePos)
                                activePlayer.prepare()
                                if (shouldPlay) {
                                    activePlayer.play()
                                }
                            } else {
                                clearBootstrapForeground(stopForegroundIfNotPlaying = true)
                            }
                        }
                    } finally {
                        inFlightFallbackIds.remove(mediaId)
                    }
                }
                return true
            }

            override fun onPlayerError(error: PlaybackException) {
                val currentItem = player.currentMediaItem ?: run {
                    clearBootstrapForeground(stopForegroundIfNotPlaying = true)
                    return
                }
                val uriStr = currentItem.localConfiguration?.uri?.toString().orEmpty()
                val mediaId = currentItem.mediaId.ifBlank { uriStr }

                // Upgrade backend SoundCloud stream to HlsMediaSource when background IO resolver detects #EXTM3U
                val currentMime = currentItem.localConfiguration?.mimeType
                var hasHlsUpgradeCause = false
                var causeWalk: Throwable? = error
                var walkDepth = 0
                while (causeWalk != null && walkDepth < 12) {
                    if (causeWalk is HlsUpgradeRequiredException) {
                        hasHlsUpgradeCause = true
                        break
                    }
                    causeWalk = causeWalk.cause
                    walkDepth++
                }
                if (currentMime != androidx.media3.common.MimeTypes.APPLICATION_M3U8 &&
                    uriStr.contains("/api/soundcloud/", ignoreCase = true) &&
                    mediaId != upgradedHlsMediaId &&
                    (hasHlsUpgradeCause || getCachedProbeResult(uriStr) == StreamProbeResult.PLAYABLE_HLS)
                ) {
                    upgradedHlsMediaId = mediaId
                    val resumePos = player.currentPosition.coerceAtLeast(0L)
                    val shouldPlay = player.playWhenReady
                    val index = player.currentMediaItemIndex.coerceAtLeast(0)
                    val hlsItem = currentItem.buildUpon()
                        .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                        .build()
                    player.replaceMediaItem(index, hlsItem)
                    player.seekTo(index, resumePos)
                    player.prepare()
                    if (shouldPlay) {
                        player.play()
                    }
                    return
                }

                // Refresh expired URLs ONCE before falling back to another source (including SoundCloud)
                if (isExpiredStreamPlaybackError(error) &&
                    !uriStr.startsWith("content://") &&
                    !uriStr.startsWith("file://") &&
                    mediaId != recoveredExpiredMediaId
                ) {
                    recoveredExpiredMediaId = mediaId
                    val resumePos = player.currentPosition.coerceAtLeast(0L)
                    val shouldPlay = player.playWhenReady
                    val index = player.currentMediaItemIndex.coerceAtLeast(0)

                    YouTubeExtractorService.invalidateCachedStreamUrl(mediaId)
                    YouTubeExtractorService.extractVideoIdFromUri(Uri.parse(uriStr))?.let {
                        YouTubeExtractorService.invalidateCachedStreamUrl(it)
                    }
                    ExternalPlaylistService.invalidateSoundCloudStreamCache(uriStr)
                    streamProbeCache.remove(uriStr)
                    AudioCacheManager.evictKey(this@MusicPlayerService, mediaId)

                    Log.w("MusicPlayerService", "Expired stream (${error.errorCode}) for $mediaId; refreshing URL at ${resumePos}ms")
                    player.seekTo(index, resumePos)
                    player.prepare()
                    if (shouldPlay) {
                        player.play()
                    }
                    return
                }

                // Seamless SoundCloud -> YouTube fallback when native HLS/progressive fails
                // (e.g. encrypted SAMPLE-AES / FairPlay DRM, 404/block, manifest parse failure, or repeat expiry).
                if (triggerSoundCloudYoutubeFallback(player, currentItem, "error_${error.errorCode}")) {
                    return
                }

                clearBootstrapForeground(stopForegroundIfNotPlaying = true)
            }
        })

        // Fix #21: Use serviceScope so init is cancelled when service is destroyed
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                serviceScope.launch(Dispatchers.IO) {
                    AudioEffectsManager.init(audioSessionId)
                }
            }
        })

        val initialSessionId = player.audioSessionId
        serviceScope.launch(Dispatchers.IO) {
            AudioEffectsManager.restorePersistedState(this@MusicPlayerService)
            if (initialSessionId != C.AUDIO_SESSION_ID_UNSET) {
                AudioEffectsManager.init(initialSessionId)
            }
        }

        // H4 FIX: Set session activity so notification tap opens the app
        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sessionCallback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult {
                val isTrusted = controller.uid == android.os.Process.myUid() ||
                    session.isMediaNotificationController(controller) ||
                    session.isAutoCompanionController(controller) ||
                    session.isAutomotiveController(controller) ||
                    isVerifiedSystemMediaController(controller.uid, controller.packageName)

                return if (isTrusted) {
                    val availableSessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                    val availablePlayerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                    MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(availableSessionCommands.build())
                        .setAvailablePlayerCommands(availablePlayerCommands.build())
                        .build()
                } else {
                    Log.w(
                        "MusicPlayerService",
                        "Rejected untrusted MediaSession controller uid=${controller.uid} pkg=${controller.packageName}"
                    )
                    MediaSession.ConnectionResult.reject()
                }
            }

            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: MutableList<MediaItem>
            ): com.google.common.util.concurrent.ListenableFuture<MutableList<MediaItem>> {
                val updated = mediaItems.map { item ->
                    if (item.mediaId.startsWith("soundcloud_")) {
                        val cached = SoundCloudExtractorService.getCachedStream(item.mediaId)
                        if (cached != null && !isResolvedSoundCloudUri(item.localConfiguration?.uri?.toString().orEmpty())) {
                            applyResolvedSoundCloudStream(item, cached)
                        } else item
                    } else item
                }.toMutableList()
                SoundCloudExtractorService.prefetchMediaItems(updated)
                return com.google.common.util.concurrent.Futures.immediateFuture(updated)
            }

            override fun onSetMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: MutableList<MediaItem>,
                startIndex: Int,
                startPositionMs: Long
            ): com.google.common.util.concurrent.ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                val safeIdx = if (startIndex in mediaItems.indices) startIndex else 0
                val updated = mediaItems.map { item ->
                    if (item.mediaId.startsWith("soundcloud_")) {
                        val cached = SoundCloudExtractorService.getCachedStream(item.mediaId)
                        if (cached != null && !isResolvedSoundCloudUri(item.localConfiguration?.uri?.toString().orEmpty())) {
                            applyResolvedSoundCloudStream(item, cached)
                        } else item
                    } else item
                }.toMutableList()

                if (safeIdx + 1 < updated.size) {
                    SoundCloudExtractorService.prefetchMediaItems(updated.subList(safeIdx + 1, updated.size))
                }

                val target = updated.getOrNull(safeIdx)
                val targetUri = target?.localConfiguration?.uri?.toString().orEmpty()
                if (target != null &&
                    target.mediaId.startsWith("soundcloud_") &&
                    !targetUri.startsWith("file://") &&
                    !targetUri.startsWith("content://") &&
                    !isResolvedSoundCloudUri(targetUri)
                ) {
                    val future = com.google.common.util.concurrent.SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
                    serviceScope.launch(Dispatchers.IO) {
                        try {
                            val resolved = resolveSoundCloudMediaItemSync(target)
                            updated[safeIdx] = resolved
                        } catch (e: Exception) {
                            Log.w("MusicPlayerService", "onSetMediaItems pre-resolve failed for ${target.mediaId}: ${e.message}")
                        }
                        future.set(MediaSession.MediaItemsWithStartPosition(updated, startIndex, startPositionMs))
                    }
                    return future
                }

                return com.google.common.util.concurrent.Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(updated, startIndex, startPositionMs)
                )
            }
        }

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityIntent)
            .setCallback(sessionCallback)
            .build()

        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, intent: Intent?) {
                val p = mediaSession?.player ?: return
                val action = intent?.action ?: return
                val device = androidx.core.content.IntentCompat.getParcelableExtra(
                    intent,
                    android.bluetooth.BluetoothDevice.EXTRA_DEVICE,
                    android.bluetooth.BluetoothDevice::class.java
                )
                val isAudioDevice: Boolean? = try {
                    device?.bluetoothClass?.majorDeviceClass?.let { major ->
                        major == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO
                    }
                } catch (_: SecurityException) {
                    null
                }
                when (action) {
                    android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        if (!PlaybackSettingsStore.prefsState.btAutoPause) return
                        if (isAudioDevice == false) return
                        if (isAudioDevice == null && AudioEffectsManager.isHeadphonesConnected(this@MusicPlayerService)) return
                        if (p.isPlaying) {
                            btResumeGuard.onBluetoothDisconnected(wasPlaying = true)
                            p.pause()
                        }
                    }
                    android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        if (isAudioDevice == false) return
                        if (isAudioDevice == true || AudioEffectsManager.isHeadphonesConnected(this@MusicPlayerService)) {
                            if (p.mediaItemCount > 0 &&
                                !p.isPlaying &&
                                p.playbackState == Player.STATE_READY &&
                                btResumeGuard.consumeAutoResumeAllowed(PlaybackSettingsStore.prefsState.btAutoResume)
                            ) {
                                p.play()
                            }
                        }
                    }
                }
            }
        }
        val btFilter = android.content.IntentFilter().apply {
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
        }
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            receiver,
            btFilter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        btReceiver = receiver
    }

    private fun isVerifiedSystemMediaController(uid: Int, packageName: String): Boolean {
        if (uid <= 0 || packageName.isBlank()) return false
        val isAllowedName = packageName == "com.android.systemui" ||
            packageName == "com.google.android.projection.gearhead" ||
            packageName == "com.android.bluetooth" ||
            packageName.startsWith("com.android.bluetooth.")
        if (!isAllowedName) return false

        return try {
            val packagesForUid = packageManager.getPackagesForUid(uid) ?: return false
            if (!packagesForUid.contains(packageName)) return false
            val appInfo = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                packageManager.getApplicationInfo(
                    packageName,
                    android.content.pm.PackageManager.ApplicationInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(packageName, 0)
            }
            val systemMask = android.content.pm.ApplicationInfo.FLAG_SYSTEM or
                android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            (appInfo.flags and systemMask) != 0
        } catch (_: Exception) {
            false
        }
    }

    private fun mapAppRepeatToPlayer(appRepeat: Int): Int = when (appRepeat) {
        PlaybackState.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ONE
        PlaybackState.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ALL
        else -> Player.REPEAT_MODE_OFF
    }

    private fun mapPlayerRepeatToApp(playerRepeat: Int): Int = when (playerRepeat) {
        Player.REPEAT_MODE_ONE -> PlaybackState.REPEAT_MODE_ONE
        Player.REPEAT_MODE_ALL -> PlaybackState.REPEAT_MODE_ALL
        else -> PlaybackState.REPEAT_MODE_OFF
    }

    private fun ensureBootstrapForeground() {
        if (mediaSession?.player?.isPlaying == true || hasBootstrapForeground) return
        try {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm != null && nm.getNotificationChannel(WIDGET_BOOTSTRAP_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    WIDGET_BOOTSTRAP_CHANNEL_ID,
                    "Керування з віджета",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
                nm.createNotificationChannel(channel)
            }
            val openAppIntent = PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(this, WIDGET_BOOTSTRAP_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher_round)
                .setContentTitle(getString(R.string.app_name))
                .setContentText("Підготовка відтворення...")
                .setContentIntent(openAppIntent)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSilent(true)
                .setOngoing(true)
                .build()
            val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, WIDGET_BOOTSTRAP_NOTIF_ID, notif, fgType)
            hasBootstrapForeground = true
            bootstrapClearJob?.cancel()
            bootstrapClearJob = serviceScope.launch(Dispatchers.Main) {
                delay(12_000L)
                if (hasBootstrapForeground && mediaSession?.player?.isPlaying != true) {
                    clearBootstrapForeground(stopForegroundIfNotPlaying = true)
                }
            }
        } catch (e: Exception) {
            Log.w("MusicPlayerService", "Bootstrap startForeground failed: ${e.message}")
        }
    }

    private fun scheduleClearBootstrapForeground() {
        if (!hasBootstrapForeground) return
        bootstrapClearJob?.cancel()
        bootstrapClearJob = serviceScope.launch(Dispatchers.Main) {
            delay(1500L)
            if (hasBootstrapForeground) {
                try {
                    getSystemService(NotificationManager::class.java)?.cancel(WIDGET_BOOTSTRAP_NOTIF_ID)
                } catch (_: Throwable) {
                } finally {
                    hasBootstrapForeground = false
                }
            }
        }
    }

    private fun clearBootstrapForeground(stopForegroundIfNotPlaying: Boolean) {
        bootstrapClearJob?.cancel()
        bootstrapClearJob = null
        if (!hasBootstrapForeground) return
        try {
            if (stopForegroundIfNotPlaying && mediaSession?.player?.isPlaying != true) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            } else {
                getSystemService(NotificationManager::class.java)?.cancel(WIDGET_BOOTSTRAP_NOTIF_ID)
            }
        } catch (_: Throwable) {
        } finally {
            hasBootstrapForeground = false
        }
    }

    private fun startWidgetProgressLoop(player: Player) {
        widgetProgressJob?.cancel()
        widgetProgressJob = serviceScope.launch(Dispatchers.Main) {
            while (isActive && player.isPlaying) {
                delay(5_000L)
                if (player.isPlaying && MusicWidgetProvider.hasAnyWidgets(this@MusicPlayerService)) {
                    syncWidgetFromPlayer(player)
                }
            }
        }
    }

    private fun stopWidgetProgressLoop() {
        widgetProgressJob?.cancel()
        widgetProgressJob = null
    }

    private fun syncWidgetFromPlayer(player: Player) {
        if (!MusicWidgetProvider.hasAnyWidgets(this)) return
        val item = player.currentMediaItem
        val shuffle = player.shuffleModeEnabled
        val appRepeat = mapPlayerRepeatToApp(player.repeatMode)
        if (item == null) {
            MusicWidgetProvider.updatePlaybackControlsState(this, shuffle, appRepeat)
            return
        }
        val durationMs = player.duration.coerceAtLeast(0L)
        val posMs = player.currentPosition.coerceAtLeast(0L)
        val pct = if (durationMs > 0L) ((posMs * 100L) / durationMs).toInt().coerceIn(0, 100) else 0
        val track = AudioTrack.fromMediaItem(item, durationMs)
        val isPlaying = player.isPlaying

        widgetSyncJob?.cancel()
        widgetSyncJob = serviceScope.launch(Dispatchers.IO) {
            val isFav = runCatching {
                AppDatabase.getDatabase(this@MusicPlayerService)
                    .favoriteTrackDao()
                    .isFavorite(track.id)
                    .firstOrNull() ?: false
            }.getOrDefault(false)
            MusicWidgetProvider.updateWidgetState(
                context = this@MusicPlayerService,
                trackId = track.id,
                title = track.title,
                artist = track.artist,
                artworkUrl = track.artworkUrl,
                isPlaying = isPlaying,
                isFavorite = isFav,
                progressPercent = pct,
                audioUrl = track.audioUrl,
                isShuffle = shuffle,
                repeatMode = appRepeat,
                isLiveStream = track.isLiveStream
            )
        }
    }

    private fun extendQueueInService(player: Player, advanceImmediately: Boolean) {
        if (serviceAutoplayJob?.isActive == true) return
        val currentItem = player.currentMediaItem ?: return
        val currentTrack = AudioTrack.fromMediaItem(currentItem, player.duration.coerceAtLeast(0L))
        if (currentTrack.isLiveStream) return

        val queueTracks = buildList(player.mediaItemCount) {
            for (i in 0 until player.mediaItemCount) {
                add(AudioTrack.fromMediaItem(player.getMediaItemAt(i)))
            }
        }

        serviceAutoplayJob = serviceScope.launch {
            val newTracks = withContext(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(this@MusicPlayerService)
                val history = runCatching {
                    db.playHistoryDao().getRecentHistory(25).firstOrNull().orEmpty()
                }.getOrDefault(emptyList())
                val existingIds = (queueTracks.map { it.id } + history.map { it.trackId } + currentTrack.id).toSet()
                val excludedSignatures = (
                    queueTracks.map { AutoplayService.buildTrackSignature(it.artist, it.title) } +
                        history.map { AutoplayService.buildTrackSignature(it.artist, it.title) } +
                        AutoplayService.buildTrackSignature(currentTrack.artist, currentTrack.title)
                    ).filter { it.isNotBlank() }.toSet()

                val online = runCatching {
                    AutoplayService.fetchSimilarTracks(
                        currentTrack = currentTrack,
                        existingIds = existingIds,
                        limit = 12,
                        excludedSignatures = excludedSignatures
                    )
                }.getOrDefault(emptyList())
                if (online.isNotEmpty()) return@withContext online

                val cachedDownloaded = runCatching {
                    db.cachedTrackDao().getDownloadedTracksSync().filter { it.hasValidDownloadedFile() }
                }.getOrDefault(emptyList())
                val localPool = runCatching {
                    LocalAudioScanner(this@MusicPlayerService).getLocalAudioTracks()
                        .map { TrackDownloadManager.enrichLocalTrackWithCachedArtwork(it, cachedDownloaded).first }
                }.getOrDefault(emptyList())
                (cachedDownloaded.map { it.toAudioTrack() } + localPool)
                    .distinctBy { AutoplayService.buildTrackSignature(it.artist, it.title).ifBlank { it.id } }
                    .filterNot { candidate ->
                        candidate.id in existingIds ||
                            AutoplayService.buildTrackSignature(candidate.artist, candidate.title) in excludedSignatures
                    }
                    .shuffled()
                    .take(12)
            }

            if (newTracks.isNotEmpty()) {
                val existingTimelineIds = buildList(player.mediaItemCount) {
                    for (i in 0 until player.mediaItemCount) {
                        add(player.getMediaItemAt(i).mediaId)
                    }
                }
                val uniqueTracks = newTracks.filterNot { candidate ->
                    existingTimelineIds.any { existingId -> areTrackIdsEqual(existingId, candidate.id) }
                }
                if (uniqueTracks.isNotEmpty()) {
                    player.addMediaItems(uniqueTracks.map { it.toMediaItem() })
                    indexPlayerMediaItems(player)
                    if (advanceImmediately && player.hasNextMediaItem()) {
                        player.seekToNextMediaItem()
                        player.prepare()
                        player.play()
                    }
                } else if (!player.isPlaying) {
                    clearBootstrapForeground(stopForegroundIfNotPlaying = true)
                }
            } else if (!player.isPlaying) {
                clearBootstrapForeground(stopForegroundIfNotPlaying = true)
            }
        }
    }

    fun handleWidgetAction(action: String) {
        serviceScope.launch(Dispatchers.Main) {
            val p = mediaSession?.player ?: run {
                clearBootstrapForeground(stopForegroundIfNotPlaying = true)
                return@launch
            }
            val sessionManager = SessionManager.getInstance(this@MusicPlayerService)

            when (action) {
                ACTION_WIDGET_SHUFFLE -> {
                    val nextShuffle = !p.shuffleModeEnabled
                    p.shuffleModeEnabled = nextShuffle
                    sessionManager.saveShuffleMode(nextShuffle)
                    MusicWidgetProvider.updatePlaybackControlsState(
                        this@MusicPlayerService,
                        nextShuffle,
                        mapPlayerRepeatToApp(p.repeatMode)
                    )
                    if (!p.isPlaying) clearBootstrapForeground(stopForegroundIfNotPlaying = true)
                    return@launch
                }
                ACTION_WIDGET_REPEAT -> {
                    val nextAppRepeat = when (mapPlayerRepeatToApp(p.repeatMode)) {
                        PlaybackState.REPEAT_MODE_OFF -> PlaybackState.REPEAT_MODE_ALL
                        PlaybackState.REPEAT_MODE_ALL -> PlaybackState.REPEAT_MODE_ONE
                        else -> PlaybackState.REPEAT_MODE_OFF
                    }
                    p.repeatMode = mapAppRepeatToPlayer(nextAppRepeat)
                    sessionManager.saveRepeatMode(nextAppRepeat)
                    MusicWidgetProvider.updatePlaybackControlsState(
                        this@MusicPlayerService,
                        p.shuffleModeEnabled,
                        nextAppRepeat
                    )
                    if (!p.isPlaying) clearBootstrapForeground(stopForegroundIfNotPlaying = true)
                    return@launch
                }
            }

            if (p.mediaItemCount == 0) {
                val (tracks, startIndex, startPosMs) = withContext(Dispatchers.IO) {
                    loadColdStartWidgetQueue()
                }
                if (tracks.isEmpty()) {
                    clearBootstrapForeground(stopForegroundIfNotPlaying = true)
                    return@launch
                }
                val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)
                val targetTrack = tracks[safeIndex]
                val safePos = if (!targetTrack.isLiveStream && startPosMs > 1000L) startPosMs else 0L
                p.setMediaItems(tracks.map { it.toMediaItem() }, safeIndex, safePos)
                indexPlayerMediaItems(p)
                p.prepare()
                if (action == ACTION_WIDGET_NEXT && p.hasNextMediaItem()) {
                    p.seekToNextMediaItem()
                } else if (action == ACTION_WIDGET_PREV && p.hasPreviousMediaItem()) {
                    p.seekToPreviousMediaItem()
                }
                p.play()
                syncWidgetFromPlayer(p)
                return@launch
            }

            when (action) {
                ACTION_WIDGET_PLAY_PAUSE -> {
                    if (p.isPlaying) {
                        btResumeGuard.onManualPause()
                        p.pause()
                        clearBootstrapForeground(stopForegroundIfNotPlaying = true)
                    } else {
                        p.play()
                    }
                }
                ACTION_WIDGET_NEXT -> {
                    when {
                        p.hasNextMediaItem() -> {
                            p.seekToNextMediaItem()
                            p.play()
                        }
                        p.repeatMode == Player.REPEAT_MODE_ALL && p.mediaItemCount > 0 -> {
                            p.seekTo(0, 0L)
                            p.play()
                        }
                        sessionManager.getAutoplayEnabled() -> extendQueueInService(p, advanceImmediately = true)
                        !p.isPlaying -> clearBootstrapForeground(stopForegroundIfNotPlaying = true)
                    }
                }
                ACTION_WIDGET_PREV -> {
                    when {
                        p.currentPosition > 3_500L -> p.seekTo(0L)
                        p.hasPreviousMediaItem() -> {
                            p.seekToPreviousMediaItem()
                            p.play()
                        }
                        else -> {
                            p.seekTo(0L)
                            p.play()
                        }
                    }
                }
            }
        }
    }

    private suspend fun loadColdStartWidgetQueue(): Triple<List<AudioTrack>, Int, Long> {
        val db = AppDatabase.getDatabase(this)
        val cachedDownloaded = runCatching {
            db.cachedTrackDao().getDownloadedTracksSync().filter { it.hasValidDownloadedFile() }
        }.getOrDefault(emptyList())

        fun enrichIfLocal(track: AudioTrack): AudioTrack {
            return if (track.isLocal || track.id.startsWith("local_")) {
                TrackDownloadManager.enrichLocalTrackWithCachedArtwork(track, cachedDownloaded).first
            } else {
                track
            }
        }

        // 1. Saved playback queue & resume position
        val savedSession = runCatching {
            SessionManager.getInstance(this).getLastPlaybackSession()
        }.getOrNull()
        if (savedSession != null && savedSession.queue.isNotEmpty()) {
            return Triple(
                savedSession.queue.map { enrichIfLocal(it) },
                savedSession.startIndex.coerceIn(0, savedSession.queue.lastIndex),
                savedSession.positionMs.coerceAtLeast(0L)
            )
        }

        // 2. Recent play history
        val history = runCatching {
            db.playHistoryDao().getRecentHistory(25).firstOrNull()
                .orEmpty()
                .distinctBy { it.trackId }
                .filter { it.audioUrl.isNotBlank() }
                .map { enrichIfLocal(it.toAudioTrack()) }
        }.getOrDefault(emptyList())
        if (history.isNotEmpty()) {
            return Triple(history, 0, 0L)
        }

        // 3. Favorites
        val favorites = runCatching {
            db.favoriteTrackDao().getAllFavorites().firstOrNull()
                .orEmpty()
                .filter { it.audioUrl.isNotBlank() }
                .map { enrichIfLocal(it.toAudioTrack()) }
        }.getOrDefault(emptyList())
        if (favorites.isNotEmpty()) {
            return Triple(favorites, 0, 0L)
        }

        // 4. Downloaded offline tracks
        if (cachedDownloaded.isNotEmpty()) {
            return Triple(cachedDownloaded.map { it.toAudioTrack() }, 0, 0L)
        }

        // 5. Device MediaStore tracks
        val localTracks = runCatching {
            LocalAudioScanner(this).getLocalAudioTracks().map { enrichIfLocal(it) }
        }.getOrDefault(emptyList())
        if (localTracks.isNotEmpty()) {
            return Triple(localTracks, 0, 0L)
        }

        // 6. Last track stored in widget prefs
        val sp = applicationContext.getSharedPreferences("music_player_widget_state", MODE_PRIVATE)
        val savedId = sp.getString("track_id", null)
        val savedUrl = sp.getString("audio_url", null)
        if (!savedId.isNullOrBlank() && !savedUrl.isNullOrBlank()) {
            val track = AudioTrack(
                id = savedId,
                title = sp.getString("title", null).orEmpty(),
                artist = sp.getString("artist", null).orEmpty(),
                audioUrl = savedUrl,
                artworkUrl = sp.getString("artwork", null),
                isLocal = savedUrl.startsWith("content://") || savedUrl.startsWith("file://"),
                isLiveStream = sp.getBoolean("is_live", false)
            )
            return Triple(listOf(enrichIfLocal(track)), 0, 0L)
        }
        return Triple(emptyList(), 0, 0L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (val act = intent?.action) {
            ACTION_WIDGET_PLAY_PAUSE,
            ACTION_WIDGET_NEXT,
            ACTION_WIDGET_PREV,
            ACTION_WIDGET_SHUFFLE,
            ACTION_WIDGET_REPEAT -> {
                if (!isAuthorizedWidgetIntent(intent)) {
                    Log.w("MusicPlayerService", "Rejected unauthorized service intent action=$act")
                    return super.onStartCommand(intent, flags, startId)
                }
                ensureBootstrapForeground()
                handleWidgetAction(act)
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        activeInstance = null
        inFlightFallbackIds.clear()
        stopWidgetProgressLoop()
        widgetSyncJob?.cancel()
        widgetSyncJob = null
        bootstrapClearJob?.cancel()
        bootstrapClearJob = null
        serviceAutoplayJob?.cancel()
        serviceAutoplayJob = null
        hasBootstrapForeground = false
        btReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Throwable) {}
            btReceiver = null
        }
        // Cancel all pending AudioEffects coroutines before releasing player
        serviceScope.cancel()
        AudioEffectsManager.release()
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        // C2 FIX: Release SimpleCache to free SQLite lock and prevent crash on restart
        AudioCacheManager.releaseCache()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    private fun isResolvedSoundCloudUri(uriStr: String): Boolean {
        return uriStr.contains("playback.media-streaming.soundcloud.cloud", ignoreCase = true) ||
            uriStr.contains("cf-hls-media.sndcdn.com", ignoreCase = true) ||
            uriStr.contains("cf-media.sndcdn.com", ignoreCase = true) ||
            uriStr.contains("googlevideo.com", ignoreCase = true) ||
            uriStr.contains(".m3u8", ignoreCase = true)
    }

    private fun applyResolvedSoundCloudStream(
        item: MediaItem,
        resolved: SoundCloudExtractorService.ResolvedSoundCloudStream
    ): MediaItem {
        return when (resolved) {
            is SoundCloudExtractorService.ResolvedSoundCloudStream.Hls -> item.buildUpon()
                .setUri(Uri.parse(resolved.playlistUrl))
                .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                .setCustomCacheKey(null)
                .build()
            is SoundCloudExtractorService.ResolvedSoundCloudStream.Progressive -> item.buildUpon()
                .setUri(Uri.parse(resolved.streamUrl))
                .setMimeType(null)
                .setCustomCacheKey(resolved.cacheKey)
                .build()
        }
    }

    private fun resolveSoundCloudMediaItemSync(item: MediaItem): MediaItem {
        if (!item.mediaId.startsWith("soundcloud_")) return item
        val uriStr = item.localConfiguration?.uri?.toString().orEmpty()
        if (uriStr.startsWith("file://") || uriStr.startsWith("content://") || isResolvedSoundCloudUri(uriStr)) {
            return item
        }

        // Check offline file first across all supported audio extensions
        val safeBase = item.mediaId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val offlineDir = TrackDownloadManager.getOfflineTracksDirectory(this)
        val offlineFile = listOf(".mp3", ".m4a", ".webm", ".ogg", ".flac", ".wav")
            .map { File(offlineDir, "$safeBase$it") }
            .firstOrNull { it.exists() && it.length() >= 51_200L }
        if (offlineFile != null) {
            return item.buildUpon()
                .setUri(Uri.fromFile(offlineFile))
                .setMimeType(null)
                .build()
        }
        val db = try { AppDatabase.getDatabase(this) } catch (_: Exception) { null }
        val cachedEntity = try { db?.cachedTrackDao()?.getTrackByIdDirect(item.mediaId) } catch (_: Exception) { null }
        if (cachedEntity?.localFilePath != null) {
            val deviceFile = File(cachedEntity.localFilePath)
            if (deviceFile.exists() && deviceFile.length() >= 51_200L) {
                return item.buildUpon()
                    .setUri(Uri.fromFile(deviceFile))
                    .setMimeType(null)
                    .build()
            }
        }

        val indexed = mediaMetadataIndex[item.mediaId]
        val title = item.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() }
            ?: cachedEntity?.title?.takeIf { it.isNotBlank() }
            ?: indexed?.first.orEmpty()
        val artist = item.mediaMetadata.artist?.toString()?.takeIf { it.isNotBlank() }
            ?: cachedEntity?.artist?.takeIf { it.isNotBlank() }
            ?: indexed?.second.orEmpty()

        val resolved = SoundCloudExtractorService.resolvePlayableStreamSync(
            trackIdOrMediaId = item.mediaId,
            title = title,
            artist = artist,
            fallbackBackendUrl = uriStr.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        ) ?: return item

        return applyResolvedSoundCloudStream(item, resolved)
    }

    private fun probeStreamUri(url: String): StreamProbeResult {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return StreamProbeResult.PLAYABLE_PROGRESSIVE
        }
        val now = System.currentTimeMillis()
        getCachedProbeResult(url, now)?.let { return it }
        val result = try {
            val client = NetworkClient.getExternalOkHttpClient(this).newBuilder()
                .connectTimeout(3000, java.util.concurrent.TimeUnit.MILLISECONDS)
                .readTimeout(3000, java.util.concurrent.TimeUnit.MILLISECONDS)
                .followRedirects(true)
                .build()
            val request = okhttp3.Request.Builder()
                .url(url)
                .get()
                .header("Range", "bytes=0-4095")
                .build()
            client.newCall(request).execute().use { response ->
                val contentType = response.header("Content-Type")
                val headBytes = response.body?.source()?.let { source ->
                    source.request(4096)
                    val available = minOf(source.buffer.size, 4096L).toInt()
                    if (available > 0) source.buffer.clone().readByteArray(available.toLong()) else ByteArray(0)
                } ?: ByteArray(0)
                val initial = classifyStreamResponse(response.code, contentType, headBytes)
                if (initial == StreamProbeResult.PLAYABLE_HLS) {
                    val playlistText = String(headBytes, Charsets.UTF_8)
                    val validation = HlsManifestValidator.validateManifest(
                        playlistText = playlistText,
                        baseUrl = response.request.url.toString(),
                        fetchVariant = { variantUrl ->
                            runCatching {
                                client.newCall(okhttp3.Request.Builder().url(variantUrl).get().build())
                                    .execute()
                                    .use { vResp ->
                                        if (!vResp.isSuccessful) null
                                        else vResp.body?.let { body ->
                                            com.musicplayer.android.core.network.BoundedHttpReader
                                                .readBytesLimited(body, 512L * 1024L)
                                                ?.toString(Charsets.UTF_8)
                                        }
                                    }
                            }.getOrNull()
                        }
                    )
                    if (validation == HlsManifestValidator.HlsValidationResult.ENCRYPTED_DRM ||
                        validation == HlsManifestValidator.HlsValidationResult.INVALID
                    ) {
                        StreamProbeResult.UNPLAYABLE
                    } else {
                        StreamProbeResult.PLAYABLE_HLS
                    }
                } else {
                    initial
                }
            }
        } catch (_: Exception) {
            StreamProbeResult.UNPLAYABLE
        }
        streamProbeCache[url] = result to now
        return result
    }

    private fun isStreamUriPlayable(url: String): Boolean {
        return probeStreamUri(url) == StreamProbeResult.PLAYABLE_PROGRESSIVE
    }
}
