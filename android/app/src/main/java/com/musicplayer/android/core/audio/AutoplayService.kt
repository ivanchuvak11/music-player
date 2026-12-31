package com.musicplayer.android.core.audio

import android.net.Uri
import android.util.Log
import com.musicplayer.android.core.network.MusicApiService
import com.musicplayer.android.core.network.ServerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import com.musicplayer.android.core.online.YouTubeExtractorService

/**
 * AutoplayService — Multi-Source Contextual & Semantic Music Similarity.
 *
 * Combines:
 *  1. YouTube: Deep neural sidebar recommendations (Related Streams via NewPipe) + clean song search.
 *  2. SoundCloud: Contextual and artist-level search via ASP.NET backend.
 *  3. Intelligent metadata normalization: strips video suffixes ("Official Video", "Lyrics", "ft.").
 *  4. Harmonious interleaving: alternates YouTube and SoundCloud tracks with source tagging.
 *  5. Background stream prefetching for top tracks for 0ms start latency.
 */
object AutoplayService {

    private const val TAG = "AutoplayService"
    private const val MAX_SIMILAR_CACHE_ENTRIES = 40
    private const val SIMILAR_CACHE_TTL_MS = 15L * 60L * 1000L

    private data class CachedSimilarTracks(val tracks: List<AudioTrack>, val cachedAtMs: Long)

    private val similarCacheLock = Any()
    private val contextualSimilarCache = object : LinkedHashMap<String, CachedSimilarTracks>(
        MAX_SIMILAR_CACHE_ENTRIES,
        0.75f,
        true
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, CachedSimilarTracks>?
        ): Boolean = size > MAX_SIMILAR_CACHE_ENTRIES
    }

    internal fun putContextualCacheForTesting(
        key: String,
        tracks: List<AudioTrack>,
        cachedAtMs: Long = System.currentTimeMillis()
    ) {
        synchronized(similarCacheLock) {
            contextualSimilarCache[key] = CachedSimilarTracks(tracks, cachedAtMs)
        }
    }

    internal fun getFilteredContextualCache(
        cacheKey: String,
        existingIds: Set<String>,
        nowMs: Long = System.currentTimeMillis()
    ): List<AudioTrack>? {
        val entry = synchronized(similarCacheLock) {
            contextualSimilarCache[cacheKey]
        } ?: return null
        if (nowMs - entry.cachedAtMs >= SIMILAR_CACHE_TTL_MS) {
            synchronized(similarCacheLock) {
                contextualSimilarCache.remove(cacheKey)
            }
            return null
        }
        return entry.tracks.filter { track ->
            UnplayableTrackRegistry.isTrackDisplayable(track) && track.id !in existingIds
        }
    }

    fun clearCache() {
        synchronized(similarCacheLock) {
            contextualSimilarCache.clear()
        }
    }

    /**
     * Extracts clean artist and title by removing noisy video suffixes, features, and bracketed tags.
     */
    fun extractCleanMetadata(track: AudioTrack): Pair<String, String> {
        val noiseRegex = Regex("""\s*[\(\[\{]?(?:official\s*(?:video|audio|music\s*video|clip)?|lyrics|hd|4k|hq|visualizer|remastered|extended|mix)[\)\]\}]?""", RegexOption.IGNORE_CASE)
        val featRegex = Regex("""\s*(?:feat\.|ft\.|featuring).*""", RegexOption.IGNORE_CASE)

        var cleanTitle = track.title
            .replace(noiseRegex, "")
            .replace(featRegex, "")
            .trim()

        if (cleanTitle.contains(" - ")) {
            val parts = cleanTitle.split(" - ", limit = 2)
            if (parts.size == 2 && parts[1].isNotBlank()) {
                cleanTitle = parts[1].trim()
            }
        }

        var cleanArtist = track.artist
            .replace(Regex("""\s*-\s*Topic""", RegexOption.IGNORE_CASE), "")
            .replace(featRegex, "")
            .removePrefix("YouTube").trim()
            .removePrefix("-").trim()

        if (cleanArtist.isBlank()) cleanArtist = "Music"
        if (cleanTitle.isBlank()) cleanTitle = track.title

        return cleanArtist to cleanTitle
    }

    /**
     * Normalized track title key used to prevent re-playing the same song across different sources (e.g. local vs YouTube).
     */
    fun buildTitleKey(title: String): String {
        val noiseRegex = Regex("""\s*[\(\[\{]?(?:official\s*(?:video|audio|music\s*video|clip)?|lyric\s*video|lyrics|hd|4k|hq|visualizer|remastered|extended|mix)[\)\]\}]?""", RegexOption.IGNORE_CASE)
        val featRegex = Regex("""\s*(?:feat\.|ft\.|featuring).*""", RegexOption.IGNORE_CASE)
        var clean = title
            .replace(noiseRegex, "")
            .replace(featRegex, "")
            .trim()
        if (clean.contains(" - ")) {
            val parts = clean.split(" - ", limit = 2)
            if (parts.size == 2 && parts[1].isNotBlank()) {
                clean = parts[1].trim()
            }
        }
        return clean.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }

    /**
     * Canonical normalized artist|title signature for cross-source deduplication in Autoplay.
     */
    fun buildTrackSignature(artist: String, title: String): String {
        val sig = PlaybackQueueDeduplicator.buildCompositionSignature(artist, title)
        if (sig.isNotBlank()) return sig
        val cleanTitleKey = buildTitleKey(title)
        val cleanArtistKey = artist
            .replace(Regex("""\s*-\s*Topic""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*(?:feat\.|ft\.|featuring).*""", RegexOption.IGNORE_CASE), "")
            .removePrefix("YouTube")
            .lowercase()
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
        return if (cleanTitleKey.isBlank()) "" else "$cleanArtistKey|$cleanTitleKey"
    }

    /**
     * Pure filtering helper for Autoplay candidates: removes duplicates, remasters, music videos,
     * remixes, and reuploads of the seed track or existing queue/history tracks without collapsing
     * distinct songs that merely share a title or similar artist name.
     */
    internal fun filterAutoplayCandidates(
        candidates: List<AudioTrack>,
        seedTrack: AudioTrack,
        existingIds: Set<String>,
        excludedSignatures: Set<String>,
        existingTracks: List<AudioTrack> = emptyList()
    ): List<AudioTrack> {
        val displayable = candidates.filter { UnplayableTrackRegistry.isTrackDisplayable(it) }
        return PlaybackQueueDeduplicator.filterTracksAgainstExisting(
            candidates = displayable,
            existingTracks = listOf(seedTrack) + existingTracks,
            excludedIds = existingIds,
            excludedSignatures = excludedSignatures
        )
    }

    /**
     * Contextual multi-source similarity search (YouTube + SoundCloud).
     * Used by the HOME screen (Variant 2) and user-initiated similar track exploration.
     */
    suspend fun fetchContextualSimilarTracks(
        seedTrack: AudioTrack,
        apiService: MusicApiService? = null,
        backendBaseUrl: String = ServerConfig.DEFAULT_BASE_URL,
        existingIds: Set<String> = emptySet(),
        limit: Int = 16
    ): List<AudioTrack> = withContext(Dispatchers.IO) {
        val cacheKey = "${seedTrack.id}_$limit"
        getFilteredContextualCache(cacheKey, existingIds)?.takeIf { it.isNotEmpty() }?.let {
            return@withContext it
        }

        val (cleanArtist, _) = extractCleanMetadata(seedTrack)
        if (seedTrack.isLiveStream || cleanArtist == "Music") return@withContext emptyList()
        val combinedQuery = "$cleanArtist official audio"

        // Extract YouTube video ID if available
        val videoId = if (seedTrack.id.startsWith("youtube_")) {
            seedTrack.id.removePrefix("youtube_")
        } else {
            try {
                YouTubeExtractorService.extractVideoIdFromUri(Uri.parse(seedTrack.audioUrl))
            } catch (e: Exception) {
                null
            }
        }

        // Parallel Fetch: YouTube + SoundCloud
        val ytDeferred = async {
            val list = mutableListOf<AudioTrack>()
            try {
                if (!videoId.isNullOrBlank()) {
                    Log.d(TAG, "Fetching YouTube related streams for videoId=$videoId")
                    val related = YouTubeExtractorService.getRelatedTracks(videoId, limit = 12)
                    list.addAll(related.map { AudioTrack.fromYouTube(it, backendBaseUrl) })
                }

                if (list.size < 6) {
                    Log.d(TAG, "Supplementing YouTube with clean search for \"$combinedQuery\"")
                    val searched = YouTubeExtractorService.search(combinedQuery, limit = 10)
                    list.addAll(searched.map { AudioTrack.fromYouTube(it, backendBaseUrl) })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "YouTube contextual fetch error: ${e.message}")
            }
            list
        }

        val scDeferred = async {
            val list = mutableListOf<AudioTrack>()
            if (apiService != null) {
                kotlinx.coroutines.withTimeoutOrNull(1500L) {
                    try {
                        // Query 1: Artist recordings without requesting versions of the seed
                        val q1Resp = apiService.searchSoundCloudTracks(combinedQuery, limit = 6)
                        if (q1Resp.isSuccessful) {
                            q1Resp.body()?.forEach { dto ->
                                list.add(AudioTrack.fromSoundCloud(dto, backendBaseUrl))
                            }
                        }

                        // Query 2: Artist-level match (same vibe/genre)
                        if (cleanArtist.isNotBlank() && cleanArtist != "Music") {
                            val q2Resp = apiService.searchSoundCloudTracks(cleanArtist, limit = 6)
                            if (q2Resp.isSuccessful) {
                                q2Resp.body()?.forEach { dto ->
                                    list.add(AudioTrack.fromSoundCloud(dto, backendBaseUrl))
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "SoundCloud contextual fetch error: ${e.message}")
                    }
                    Unit
                }
            }
            list
        }

        val ytResults = ytDeferred.await()
        val scResults = scDeferred.await()

        val filteredYt = filterAutoplayCandidates(
            candidates = ytResults,
            seedTrack = seedTrack,
            existingIds = existingIds,
            excludedSignatures = emptySet()
        )

        val filteredSc = filterAutoplayCandidates(
            candidates = scResults,
            seedTrack = seedTrack,
            existingIds = existingIds,
            excludedSignatures = emptySet()
        )

        // Interleave YouTube and SoundCloud tracks without repeating the same composition
        val interleaved = mutableListOf<AudioTrack>()
        val accepted = mutableListOf(seedTrack)

        fun addIfDistinct(track: AudioTrack): Boolean {
            if (accepted.any { PlaybackQueueDeduplicator.isSameComposition(it, track) }) return false
            accepted.add(track)
            interleaved.add(track)
            return true
        }

        val ytIter = filteredYt.iterator()
        val scIter = filteredSc.iterator()

        while (interleaved.size < limit && (ytIter.hasNext() || scIter.hasNext())) {
            if (ytIter.hasNext()) {
                addIfDistinct(ytIter.next())
            }
            if (interleaved.size < limit && scIter.hasNext()) {
                addIfDistinct(scIter.next())
            }
        }

        val ranked = MixSequence.rank(interleaved, seedTrack, strict = false, limit = limit)
        // Prefetch top 2 YouTube tracks for instant zero-buffer playback
        val upcomingYtIds = ranked
            .filter { it.id.startsWith("youtube_") }
            .take(2)
            .map { it.id.removePrefix("youtube_") }
        if (upcomingYtIds.isNotEmpty()) {
            YouTubeExtractorService.prefetchNextTracks(upcomingYtIds)
        }

        Log.d(TAG, "Contextual similar tracks: got ${ranked.size} (YT: ${filteredYt.size}, SC: ${filteredSc.size})")
        if (ranked.isNotEmpty()) {
            synchronized(similarCacheLock) {
                contextualSimilarCache[cacheKey] = CachedSimilarTracks(ranked, System.currentTimeMillis())
            }
        }
        ranked
    }

    /**
     * Backward-compatible similar tracks fetcher for queue autoplay.
     */
    suspend fun fetchSimilarTracks(
        currentTrack: AudioTrack,
        existingIds: Set<String>,
        limit: Int = 15,
        origin: AudioTrack = currentTrack,
        excludedSignatures: Set<String> = emptySet(),
        existingTracks: List<AudioTrack> = emptyList()
    ): List<AudioTrack> = withContext(Dispatchers.IO) {
        val backendBase = ServerConfig.DEFAULT_BASE_URL
        val allExcludedSignatures = if (excludedSignatures.isEmpty()) {
            setOfNotNull(buildTrackSignature(currentTrack.artist, currentTrack.title).takeIf { it.isNotBlank() })
        } else {
            excludedSignatures
        }

        val videoId = if (currentTrack.id.startsWith("youtube_")) {
            currentTrack.id.removePrefix("youtube_")
        } else {
            try {
                YouTubeExtractorService.extractVideoIdFromUri(Uri.parse(currentTrack.audioUrl))
            } catch (e: Exception) {
                null
            }
        }

        val collected = mutableListOf<AudioTrack>()
        val fetchCount = (limit + existingIds.size + 10).coerceAtMost(45)

        if (!videoId.isNullOrBlank()) {
            Log.d(TAG, "Autoplay: fetching related for YouTube videoId=$videoId")
            val related = YouTubeExtractorService.getRelatedTracks(videoId, fetchCount)
                .map { AudioTrack.fromYouTube(it, backendBase) }
            val filtered = filterAutoplayCandidates(related, currentTrack, existingIds, allExcludedSignatures, existingTracks)
            val ranked = MixSequence.rank(filtered, currentTrack, origin, limit = limit, related = true)
            if (ranked.isNotEmpty()) {
                Log.d(TAG, "Autoplay (related): got ${filtered.size} tracks")
                return@withContext ranked
            }
        }

        val searchQuery = buildSearchQuery(currentTrack)
        Log.d(TAG, "Autoplay: searching YouTube for \"$searchQuery\"")
        val searched = YouTubeExtractorService.search(searchQuery, fetchCount)
            .map { AudioTrack.fromYouTube(it, backendBase) }
        collected.addAll(filterAutoplayCandidates(searched, currentTrack, existingIds, allExcludedSignatures, existingTracks))

        // If searching exact song title returned only duplicates/self, broaden to artist top songs
        if (MixSequence.rank(collected, currentTrack, origin, limit = 1).isEmpty()) {
            val (cleanArtist, _) = extractCleanMetadata(origin)
            if (cleanArtist.isNotBlank() && !cleanArtist.equals("Music", ignoreCase = true)) {
                val artistQuery = "$cleanArtist top songs"
                Log.d(TAG, "Autoplay fallback: searching YouTube for \"$artistQuery\"")
                val byArtist = YouTubeExtractorService.search(artistQuery, fetchCount)
                    .map { AudioTrack.fromYouTube(it, backendBase) }
                collected.addAll(filterAutoplayCandidates(byArtist, currentTrack, existingIds, allExcludedSignatures, existingTracks))
            }
        }

        Log.d(TAG, "Autoplay (search): got ${collected.size} tracks for \"$searchQuery\"")
        MixSequence.rank(collected, currentTrack, origin, limit = limit)
    }

    private fun buildSearchQuery(track: AudioTrack): String {
        val (cleanArtist, cleanTitle) = extractCleanMetadata(track)
        return when {
            cleanArtist.isNotBlank() && cleanTitle.isNotBlank() -> "$cleanArtist - $cleanTitle"
            cleanArtist.isNotBlank() -> cleanArtist
            cleanTitle.isNotBlank() -> cleanTitle
            else -> "popular music"
        }
    }
}
