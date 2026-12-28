package com.musicplayer.android.core.audio

import android.util.Log
import androidx.media3.common.MediaItem
import com.musicplayer.android.core.network.SoundCloudTrackDto
import com.musicplayer.android.core.online.NewPipeDownloader
import com.musicplayer.android.core.online.YouTubeExtractorService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Direct client-side SoundCloud API v2 extractor.
 *
 * Resolves SoundCloud searches and playable streams directly from the Android device's
 * residential/cellular IP — eliminating datacenter IP rate-limits (HTTP 429/404) on the
 * backend proxy, rejecting 30-second Go+ SNIP previews and SAMPLE-AES FairPlay DRM
 * manifests before ExoPlayer builds a MediaSource, and falling back transparently to
 * full-track YouTube audio when a track is restricted on SoundCloud.
 */
object SoundCloudExtractorService {
    private const val TAG = "SoundCloudExtractor"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
    private const val CLIENT_ID_TTL_MS = 12L * 60L * 60L * 1000L
    private const val STREAM_CACHE_TTL_MS = 25L * 60L * 1000L
    private const val MAX_STREAM_CACHE_SIZE = 150
    private const val SEARCH_CACHE_TTL_MS = 10L * 60L * 1000L
    private const val MAX_SEARCH_CACHE_SIZE = 30

    private val json = Json { ignoreUnknownKeys = true }
    private val scriptUrlRegex = Regex("""https://[a-zA-Z0-9.\-_/]+\.js""")
    private val clientIdRegex = Regex("""client_id\s*:\s*"([a-zA-Z0-9]{32})"""")

    private val clientIdLock = Any()
    @Volatile private var cachedClientId: String? = null
    @Volatile private var clientIdExpiresAtMs: Long = 0L

    private data class CachedScStream(val stream: ResolvedSoundCloudStream, val expiresAtMs: Long)
    private val streamCache = ConcurrentHashMap<String, CachedScStream>()

    private data class CachedSearch(val tracks: List<SoundCloudTrackDto>, val timestampMs: Long)
    private val searchCacheLock = Any()
    private val searchCache = object : LinkedHashMap<String, CachedSearch>(MAX_SEARCH_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedSearch>?): Boolean {
            return size > MAX_SEARCH_CACHE_SIZE
        }
    }

    private val prefetchJob = SupervisorJob()
    private val prefetchScope = CoroutineScope(Dispatchers.IO + prefetchJob)
    private val prefetchSemaphore = Semaphore(2)

    private val httpClient: OkHttpClient by lazy {
        NewPipeDownloader.sharedClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val probeClient: OkHttpClient by lazy {
        NewPipeDownloader.sharedClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    sealed class ResolvedSoundCloudStream {
        data class Hls(val playlistUrl: String) : ResolvedSoundCloudStream()
        data class Progressive(val streamUrl: String, val cacheKey: String) : ResolvedSoundCloudStream()
    }

    fun getCachedStream(trackIdOrMediaId: String): ResolvedSoundCloudStream? {
        val cleanId = cleanTrackId(trackIdOrMediaId) ?: return null
        val cached = streamCache[cleanId] ?: return null
        return if (System.currentTimeMillis() < cached.expiresAtMs) cached.stream else {
            streamCache.remove(cleanId)
            null
        }
    }

    fun invalidateStream(trackIdOrMediaId: String) {
        val cleanId = cleanTrackId(trackIdOrMediaId) ?: return
        streamCache.remove(cleanId)
    }

    fun invalidateClientId() {
        synchronized(clientIdLock) {
            cachedClientId = null
            clientIdExpiresAtMs = 0L
        }
    }

    fun trimMemory() {
        synchronized(searchCacheLock) {
            searchCache.clear()
        }
        val now = System.currentTimeMillis()
        val it = streamCache.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.expiresAtMs <= now) it.remove()
        }
    }

    private fun cleanTrackId(raw: String?): String? {
        val id = raw?.trim()?.removePrefix("soundcloud_")?.trim()
        return id?.takeIf { it.isNotEmpty() }
    }

    private fun putStreamInCache(cleanId: String, stream: ResolvedSoundCloudStream) {
        if (streamCache.size >= MAX_STREAM_CACHE_SIZE) {
            val now = System.currentTimeMillis()
            val it = streamCache.entries.iterator()
            while (it.hasNext()) {
                if (now >= it.next().value.expiresAtMs) it.remove()
            }
            if (streamCache.size >= MAX_STREAM_CACHE_SIZE) {
                streamCache.keys.take(streamCache.size - MAX_STREAM_CACHE_SIZE + 1).forEach {
                    streamCache.remove(it)
                }
            }
        }
        streamCache[cleanId] = CachedScStream(stream, System.currentTimeMillis() + STREAM_CACHE_TTL_MS)
    }

    private fun buildRequest(url: String, rangeHeader: String? = null): Request {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Origin", "https://soundcloud.com")
            .header("Referer", "https://soundcloud.com/")
        if (!rangeHeader.isNullOrBlank()) {
            builder.header("Range", rangeHeader)
        }
        return builder.build()
    }

    internal fun getClientIdSync(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            val existing = cachedClientId
            if (!existing.isNullOrBlank() && now < clientIdExpiresAtMs) {
                return existing
            }
        }
        synchronized(clientIdLock) {
            val nowLocked = System.currentTimeMillis()
            if (!forceRefresh) {
                val existing = cachedClientId
                if (!existing.isNullOrBlank() && nowLocked < clientIdExpiresAtMs) {
                    return existing
                }
            }
            return try {
                val html = httpClient.newCall(buildRequest("https://soundcloud.com")).execute().use { resp ->
                    if (!resp.isSuccessful) return null
                    resp.body?.string().orEmpty()
                }
                val scriptUrls = scriptUrlRegex.findAll(html).map { it.value }.toList().distinct()
                var found: String? = null
                for (i in scriptUrls.size - 1 downTo 0) {
                    val scriptUrl = scriptUrls[i]
                    try {
                        val js = httpClient.newCall(buildRequest(scriptUrl)).execute().use { resp ->
                            if (!resp.isSuccessful) return@use ""
                            resp.body?.string().orEmpty()
                        }
                        val match = clientIdRegex.find(js)
                        if (match != null) {
                            found = match.groupValues[1]
                            break
                        }
                    } catch (_: Exception) {
                        // Try previous script bundle
                    }
                }
                if (!found.isNullOrBlank()) {
                    cachedClientId = found
                    clientIdExpiresAtMs = System.currentTimeMillis() + CLIENT_ID_TTL_MS
                    Log.i(TAG, "Scraped fresh SoundCloud client_id")
                }
                found
            } catch (e: Exception) {
                Log.w(TAG, "Failed to scrape SoundCloud client_id: ${e.message}")
                null
            }
        }
    }

    /**
     * Direct client-side SoundCloud track search.
     */
    suspend fun search(query: String, limit: Int = 20): List<SoundCloudTrackDto> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        val safeLimit = limit.coerceIn(1, 50)
        val cacheKey = "${trimmed.lowercase()}_$safeLimit"
        val now = System.currentTimeMillis()

        synchronized(searchCacheLock) {
            searchCache[cacheKey]?.let { cached ->
                if (now - cached.timestampMs < SEARCH_CACHE_TTL_MS) {
                    return@withContext cached.tracks
                }
            }
        }

        try {
            var clientId = getClientIdSync() ?: return@withContext emptyList()
            val encodedQuery = URLEncoder.encode(trimmed, "UTF-8")
            var url = "https://api-v2.soundcloud.com/search/tracks?q=$encodedQuery&client_id=$clientId&limit=$safeLimit"

            var bodyText = executeApiGet(url, onAuthError = {
                invalidateClientId()
                val refreshed = getClientIdSync(forceRefresh = true)
                if (refreshed != null) {
                    clientId = refreshed
                    url = "https://api-v2.soundcloud.com/search/tracks?q=$encodedQuery&client_id=$clientId&limit=$safeLimit"
                    url
                } else null
            }) ?: return@withContext emptyList()

            val root = json.parseToJsonElement(bodyText)
            val collection = when (root) {
                is JsonArray -> root
                is JsonObject -> root["collection"] as? JsonArray ?: JsonArray(emptyList())
                else -> JsonArray(emptyList())
            }

            val result = mutableListOf<SoundCloudTrackDto>()
            for (elem in collection) {
                val obj = elem as? JsonObject ?: continue
                parseTrackDto(obj)?.let { result.add(it) }
            }

            if (result.isNotEmpty()) {
                synchronized(searchCacheLock) {
                    searchCache[cacheKey] = CachedSearch(result, System.currentTimeMillis())
                }
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Client SoundCloud search failed for '$trimmed': ${e.message}")
            emptyList()
        }
    }

    private fun executeApiGet(initialUrl: String, onAuthError: () -> String?): String? {
        httpClient.newCall(buildRequest(initialUrl)).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) {
                val retryUrl = onAuthError() ?: return null
                httpClient.newCall(buildRequest(retryUrl)).execute().use { retryResp ->
                    return if (retryResp.isSuccessful) retryResp.body?.string() else null
                }
            }
            return if (resp.isSuccessful) resp.body?.string() else null
        }
    }

    internal fun parseTrackDto(track: JsonObject): SoundCloudTrackDto? {
        val id = track.stringOrNull("id")?.takeIf { it.isNotBlank() } ?: return null
        val title = track.stringOrNull("title")?.takeIf { it.isNotBlank() } ?: return null

        val streamable = track["streamable"]?.let { (it as? JsonPrimitive)?.booleanOrNull }
        if (streamable == false) return null

        val policy = track.stringOrNull("policy")
        if (policy.equals("BLOCK", ignoreCase = true)) return null

        val user = track["user"] as? JsonObject
        val artist = user?.stringOrNull("username")?.takeIf { it.isNotBlank() }
            ?: user?.stringOrNull("full_name").orEmpty()
        val avatarUrl = user?.stringOrNull("avatar_url")
        val rawArtwork = track.stringOrNull("artwork_url") ?: avatarUrl
        val artwork = rawArtwork?.replace("-large.", "-t500x500.")

        val dur = track.longOrNull("duration")
        val fullDur = track.longOrNull("full_duration")
        val effectiveDurationMs = when {
            fullDur != null && (dur == null || fullDur > dur) -> fullDur
            dur != null -> dur
            else -> null
        }

        return SoundCloudTrackDto(
            source = "soundcloud",
            externalId = id,
            title = title,
            artist = artist,
            artworkUrl = artwork,
            durationMs = effectiveDurationMs,
            genre = track.stringOrNull("genre"),
            soundCloudUrl = track.stringOrNull("permalink_url"),
            streamUrl = "/api/soundcloud/tracks/$id/stream"
        )
    }

    /**
     * Resolves a SoundCloud track directly into a verified, playable stream BEFORE
     * ExoPlayer constructs a MediaSource.
     *
     * Priority:
     * 1. Direct SoundCloud API v2 un-snipped progressive stream
     * 2. Direct SoundCloud API v2 un-snipped, unencrypted HLS (.m3u8) verified free of #EXT-X-KEY
     * 3. Backend proxy stream (only if direct API failed due to network/client_id, not restriction)
     * 4. Full-track YouTube audio fallback (for SNIP 30s Go+ previews, SAMPLE-AES DRM, BLOCK, 404)
     */
    fun resolvePlayableStreamSync(
        trackIdOrMediaId: String,
        title: String,
        artist: String,
        fallbackBackendUrl: String? = null,
        allowYoutubeFallback: Boolean = true
    ): ResolvedSoundCloudStream? {
        val cleanId = cleanTrackId(trackIdOrMediaId) ?: return null
        getCachedStream(cleanId)?.let { return it }

        var effectiveTitle = title.trim()
        var effectiveArtist = artist.trim()
        var isRestrictedOnSoundCloud = false
        var directApiSucceeded = false

        // 1. Direct SoundCloud API v2 resolution
        try {
            var clientId = getClientIdSync()
            if (!clientId.isNullOrBlank()) {
                val trackUrl = "https://api-v2.soundcloud.com/tracks/$cleanId?client_id=$clientId"
                val trackBody = executeApiGet(trackUrl, onAuthError = {
                    invalidateClientId()
                    val refreshed = getClientIdSync(forceRefresh = true)
                    if (refreshed != null) {
                        clientId = refreshed
                        "https://api-v2.soundcloud.com/tracks/$cleanId?client_id=$clientId"
                    } else null
                })

                if (!trackBody.isNullOrBlank()) {
                    directApiSucceeded = true
                    val trackObj = json.parseToJsonElement(trackBody) as? JsonObject
                    if (trackObj != null) {
                        if (effectiveTitle.isBlank()) {
                            effectiveTitle = trackObj.stringOrNull("title").orEmpty()
                        }
                        if (effectiveArtist.isBlank()) {
                            val userObj = trackObj["user"] as? JsonObject
                            effectiveArtist = userObj?.stringOrNull("username").orEmpty()
                        }

                        val policy = trackObj.stringOrNull("policy").orEmpty()
                        val streamable = trackObj["streamable"]?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: true
                        val transcodings = (trackObj["media"] as? JsonObject)?.get("transcodings") as? JsonArray

                        val restricted = policy.equals("BLOCK", ignoreCase = true) ||
                            policy.equals("SNIP", ignoreCase = true) ||
                            !streamable

                        if (restricted) {
                            isRestrictedOnSoundCloud = true
                            Log.i(TAG, "SoundCloud track $cleanId is restricted (policy=$policy, streamable=$streamable); using full-track fallback")
                        } else if (transcodings != null && transcodings.isNotEmpty()) {
                            val candidates = parsePlayableTranscodings(transcodings)
                            if (candidates.isEmpty()) {
                                isRestrictedOnSoundCloud = true
                                Log.i(TAG, "SoundCloud track $cleanId has only snipped/encrypted transcodings; using full-track fallback")
                            } else {
                                // Try progressive first
                                for (cand in candidates.filter { it.isProgressive }) {
                                    val resolvedUrl = resolveTranscodingUrl(cand.url, clientId!!)
                                    if (!resolvedUrl.isNullOrBlank() && !resolvedUrl.contains(".m3u8", ignoreCase = true)) {
                                        val result = ResolvedSoundCloudStream.Progressive(resolvedUrl, "soundcloud_$cleanId")
                                        putStreamInCache(cleanId, result)
                                        return result
                                    }
                                }
                                // Try unencrypted HLS ordered by quality
                                for (cand in candidates.filter { !it.isProgressive }.sortedByDescending { it.qualityRank }) {
                                    val m3u8Url = resolveTranscodingUrl(cand.url, clientId!!) ?: continue
                                    if (isUnencryptedHlsManifest(m3u8Url)) {
                                        val result = ResolvedSoundCloudStream.Hls(m3u8Url)
                                        putStreamInCache(cleanId, result)
                                        return result
                                    }
                                }
                                isRestrictedOnSoundCloud = true
                            }
                        } else {
                            isRestrictedOnSoundCloud = true
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct SoundCloud resolve failed for $cleanId: ${e.message}")
        }

        // 2. Backend fallback ONLY if direct API failed (network/client_id), NOT if track is restricted/DRM/SNIP
        if (!isRestrictedOnSoundCloud && !directApiSucceeded &&
            !fallbackBackendUrl.isNullOrBlank() &&
            (fallbackBackendUrl.startsWith("http://") || fallbackBackendUrl.startsWith("https://"))
        ) {
            probeBackendStream(fallbackBackendUrl, cleanId)?.let { probed ->
                putStreamInCache(cleanId, probed)
                return probed
            }
        }

        // 3. Full-track YouTube fallback
        if (allowYoutubeFallback && effectiveTitle.isNotBlank()) {
            try {
                val ytCandidates = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
                    YouTubeExtractorService.searchForFallback(effectiveTitle, effectiveArtist, limit = 5)
                }
                for (cand in ytCandidates) {
                    val ytUrl = YouTubeExtractorService.resolveAudioStreamUrlSync(cand.externalId)
                    if (!ytUrl.isNullOrBlank()) {
                        val result = ResolvedSoundCloudStream.Progressive(ytUrl, "youtube_${cand.externalId}")
                        putStreamInCache(cleanId, result)
                        Log.i(TAG, "Resolved full-track YouTube fallback for SoundCloud $cleanId ('$effectiveArtist - $effectiveTitle')")
                        return result
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "YouTube fallback failed for SoundCloud $cleanId: ${e.message}")
            }
        }

        return null
    }

    internal data class TranscodingCandidate(
        val url: String,
        val isProgressive: Boolean,
        val qualityRank: Int
    )

    internal fun parsePlayableTranscodings(transcodings: JsonArray): List<TranscodingCandidate> {
        val result = mutableListOf<TranscodingCandidate>()
        for (elem in transcodings) {
            val obj = elem as? JsonObject ?: continue
            val url = obj.stringOrNull("url")?.takeIf { it.isNotBlank() } ?: continue
            val snipped = obj["snipped"]?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: false
            if (snipped || url.contains("/preview/", ignoreCase = true)) continue

            val preset = obj.stringOrNull("preset").orEmpty().lowercase()
            val protocol = (obj["format"] as? JsonObject)?.stringOrNull("protocol").orEmpty().lowercase()
            val mime = (obj["format"] as? JsonObject)?.stringOrNull("mime_type").orEmpty().lowercase()

            if (protocol.contains("encrypted") || url.contains("encrypted", ignoreCase = true)) continue

            val isProgressive = protocol == "progressive"
            val isHls = protocol.contains("hls")
            if (!isProgressive && !isHls) continue

            // Skip abr_sq adaptive master playlists when direct single-bitrate AAC/OPUS/MP3 exists
            val rank = when {
                preset.contains("aac_160") || preset.contains("aac_256") -> 100
                preset.contains("opus") -> 90
                preset.contains("aac_96") -> 80
                preset.contains("mp3") || mime.contains("mpeg") -> 70
                preset.contains("abr") -> 20
                else -> 50
            }
            result.add(TranscodingCandidate(url, isProgressive, rank))
        }
        return result
    }

    private fun resolveTranscodingUrl(transcodingUrl: String, clientId: String): String? {
        return try {
            val separator = if (transcodingUrl.contains("?")) "&" else "?"
            val fullUrl = "$transcodingUrl${separator}client_id=$clientId"
            httpClient.newCall(buildRequest(fullUrl)).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return null
                val obj = json.parseToJsonElement(body) as? JsonObject ?: return null
                obj.stringOrNull("url")?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to resolve transcoding URL: ${e.message}")
            null
        }
    }

    internal fun isUnencryptedHlsManifest(m3u8Url: String): Boolean {
        return try {
            probeClient.newCall(buildRequest(m3u8Url)).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val body = resp.body?.string().orEmpty()
                val trimmed = body.trimStart()
                trimmed.startsWith("#EXTM3U") &&
                    !trimmed.contains("#EXT-X-KEY", ignoreCase = true) &&
                    (trimmed.contains("http://") || trimmed.contains("https://"))
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun probeBackendStream(backendUrl: String, cleanId: String): ResolvedSoundCloudStream? {
        return try {
            probeClient.newCall(buildRequest(backendUrl, rangeHeader = "bytes=0-4096")).execute().use { resp ->
                if (resp.code !in 200..206) return@use null
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                val body = resp.body?.source()?.let { source ->
                    source.request(4096)
                    source.buffer.clone().readUtf8(minOf(source.buffer.size, 4096L))
                }.orEmpty()
                val trimmed = body.trimStart()
                when {
                    ct.contains("mpegurl") || trimmed.startsWith("#EXTM3U") -> {
                        if (trimmed.contains("#EXT-X-KEY", ignoreCase = true)) null
                        else ResolvedSoundCloudStream.Hls(backendUrl)
                    }
                    ct.contains("audio/") && !ct.contains("text/") && !ct.contains("json") -> {
                        ResolvedSoundCloudStream.Progressive(backendUrl, "soundcloud_$cleanId")
                    }
                    else -> null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Pre-resolves upcoming SoundCloud items in the queue so track skipping feels instantaneous.
     */
    fun prefetchMediaItems(items: List<MediaItem>) {
        val candidates = items
            .filter { it.mediaId.startsWith("soundcloud_") }
            .distinctBy { it.mediaId }
            .take(3)
        if (candidates.isEmpty()) return

        prefetchScope.launch {
            for (item in candidates) {
                if (getCachedStream(item.mediaId) != null) continue
                val uriStr = item.localConfiguration?.uri?.toString().orEmpty()
                if (uriStr.startsWith("file://") || uriStr.startsWith("content://")) continue
                val title = item.mediaMetadata.title?.toString().orEmpty()
                val artist = item.mediaMetadata.artist?.toString().orEmpty()
                launch {
                    prefetchSemaphore.withPermit {
                        try {
                            resolvePlayableStreamSync(item.mediaId, title, artist, uriStr.ifBlank { null })
                        } catch (e: Exception) {
                            Log.w(TAG, "Prefetch failed for ${item.mediaId}: ${e.message}")
                        }
                    }
                }
            }
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val elem: JsonElement = this[key] ?: return null
        return (elem as? JsonPrimitive)?.contentOrNull
    }

    private fun JsonObject.longOrNull(key: String): Long? {
        val elem: JsonElement = this[key] ?: return null
        return (elem as? JsonPrimitive)?.longOrNull
    }
}
