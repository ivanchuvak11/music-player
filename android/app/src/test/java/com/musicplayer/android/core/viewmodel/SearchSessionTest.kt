package com.musicplayer.android.core.viewmodel

import com.musicplayer.android.SearchSourceFilter
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.network.MusicSourceError
import com.musicplayer.android.core.search.SearchSuggestionService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit

class SearchSessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val local = MutableStateFlow<List<AudioTrack>>(emptyList())
    private val downloads = MutableSharedFlow<List<AudioTrack>>(replay = 1)
    private val ytCalls = AtomicInteger()
    private val scCalls = AtomicInteger()
    private val suggestCalls = AtomicInteger()
    private val yt = track("youtube_A")
    private val sc = track("soundcloud_A")
    private val device = track("device_A")

    private fun track(id: String) = AudioTrack(id = id, title = "Весна", artist = "Зоря", audioUrl = "fixture:$id")

    private fun session(
        youtube: suspend (String) -> List<AudioTrack> = { listOf(yt) },
        soundcloud: suspend (String) -> List<AudioTrack> = { listOf(sc) },
        suggest: suspend (String) -> List<String> = { listOf(it) },
        downloadFlow: Flow<List<AudioTrack>> = downloads,
        timeout: Long = 3000L
    ) = SearchSession(
        scope, local, downloadFlow,
        youtube = { query, _ -> ytCalls.incrementAndGet(); SearchBatch(youtube(query)) },
        soundcloud = { scCalls.incrementAndGet(); SearchBatch(soundcloud(it)) },
        suggest = { suggestCalls.incrementAndGet(); suggest(it) },
        debounceMs = 0L, suggestionDelayMs = 0L, timeoutMs = timeout
    )

    private suspend fun SearchSession.await(predicate: (SearchUiResults) -> Boolean) =
        withTimeout(4000L) { results.first(predicate) }

    @After fun stop() = scope.cancel()

    @Test fun supplementalTimeoutKeepsVisiblePrimaryCardsAndSelection() = runBlocking {
        val published = CompletableDeferred<Unit>()
        val search = SearchSession(
            scope, local, downloads,
            youtube = { _, partial ->
                partial(SearchBatch(listOf(yt)))
                published.complete(Unit)
                CompletableDeferred<SearchBatch>().await()
            },
            soundcloud = { SearchBatch(emptyList()) }, suggest = { emptyList() },
            debounceMs = 0, timeoutMs = 500
        )
        search.update("Весна", SearchSourceFilter.YOUTUBE, true)
        withTimeout(4000) { published.await() }
        val progress = search.results.value
        assertSame(yt, progress.onlineResults.single())
        val finished = search.await { !it.loading }
        assertEquals(SearchStatus.TIMEOUT, finished.pages[SearchSection.YOUTUBE]?.status)
        assertTrue(finished.canSelect(progress.epoch, yt))
        assertFalse(finished.empty)
    }

    @Test fun coldDownloadedStateIsCollectedAndDoesNotProduceAPrematureEmpty() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val verified = downloads.onStart { started.complete(Unit) }
            .stateIn(scope, SharingStarted.Lazily, null)
        val search = session(downloadFlow = verified.filterNotNull())
        assertFalse(started.isCompleted)
        search.update("Весна", SearchSourceFilter.LOCAL, true)
        withTimeout(4000L) { started.await() }
        val waiting = search.await { it.pages[SearchSection.DEVICE]?.status == SearchStatus.EMPTY }
        assertTrue(waiting.loading)
        assertFalse(waiting.empty)
        downloads.emit(listOf(sc))
        val result = search.await { !it.loading }
        assertSame(sc, result.localResults.single())
        downloads.emit(emptyList())
        assertTrue(search.await { it.empty }.empty)
        assertEquals(0, ytCalls.get() + scCalls.get() + suggestCalls.get())
    }

    @Test fun localScopeDisplaysScansBeforeDownloadsAndObservesChangesWithoutNetwork() = runBlocking {
        val search = session()
        local.value = listOf(device)
        search.update("Весна", SearchSourceFilter.LOCAL, true)
        val partial = search.await { it.localTracks.isNotEmpty() }
        assertTrue(partial.loading)
        assertSame(device, partial.localTracks.single())
        downloads.emit(listOf(yt))
        val complete = search.await { !it.loading }
        assertSame(yt, complete.cachedTracks.single())
        assertTrue(complete.suggestions.isEmpty())
        assertTrue(complete.onlineResults.isEmpty())
        downloads.emit(emptyList())
        local.value = emptyList()
        assertTrue(search.await { it.empty }.empty)
        assertEquals(0, ytCalls.get() + scCalls.get() + suggestCalls.get())
    }

    @Test fun scopeAndOfflineStateGateBothProvidersAndYoutubeSuggestions() = runBlocking {
        val search = session()
        search.update("Весна", SearchSourceFilter.SOUNDCLOUD, true)
        val state = search.await { !it.loading }
        assertEquals(listOf(sc), state.onlineResults)
        assertEquals(0, ytCalls.get() + suggestCalls.get())
        search.update("Весна", SearchSourceFilter.YOUTUBE, false)
        assertTrue(search.results.value.onlineResults.isEmpty())
        assertEquals(SearchStatus.OFFLINE, search.results.value.pages[SearchSection.YOUTUBE]?.status)
        assertFalse(search.results.value.empty)
        search.update("!!!", SearchSourceFilter.ALL, true)
        assertTrue(search.results.value.pages.isEmpty())
        assertEquals(1, scCalls.get())
        assertEquals(0, ytCalls.get() + suggestCalls.get())
    }

    @Test fun progressiveCompletionRetainsBothIdsAndCannotOverwriteLocalResults() = runBlocking {
        val slow = CompletableDeferred<Unit>()
        val search = session(youtube = { slow.await(); listOf(yt, yt) })
        downloads.emit(emptyList())
        local.value = listOf(device)
        search.update("Весна", SearchSourceFilter.ALL, true)
        val partial = search.await { it.localTracks.isNotEmpty() && it.onlineResults.isNotEmpty() }
        assertTrue(partial.loading)
        assertEquals(listOf(sc), partial.onlineResults)
        slow.complete(Unit)
        val complete = search.await { !it.loading }
        assertEquals(listOf(yt, sc), complete.onlineResults)
        assertSame(device, complete.localTracks.single())
        assertTrue(complete.canSelect(complete.epoch, yt))
        assertFalse(complete.canSelect(complete.epoch, yt.copy(title = "Other")))
    }

    @Test fun repeatedQueryAfterAnotherSessionRejectsOldResultsAndSuggestions() = runBlocking {
        val oldStarted = CompletableDeferred<Unit>()
        val oldHintStarted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val oldFinished = CompletableDeferred<Unit>()
        val oldHintFinished = CompletableDeferred<Unit>()
        val search = session(youtube = {
            if (oldStarted.complete(Unit)) {
                withContext(NonCancellable) { release.await(); oldFinished.complete(Unit) }
                listOf(track("youtube_old"))
            } else listOf(yt)
        }, suggest = {
            if (oldHintStarted.complete(Unit)) {
                withContext(NonCancellable) { release.await(); oldHintFinished.complete(Unit) }
                listOf("old")
            } else listOf("new")
        })
        search.update("Весна", SearchSourceFilter.YOUTUBE, true)
        val epoch = search.results.value.epoch
        withTimeout(4000L) { oldStarted.await(); oldHintStarted.await() }
        search.update("Зима", SearchSourceFilter.LOCAL, true)
        assertTrue(search.results.value.onlineResults.isEmpty())
        assertTrue(search.results.value.suggestions.isEmpty())
        search.update("Весна", SearchSourceFilter.YOUTUBE, true)
        search.update(" Весна ", SearchSourceFilter.YOUTUBE, true)
        val current = search.await { !it.loading && it.suggestions.isNotEmpty() }
        assertFalse(current.canSelect(epoch, yt))
        release.complete(Unit)
        withTimeout(4000L) { oldFinished.await(); oldHintFinished.await() }
        assertEquals(listOf(yt), search.results.value.onlineResults)
        assertEquals(listOf("new"), search.results.value.suggestions)
        assertEquals(2, ytCalls.get())
        assertEquals(2, suggestCalls.get())
    }

    @Test fun retryLeavesSuccessfulSourcesIntactAndDistinguishesFailureFromEmpty() = runBlocking {
        val search = session(soundcloud = {
            if (scCalls.get() == 1) throw MusicSourceError.Timeout("soundcloud")
            listOf(sc)
        })
        downloads.emit(emptyList())
        search.update("Весна", SearchSourceFilter.ALL, true)
        val partial = search.await { !it.loading }
        assertFalse(partial.empty)
        val failed = partial.pages.getValue(SearchSection.SOUNDCLOUD)
        assertEquals(SearchStatus.TIMEOUT, failed.status)
        assertEquals(listOf(yt), partial.onlineResults)
        search.retry(partial.epoch)
        val complete = search.await { !it.loading }
        assertEquals(listOf(yt, sc), complete.onlineResults)
        assertEquals(1, ytCalls.get())
        assertEquals(2, scCalls.get())
        assertTrue(complete.pages.getValue(SearchSection.SOUNDCLOUD).attempt > failed.attempt)
    }

    @Test fun retryNeverRepeatsRateLimitedOrUnauthorizedRequests() = runBlocking {
        val search = session(
            youtube = { throw MusicSourceError.Unauthorized("youtube") },
            soundcloud = { throw MusicSourceError.TooManyRequests("soundcloud") }
        )
        downloads.emit(emptyList())
        search.update("Весна", SearchSourceFilter.ALL, true)
        val failed = search.await { !it.loading }
        assertEquals(SearchStatus.AUTH_REQUIRED, failed.pages[SearchSection.YOUTUBE]?.status)
        assertEquals(SearchStatus.RATE_LIMITED, failed.pages[SearchSection.SOUNDCLOUD]?.status)
        assertFalse(failed.empty)
        search.retry(failed.epoch)
        assertEquals(failed.pages, search.results.value.pages)
        assertEquals(1, ytCalls.get())
        assertEquals(1, scCalls.get())
    }

    @Test fun switchingToLocalCancelsSuggestionResponseBodyAndPreventsFallback() = runBlocking {
        val headers = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val client = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun responseHeadersEnd(call: Call, response: Response) { headers.complete(Unit) }
            override fun canceled(call: Call) { cancelled.complete(Unit) }
        }).build()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("[]").setBodyDelay(2L, TimeUnit.SECONDS))
            val request = Request.Builder().url(server.url("/suggest")).build()
            val search = session(suggest = {
                SearchSuggestionService.readSuggestionBody(client.newCall(request))
                fail("Cancelled request continued")
                emptyList()
            })
            search.update("Весна", SearchSourceFilter.YOUTUBE, true)
            withTimeout(4000L) { headers.await() }
            search.update("Весна", SearchSourceFilter.LOCAL, true)
            withTimeout(4000L) { cancelled.await() }
            assertTrue(search.results.value.suggestions.isEmpty())
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun deadlineIsNotAnEmptyResultAndClearInvalidatesSelection() = runBlocking {
        val search = session(youtube = { CompletableDeferred<List<AudioTrack>>().await() }, timeout = 80L)
        search.update("Весна", SearchSourceFilter.YOUTUBE, true)
        val timedOut = search.await { !it.loading }
        assertEquals(SearchStatus.TIMEOUT, timedOut.pages[SearchSection.YOUTUBE]?.status)
        assertFalse(timedOut.empty)
        search.update("Весна", SearchSourceFilter.SOUNDCLOUD, true)
        val current = search.await { !it.loading }
        assertTrue(current.canSelect(current.epoch, sc))
        search.update("", SearchSourceFilter.SOUNDCLOUD, true)
        assertFalse(search.results.value.canSelect(current.epoch, sc))
        assertTrue(search.results.value.pages.isEmpty())
    }
}
