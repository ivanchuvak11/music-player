package com.musicplayer.android.core.audio

import android.net.Uri
import com.musicplayer.android.core.online.ExternalPlaylistService
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@UnstableApi
class Wave3PlaybackAndStreamingRegressionTest {

    @Test
    fun hlsValidator_acceptsMethodNoneAndRelativeSegments() {
        val mediaPlaylist = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-KEY:METHOD=NONE
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:4.0,
            seg0.m4s
            #EXTINF:4.0,
            ../segments/seg1.m4s
        """.trimIndent()

        val result = HlsManifestValidator.validateManifest(
            playlistText = mediaPlaylist,
            baseUrl = "https://cdn.example/tracks/42/hls/playlist.m3u8"
        )
        assertEquals(HlsManifestValidator.HlsValidationResult.VALID_UNENCRYPTED, result)

        val uris = HlsManifestValidator.extractMediaSegmentUris(
            mediaPlaylist,
            "https://cdn.example/tracks/42/hls/playlist.m3u8"
        )
        assertEquals(
            listOf(
                "https://cdn.example/tracks/42/hls/seg0.m4s",
                "https://cdn.example/tracks/42/segments/seg1.m4s"
            ),
            uris
        )
    }

    @Test
    fun hlsValidator_rejectsMasterPlaylistWithEncryptedChild() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=128000
            media/encrypted.m3u8
        """.trimIndent()
        val childEncrypted = """
            #EXTM3U
            #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://fairplay.example/key"
            seg0.m4s
        """.trimIndent()

        val result = HlsManifestValidator.validateManifest(
            playlistText = master,
            baseUrl = "https://cdn.example/master.m3u8",
            fetchVariant = { childUrl ->
                if (childUrl == "https://cdn.example/media/encrypted.m3u8") childEncrypted else null
            }
        )
        assertEquals(HlsManifestValidator.HlsValidationResult.ENCRYPTED_DRM, result)
    }

    @Test
    fun urlClassifiers_ignoreQueryParamSpoofing() {
        assertTrue(HlsManifestValidator.isHlsUrl("https://cdn.example/audio/index.m3u8?token=abc"))
        assertFalse(HlsManifestValidator.isHlsUrl("https://api.example/stream?ref=fake.m3u8"))

        assertTrue(HlsManifestValidator.isDirectGoogleVideoUrl("https://rr3---sn-123.googlevideo.com/videoplayback?id=1"))
        assertFalse(HlsManifestValidator.isDirectGoogleVideoUrl("https://evil.example/proxy?next=https://googlevideo.com/videoplayback"))
    }

    @Test
    fun classifyStreamResponse_rejectsEmpty200_andDetectsHlsAndProgressive() {
        assertEquals(
            MusicPlayerService.Companion.StreamProbeResult.UNPLAYABLE,
            MusicPlayerService.classifyStreamResponse(200, "audio/mpeg", ByteArray(0))
        )
        assertEquals(
            MusicPlayerService.Companion.StreamProbeResult.PLAYABLE_HLS,
            MusicPlayerService.classifyStreamResponse(
                200,
                "application/vnd.apple.mpegurl",
                "#EXTM3U\nseg0.m4s\n".toByteArray()
            )
        )
        assertEquals(
            MusicPlayerService.Companion.StreamProbeResult.UNPLAYABLE,
            MusicPlayerService.classifyStreamResponse(
                200,
                "application/vnd.apple.mpegurl",
                "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://k\"\nseg0.m4s\n".toByteArray()
            )
        )
        assertEquals(
            MusicPlayerService.Companion.StreamProbeResult.PLAYABLE_PROGRESSIVE,
            MusicPlayerService.classifyStreamResponse(
                206,
                "audio/mpeg",
                byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64)
            )
        )
    }

    @Test
    fun bluetoothAutoResumeGuard_doesNotResumeAfterManualPauseOrPausedDisconnect() {
        val guard = BluetoothAutoResumeGuard()

        // Manual pause + BT connect -> must NOT resume
        guard.onPlaybackStarted()
        guard.onManualPause()
        assertFalse(guard.consumeAutoResumeAllowed(btAutoResumeEnabled = true))

        // BT disconnect while already paused + BT connect -> must NOT resume
        guard.onBluetoothDisconnected(wasPlaying = false)
        assertFalse(guard.consumeAutoResumeAllowed(btAutoResumeEnabled = true))

        // BT disconnect while playing + BT connect -> DOES resume once
        guard.onPlaybackStarted()
        guard.onBluetoothDisconnected(wasPlaying = true)
        assertTrue(guard.consumeAutoResumeAllowed(btAutoResumeEnabled = true))
        assertFalse(guard.consumeAutoResumeAllowed(btAutoResumeEnabled = true))
    }

    @Test
    fun dynamicLruCacheEvictor_immediatelyEvictsOldestSpansWhenLimitLowered() {
        val evictor = DynamicLruCacheEvictor(1_000L)
        val removedKeys = mutableListOf<String>()
        val cache = Proxy.newProxyInstance(
            Cache::class.java.classLoader,
            arrayOf(Cache::class.java)
        ) { _, method, args ->
            if (method.name == "removeSpan") {
                val span = args[0] as CacheSpan
                removedKeys.add(span.key)
                evictor.onSpanRemoved(cachePlaceholder(), span)
            }
            null
        } as Cache

        val s1 = CacheSpan("k1", 0L, 400L, 100L, null)
        val s2 = CacheSpan("k2", 0L, 400L, 200L, null)
        val s3 = CacheSpan("k3", 0L, 200L, 300L, null)
        evictor.onSpanAdded(cache, s1)
        evictor.onSpanAdded(cache, s2)
        evictor.onSpanAdded(cache, s3)
        assertEquals(1_000L, evictor.trackedSizeBytes)

        evictor.updateMaxBytes(cache, 400L)
        assertTrue("Expected size <= 400, got ${evictor.trackedSizeBytes}", evictor.trackedSizeBytes <= 400L)
        assertEquals(listOf("k1", "k2"), removedKeys)
    }

    @Test
    fun playerController_isTransientPlaybackError_classifiesHttpAndNetworkErrors() {
        fun httpErr(code: Int): PlaybackException {
            val cause = HttpDataSource.InvalidResponseCodeException(
                code,
                "HTTP $code",
                IOException("HTTP $code"),
                emptyMap(),
                DataSpec(Uri.EMPTY),
                ByteArray(0)
            )
            return PlaybackException("Err $code", cause, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        }

        assertTrue(PlayerControllerImpl.isTransientPlaybackError(httpErr(429)))
        assertTrue(PlayerControllerImpl.isTransientPlaybackError(httpErr(503)))
        assertTrue(PlayerControllerImpl.isTransientPlaybackError(httpErr(502)))
        assertTrue(PlayerControllerImpl.isTransientPlaybackError(httpErr(403)))
        assertTrue(PlayerControllerImpl.isTransientPlaybackError(httpErr(410)))
        assertFalse(PlayerControllerImpl.isTransientPlaybackError(httpErr(404)))

        val drmErr = PlaybackException("DRM", null, PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED)
        assertFalse(PlayerControllerImpl.isTransientPlaybackError(drmErr))
    }

    @Test
    fun playerController_mergeRestoredQueue_scalesLinearlyForLargeQueues() {
        val prev = (0 until 5_000).map { i ->
            AudioTrack("youtube_t$i", "Track $i", "Artist $i", "https://ex/$i", durationMs = 0L)
        }
        val incoming = (0 until 5_000).map { i ->
            AudioTrack("youtube_t$i", "Track $i", "Artist $i", "https://ex/$i", durationMs = if (i == 42) 185_000L else 0L)
        }
        val startNs = System.nanoTime()
        val merged = PlayerControllerImpl.mergeRestoredQueue(prev, incoming)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        assertEquals(5_000, merged.size)
        assertEquals(185_000L, merged[42].durationMs)
        assertTrue("Expected fast O(N) merge (<500ms), took ${elapsedMs}ms", elapsedMs < 500L)
    }

    @Test
    fun externalPlaylistService_rejectsExpiredUrlAndCoalescesConcurrentResolves() {
        val expiredUrl = "https://cf-media.sndcdn.com/audio.mp3?expires=1000"
        val futureUrl = "https://cf-media.sndcdn.com/audio.mp3?expires=2000000000"
        assertEquals(1000L, ExternalPlaylistService.extractUrlExpiresEpochSec(expiredUrl))
        assertFalse(ExternalPlaylistService.isCachedStreamUrlFresh(expiredUrl, cachedAtMs = 1_500_000L, nowMs = 1_500_000L))
        assertTrue(ExternalPlaylistService.isCachedStreamUrlFresh(futureUrl, cachedAtMs = 1_000L, nowMs = 2_000L))
        assertNull(ExternalPlaylistService.extractUrlExpiresEpochSec("https://cdn.example/no-expiry.mp3"))

        val calls = AtomicInteger(0)
        val pageUrl = "https://soundcloud.com/test/single-flight-${System.nanoTime()}"
        val executor = Executors.newFixedThreadPool(8)
        val latch = CountDownLatch(1)
        val futures = (1..8).map {
            executor.submit<String?> {
                latch.await()
                ExternalPlaylistService.resolveWithSingleFlight(pageUrl) {
                    calls.incrementAndGet()
                    Thread.sleep(60)
                    "https://cf-media.sndcdn.com/resolved.mp3?expires=2999999999"
                }
            }
        }
        latch.countDown()
        val results = futures.map { it.get(5, TimeUnit.SECONDS) }
        executor.shutdown()

        assertEquals(1, calls.get())
        assertTrue(results.all { it == "https://cf-media.sndcdn.com/resolved.mp3?expires=2999999999" })
    }

    private fun cachePlaceholder(): Cache = Proxy.newProxyInstance(
        Cache::class.java.classLoader,
        arrayOf(Cache::class.java)
    ) { _, _, _ -> null } as Cache
}
