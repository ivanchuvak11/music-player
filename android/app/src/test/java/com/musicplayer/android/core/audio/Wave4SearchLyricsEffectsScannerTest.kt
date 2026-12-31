package com.musicplayer.android.core.audio

import com.musicplayer.android.core.database.CachedTrackDao
import com.musicplayer.android.core.online.ExternalPlaylistSummary
import com.musicplayer.android.core.lyrics.AndroidAudioEnvelopeReader
import com.musicplayer.android.core.network.MusicApiService
import com.musicplayer.android.core.search.MusicSearchUseCase
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import com.musicplayer.android.core.online.ExternalPlaylistService
import com.musicplayer.android.core.lyrics.LrcParser
import com.musicplayer.android.core.lyrics.LyricsFetchResult
import com.musicplayer.android.core.lyrics.LyricsLine
import com.musicplayer.android.core.lyrics.LyricsService

class Wave4SearchLyricsEffectsScannerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `punctuation-only queries match zero tracks and skip MusicApiService`() = runBlocking {
        assertFalse(hasSearchableQueryContent("..."))
        assertFalse(hasSearchableQueryContent("!!!"))
        assertFalse(hasSearchableQueryContent("  - ?!  "))
        assertTrue(hasSearchableQueryContent("a"))

        val tracks = listOf(
            AudioTrack("1", "Believer", "Imagine Dragons", "https://example.com/1.mp3"),
            AudioTrack("2", "Обійми", "Океан Ельзи", "https://example.com/2.mp3"),
            AudioTrack("3", "Shape of You", "Ed Sheeran", "https://example.com/3.mp3")
        )
        assertEquals(0, tracks.count { it.calculateSearchRelevanceScore("...") >= 0 })
        assertEquals(0, tracks.count { it.calculateSearchRelevanceScore("!!!") >= 0 })

        val apiCalls = AtomicInteger(0)
        val fakeApi = Proxy.newProxyInstance(
            MusicApiService::class.java.classLoader,
            arrayOf(MusicApiService::class.java)
        ) { _, _, _ ->
            apiCalls.incrementAndGet()
            error("MusicApiService must not be called for punctuation-only queries")
        } as MusicApiService

        val fakeDao = Proxy.newProxyInstance(
            CachedTrackDao::class.java.classLoader,
            arrayOf(CachedTrackDao::class.java)
        ) { _, _, _ ->
            error("CachedTrackDao must not be called for punctuation-only queries")
        } as CachedTrackDao

        val useCase = MusicSearchUseCase(fakeApi, fakeDao, isOnline = { true })
        val dotResult = useCase.search("...", backendBaseUrl = "https://127.0.0.1/")
        val bangResult = useCase.search("!!!", backendBaseUrl = "https://127.0.0.1/")

        assertTrue(dotResult.tracks.isEmpty())
        assertTrue(bangResult.tracks.isEmpty())
        assertEquals(0, apiCalls.get())
    }

    @Test
    fun `copyStreamBounded caps HLS segment bytes without draining whole input`() {
        val data = ByteArray(512 * 1024) { (it % 127).toByte() }
        val input = ByteArrayInputStream(data)
        val output = ByteArrayOutputStream()

        val written = AndroidAudioEnvelopeReader.copyStreamBounded(
            input = input,
            output = output,
            maxBytes = 100_000L
        )

        assertEquals(100_000L, written)
        assertEquals(100_000, output.size())
        assertTrue("Expected stream not to be fully drained", input.available() > 0)
    }

    @Test
    fun `AudioArtworkFetcher downsamples ultra-wide images and does not cache transient errors`() {
        assertTrue(AudioArtworkFetcher.computeInSampleSize(8000, 200, 256) >= 16)
        assertTrue(AudioArtworkFetcher.computeInSampleSize(200, 8000, 256) >= 16)
        assertEquals(1, AudioArtworkFetcher.computeInSampleSize(300, 300, 256))

        AudioArtworkFetcher.clearCache()
        try {
            AudioArtworkFetcher.recordMissingIfConfirmed(
                uriKey = "content://test/transient",
                hadTransientError = true,
                nowMs = 1_000L
            )
            assertFalse(AudioArtworkFetcher.isCachedAsMissing("content://test/transient", nowMs = 1_000L))

            AudioArtworkFetcher.recordMissingIfConfirmed(
                uriKey = "content://test/absent",
                hadTransientError = false,
                nowMs = 1_000L
            )
            assertTrue(AudioArtworkFetcher.isCachedAsMissing("content://test/absent", nowMs = 2_000L))
            assertFalse(
                AudioArtworkFetcher.isCachedAsMissing(
                    "content://test/absent",
                    nowMs = 1_000L + 11L * 60L * 1000L
                )
            )
        } finally {
            AudioArtworkFetcher.clearCache()
        }
    }

    @Test
    fun `LrcParser parses uniformly indented YAML and clears active line during instrumental break`() {
        val indentedYaml = listOf(
            "    version: '1.0'",
            "    lines:",
            "      - text: First line",
            "        start_ms: 5000",
            "        end_ms: 8000",
            "        words:",
            "          - text: 'First '",
            "            start_ms: 5000",
            "            end_ms: 6200",
            "          - text: line",
            "            start_ms: 6200",
            "            end_ms: 8000",
            "      - text: Second line",
            "        start_ms: 20000",
            "        end_ms: 24000"
        ).joinToString("\n")

        val parsed = LrcParser.parse(indentedYaml)
        assertEquals(2, parsed.size)
        assertEquals("First line", parsed[0].text)
        assertEquals(2, parsed[0].words.size)
        assertEquals(8_000L, parsed[0].endTimestampMs)

        val lines = listOf(
            LyricsLine(5_000L, "Line 1", endTimestampMs = 8_000L),
            LyricsLine(20_000L, "Line 2", endTimestampMs = 24_000L)
        )
        assertEquals(0, LrcParser.findActiveLineIndex(lines, 7_999L))
        assertEquals(-1, LrcParser.findActiveLineIndex(lines, 8_000L))
        assertEquals(-1, LrcParser.findActiveLineIndex(lines, 15_000L))
        assertEquals(1, LrcParser.findActiveLineIndex(lines, 20_000L))
    }

    @Test
    fun `LyricsService cancellation aborts in-flight HTTP call and stops fallback loop`() = runBlocking {
        val firstRequestReceived = CountDownLatch(1)
        val requestCount = AtomicInteger(0)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestCount.incrementAndGet()
                firstRequestReceived.countDown()
                return MockResponse()
                    .setResponseCode(404)
                    .setBodyDelay(5, TimeUnit.SECONDS)
                    .setBody("{}")
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val baseUrl = "http://127.0.0.1:${server.port}"
            val service = LyricsService(
                httpClient = OkHttpClient(),
                cacheRootDir = tempFolder.newFolder("cancel_cache"),
                baseUrl = baseUrl,
                neteaseBaseUrl = baseUrl,
                allowRemote = true,
                lyricsOvhBaseUrl = baseUrl
            )
            val track = AudioTrack(
                id = "yt_cancel",
                title = "Cancel Me",
                artist = "Test Artist",
                audioUrl = "https://example.com/cancel.mp3",
                durationMs = 180_000L
            )

            var result: LyricsFetchResult? = null
            var thrown: Throwable? = null
            val job = launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    result = service.fetchLyrics(track)
                } catch (t: Throwable) {
                    thrown = t
                    throw t
                }
            }
            assertTrue(
                "First request should reach MockWebServer (result=$result, thrown=$thrown, count=${requestCount.get()})",
                firstRequestReceived.await(3, TimeUnit.SECONDS)
            )
            job.cancelAndJoin()
            Thread.sleep(150L)

            assertEquals("No fallback HTTP requests should run after cancellation", 1, requestCount.get())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `LyricsService concurrent imports preserve a complete local file and leave no temp files`() {
        val cacheRoot = tempFolder.newFolder("concurrent_lyrics_cache")
        val service = LyricsService(OkHttpClient(), cacheRoot)
        val track = AudioTrack(
            id = "concurrent_1",
            title = "Race Track",
            artist = "Thread Artist",
            audioUrl = "https://example.com/race.mp3",
            durationMs = 180_000L
        )
        val threadCount = 16
        val startGate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(threadCount)
        try {
            val futures = (0 until threadCount).map { idx ->
                pool.submit(Callable {
                    startGate.await(5, TimeUnit.SECONDS)
                    runBlocking {
                        val saved = service.saveCustomLrc(track, "[00:01.00]Concurrent line $idx")
                        val fetched = service.fetchLyrics(track)
                        saved is LyricsFetchResult.Found && fetched is LyricsFetchResult.Found
                    }
                })
            }
            startGate.countDown()
            assertTrue(futures.all { it.get(10, TimeUnit.SECONDS) })

            val cacheDir = File(cacheRoot, "local_lyrics")
            val localFiles = cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }.orEmpty()
            val tmpFiles = cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") }.orEmpty()
            assertEquals(1, localFiles.size)
            assertEquals(0, tmpFiles.size)

            val saved = localFiles.single().readText(Charsets.UTF_8).substringAfter('\n')
            assertTrue((0 until threadCount).any { saved == "[00:01.00]Concurrent line $it" })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `AudioEffectsManager isolates BassBoost failure and keeps state truthful when all effects fail`() {
        try {
            var eqReleased = false
            val eqBandUpdates = mutableMapOf<Short, Short>()
            val fakeEq = object : EqualizerHandle {
                override var enabled: Boolean = false
                override val bandLevelRange: ShortArray = shortArrayOf(-1000, 1000)
                override val numberOfBands: Short = 5
                override fun setBandLevel(band: Short, level: Short) {
                    eqBandUpdates[band] = level
                }
                override fun release() {
                    eqReleased = true
                }
            }

            AudioEffectsManager.resetForTesting(object : AudioEffectsFactory {
                override fun createEqualizer(sessionId: Int): EqualizerHandle = fakeEq
                override fun createBassBoost(sessionId: Int): BassBoostHandle =
                    throw UnsupportedOperationException("No BassBoost")
                override fun createLoudnessEnhancer(sessionId: Int): LoudnessEnhancerHandle =
                    throw UnsupportedOperationException("No LoudnessEnhancer")
            })

            AudioEffectsManager.init(42)
            assertFalse("Working Equalizer must not be released when BassBoost fails", eqReleased)
            assertTrue(AudioEffectsManager.effectsState.value.isHardwareAttached)
            assertTrue(AudioEffectsManager.effectsState.value.isEqualizerSupported)
            assertFalse(AudioEffectsManager.effectsState.value.isBassBoostSupported)

            AudioEffectsManager.setBandLevel(0.toShort(), 300.toShort())
            assertEquals(300.toShort(), eqBandUpdates[0.toShort()])

            // Now simulate device where ALL effects throw
            AudioEffectsManager.resetForTesting(object : AudioEffectsFactory {
                override fun createEqualizer(sessionId: Int): EqualizerHandle =
                    throw UnsupportedOperationException("No EQ")
                override fun createBassBoost(sessionId: Int): BassBoostHandle =
                    throw UnsupportedOperationException("No BB")
                override fun createLoudnessEnhancer(sessionId: Int): LoudnessEnhancerHandle =
                    throw UnsupportedOperationException("No LE")
            })

            assertTrue(AudioEffectsManager.setEnabled(true))
            AudioEffectsManager.init(99)
            assertFalse(AudioEffectsManager.effectsState.value.isHardwareAttached)
            assertFalse(AudioEffectsManager.effectsState.value.isEnabled)
            assertFalse(AudioEffectsManager.setEnabled(true))
            assertFalse(AudioEffectsManager.effectsState.value.isEnabled)
        } finally {
            AudioEffectsManager.resetForTesting()
        }
    }

    @Test
    fun `LocalAudioScanner does not hide readable duplicate, includes artist in key, and caches readability`() {
        LocalAudioScanner.clearReadabilityCache()
        try {
            val unreadableFirst = LocalAudioScanner.Companion.LocalAudioCandidate(
                id = 1L,
                title = "Home",
                artist = "Artist A",
                durationMs = 180_000L,
                fileSize = 4_000_000L,
                dateModified = 100L
            )
            val readableSecond = unreadableFirst.copy(id = 2L)
            val deduped = LocalAudioScanner.filterAndDeduplicateCandidates(
                candidates = listOf(unreadableFirst, readableSecond),
                probeReadable = { it.id == 2L }
            )
            assertEquals(listOf(2L), deduped.map { it.id })

            val differentArtist = readableSecond.copy(id = 3L, artist = "Artist B")
            val bothArtists = LocalAudioScanner.filterAndDeduplicateCandidates(
                candidates = listOf(readableSecond, differentArtist),
                probeReadable = { true }
            )
            assertEquals(listOf(2L, 3L), bothArtists.map { it.id })

            // Readability cache avoids reopening unchanged file, re-probes on dateModified change
            LocalAudioScanner.clearReadabilityCache()
            val probes = AtomicInteger(0)
            val firstScan = LocalAudioScanner.filterAndDeduplicateCandidates(
                candidates = listOf(readableSecond),
                probeReadable = {
                    probes.incrementAndGet()
                    true
                }
            )
            val secondScan = LocalAudioScanner.filterAndDeduplicateCandidates(
                candidates = listOf(readableSecond),
                probeReadable = {
                    probes.incrementAndGet()
                    true
                }
            )
            assertEquals(1, firstScan.size)
            assertEquals(1, secondScan.size)
            assertEquals(1, probes.get())

            LocalAudioScanner.filterAndDeduplicateCandidates(
                candidates = listOf(readableSecond.copy(dateModified = 101L)),
                probeReadable = {
                    probes.incrementAndGet()
                    true
                }
            )
            assertEquals(2, probes.get())
        } finally {
            LocalAudioScanner.clearReadabilityCache()
        }
    }

    @Test
    fun `ExternalPlaylistService flags incomplete imports and skips caching failed pages`() {
        val summary = ExternalPlaylistSummary(
            id = "PLtest",
            source = "youtube",
            title = "Big Playlist",
            author = "Author",
            url = "https://www.youtube.com/playlist?list=PLtest",
            trackCount = 500
        )
        val tracks = List(10) { i ->
            AudioTrack("yt_$i", "Track $i", "Artist $i", "https://example.com/$i")
        }

        val failedPage = ExternalPlaylistService.buildPlaylistDetailsResult(
            summary = summary,
            tracks = tracks,
            pageFetchFailed = true,
            truncatedAtLimit = false
        )
        assertTrue(failedPage.isIncomplete)
        assertFalse(failedPage.incompleteReason.isNullOrBlank())
        assertFalse(ExternalPlaylistService.shouldCachePlaylistDetails(tracks.size, pageFetchFailed = true))

        val truncated = ExternalPlaylistService.buildPlaylistDetailsResult(
            summary = summary,
            tracks = tracks,
            pageFetchFailed = false,
            truncatedAtLimit = true,
            maxTracks = 300
        )
        assertTrue(truncated.isIncomplete)
        assertTrue(truncated.incompleteReason.orEmpty().contains("300"))
        assertTrue(ExternalPlaylistService.shouldCachePlaylistDetails(tracks.size, pageFetchFailed = false))

        val complete = ExternalPlaylistService.buildPlaylistDetailsResult(
            summary = summary,
            tracks = tracks,
            pageFetchFailed = false,
            truncatedAtLimit = false
        )
        assertFalse(complete.isIncomplete)
        assertNull(complete.incompleteReason)
        assertTrue(ExternalPlaylistService.shouldCachePlaylistDetails(tracks.size, pageFetchFailed = false))
    }
}
