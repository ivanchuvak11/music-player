package com.musicplayer.android.core.viewmodel

import com.musicplayer.android.SearchSourceFilter
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.hasSearchableQueryContent
import com.musicplayer.android.core.network.MusicSourceError
import com.musicplayer.android.core.network.YouTubeTrackDto
import com.musicplayer.android.core.search.LocalTrackSearch
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull

enum class SearchSection { DEVICE, DOWNLOADS, YOUTUBE, SOUNDCLOUD }

enum class SearchStatus {
    LOADING, READY, EMPTY, OFFLINE, TIMEOUT, RATE_LIMITED, AUTH_REQUIRED, ERROR;

    val retryable get() = this == TIMEOUT || this == ERROR
    val failed get() = retryable || this == OFFLINE || this == RATE_LIMITED || this == AUTH_REQUIRED
}

internal data class SearchBatch(
    val tracks: List<AudioTrack>,
    val youtubeCards: List<YouTubeTrackDto> = emptyList()
)

data class SearchPage(
    val status: SearchStatus,
    val tracks: List<AudioTrack> = emptyList(),
    val attempt: Long = 1L,
    val youtubeCards: List<YouTubeTrackDto> = emptyList()
)

data class SearchUiResults(
    val epoch: Long = 0L,
    val query: String = "",
    val filter: SearchSourceFilter = SearchSourceFilter.ALL,
    val online: Boolean = false,
    val pages: Map<SearchSection, SearchPage> = emptyMap(),
    val suggestions: List<String> = emptyList()
) {
    val localTracks get() = pages[SearchSection.DEVICE]?.tracks.orEmpty()
    val cachedTracks get() = pages[SearchSection.DOWNLOADS]?.tracks.orEmpty()
    // Computed by the publishing worker, outside Compose.
    val localResults = if (filter == SearchSourceFilter.LOCAL) {
        (localTracks + cachedTracks).distinctBy { it.id }
    } else emptyList()
    val onlineResults get() = pages[SearchSection.YOUTUBE]?.tracks.orEmpty() +
        pages[SearchSection.SOUNDCLOUD]?.tracks.orEmpty()
    val loading get() = pages.values.any { it.status == SearchStatus.LOADING }
    val empty get() = pages.isNotEmpty() && pages.values.all { it.status == SearchStatus.EMPTY }

    fun canSelect(displayedEpoch: Long, track: AudioTrack): Boolean =
        epoch == displayedEpoch && pages.values.any { page -> page.tracks.any { it === track } }
}

/** Entry points run on the UI thread. Each worker publishes only its own current page. */
internal class SearchSession(
    private val scope: CoroutineScope,
    private val local: Flow<List<AudioTrack>>,
    private val downloads: Flow<List<AudioTrack>>,
    private val youtube: suspend (String, suspend (SearchBatch) -> Unit) -> SearchBatch,
    private val soundcloud: suspend (String) -> SearchBatch,
    private val suggest: suspend (String) -> List<String>,
    private val debounceMs: Long = 350L,
    private val suggestionDelayMs: Long = 100L,
    private val timeoutMs: Long = 6500L
) {
    private val state = MutableStateFlow(SearchUiResults())
    val results = state.asStateFlow()
    private val jobs = mutableMapOf<SearchSection, Job>()
    private var hints: Job? = null
    private val deviceIndex = LocalTrackSearch()
    private val downloadIndex = LocalTrackSearch()

    fun update(input: String, filter: SearchSourceFilter, online: Boolean) {
        val query = input.trim()
        val connected = filter != SearchSourceFilter.LOCAL && online
        val previous = state.value
        if (previous.query == query && previous.filter == filter && previous.online == connected) return

        val pages = buildMap {
            if (hasSearchableQueryContent(query)) {
                if (filter == SearchSourceFilter.LOCAL || filter == SearchSourceFilter.ALL) {
                    put(SearchSection.DEVICE, SearchPage(SearchStatus.LOADING))
                    put(SearchSection.DOWNLOADS, SearchPage(SearchStatus.LOADING))
                }
                val remote = SearchPage(if (connected) SearchStatus.LOADING else SearchStatus.OFFLINE)
                if (filter == SearchSourceFilter.YOUTUBE || filter == SearchSourceFilter.ALL) put(SearchSection.YOUTUBE, remote)
                if (filter == SearchSourceFilter.SOUNDCLOUD || filter == SearchSourceFilter.ALL) put(SearchSection.SOUNDCLOUD, remote)
            }
        }
        val request = SearchUiResults(previous.epoch + 1, query, filter, connected, pages)
        state.value = request
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        hints?.cancel()
        pages.forEach { (source, page) ->
            if (page.status == SearchStatus.LOADING) start(request, source, page.attempt)
        }
        if (connected && SearchSection.YOUTUBE in pages && query.length >= 2) {
            hints = scope.launch(Dispatchers.IO) {
                delay(suggestionDelayMs)
                val suggestions = try {
                    suggest(query)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                currentCoroutineContext().ensureActive()
                state.update { if (it.epoch == request.epoch) it.copy(suggestions = suggestions) else it }
            }
        }
    }

    fun retry(epoch: Long) {
        val request = state.value
        if (request.epoch != epoch) return
        request.pages.forEach { (source, page) ->
            if (page.status.retryable) {
                val next = page.copy(status = SearchStatus.LOADING, attempt = page.attempt + 1)
                publish(epoch, source, page.attempt, next)
                start(request, source, next.attempt)
            }
        }
    }

    fun pruneUnplayable(isUnplayable: (String) -> Boolean) {
        state.update { current ->
            current.copy(pages = current.pages.mapValues { (source, page) ->
                if (source == SearchSection.DOWNLOADS || page.tracks.isEmpty()) return@mapValues page
                val remaining = page.tracks.filterNot { isUnplayable(it.id) }
                page.copy(tracks = remaining, status = if (remaining.isEmpty() && page.status == SearchStatus.READY) SearchStatus.EMPTY else page.status)
            })
        }
    }

    private fun start(request: SearchUiResults, source: SearchSection, attempt: Long) {
        jobs[source]?.cancel()
        jobs[source] = scope.launch(Dispatchers.Default) {
            fun finish(status: SearchStatus) {
                // A secondary request timing out must not erase already visible cards.
                state.update { current ->
                    val page = current.pages[source]
                    if (current.epoch != request.epoch || page?.attempt != attempt) current
                    else current.copy(pages = current.pages + (source to page.copy(status = status)))
                }
            }

            suspend fun display(tracks: List<AudioTrack>, cards: List<YouTubeTrackDto> = emptyList()) {
                currentCoroutineContext().ensureActive()
                val unique = tracks.distinctBy { it.id }
                val status = if (unique.isEmpty()) SearchStatus.EMPTY else SearchStatus.READY
                publish(request.epoch, source, attempt, SearchPage(status, unique, attempt, cards))
            }

            try {
                when (source) {
                    SearchSection.DEVICE -> local.collectLatest { display(deviceIndex.search(it, request.query)) }
                    SearchSection.DOWNLOADS -> downloads.collectLatest { display(downloadIndex.search(it, request.query)) }
                    SearchSection.YOUTUBE, SearchSection.SOUNDCLOUD -> supervisorScope {
                        delay(debounceMs)
                        val pending = async(Dispatchers.IO) {
                            if (source == SearchSection.SOUNDCLOUD) soundcloud(request.query)
                            else youtube(request.query) { batch ->
                                currentCoroutineContext().ensureActive()
                                val page = SearchPage(SearchStatus.LOADING, batch.tracks, attempt, batch.youtubeCards)
                                publish(request.epoch, source, attempt, page)
                            }
                        }
                        // Publish the deadline even if a blocking provider is slow to unwind.
                        val batch = withTimeoutOrNull(timeoutMs) { pending.await() }
                        if (batch == null) {
                            pending.cancel()
                            finish(SearchStatus.TIMEOUT)
                        } else display(batch.tracks, batch.youtubeCards)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                finish(when (e) {
                    is MusicSourceError.Timeout, is SocketTimeoutException -> SearchStatus.TIMEOUT
                    is MusicSourceError.TooManyRequests -> SearchStatus.RATE_LIMITED
                    is MusicSourceError.NoNetwork -> SearchStatus.OFFLINE
                    is MusicSourceError.Unauthorized -> SearchStatus.AUTH_REQUIRED
                    is MusicSourceError.HttpError -> if (e.code == 403) SearchStatus.AUTH_REQUIRED else SearchStatus.ERROR
                    else -> SearchStatus.ERROR
                })
            }
        }
    }

    private fun publish(epoch: Long, source: SearchSection, attempt: Long, page: SearchPage) {
        state.update { current ->
            val previous = current.pages[source]
            if (current.epoch != epoch || previous?.attempt != attempt) current
            else if (page.status == SearchStatus.LOADING && page.attempt == attempt &&
                previous.status != SearchStatus.LOADING) current
            else current.copy(pages = current.pages + (source to page))
        }
    }
}
