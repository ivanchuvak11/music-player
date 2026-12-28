package com.musicplayer.android.core.audio

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import com.musicplayer.android.core.database.CachedTrackDao
import com.musicplayer.android.core.database.CachedTrackEntity
import com.musicplayer.android.core.network.MusicApiService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import com.musicplayer.android.core.search.MusicSearchUseCase

@androidx.annotation.OptIn(UnstableApi::class)
class Milestone1RegressionTest {

    @Test
    fun offlineSearchUsesDownloadedTracksDaoEvenWhenAllCachedIsMetadataOnly() = runBlocking {
        val tempFile = File.createTempFile("dl_track", ".m4a").apply {
            writeBytes(ByteArray(60_000))
            deleteOnExit()
        }
        val downloadedEntity = CachedTrackEntity(
            id = "youtube_abc12345678",
            title = "Downloaded Anthem",
            artist = "Test Artist",
            localFilePath = tempFile.absolutePath,
            originalUrl = "https://cdn.example/track.m4a",
            durationMs = 180_000L,
            cachedAtTimestamp = 1_000L
        )
        val metadataOnly = CachedTrackEntity(
            id = "soundcloud_999",
            title = "Downloaded Anthem Metadata",
            artist = "Other",
            localFilePath = null,
            originalUrl = "https://cdn.example/meta.mp3",
            durationMs = 180_000L,
            cachedAtTimestamp = 2_000L
        )
        val getDownloadedCalls = AtomicInteger(0)
        val getAllCalls = AtomicInteger(0)

        val daoProxy = Proxy.newProxyInstance(
            CachedTrackDao::class.java.classLoader,
            arrayOf(CachedTrackDao::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getDownloadedTracksSync" -> {
                    getDownloadedCalls.incrementAndGet()
                    listOf(downloadedEntity)
                }
                "getAllCachedTracksSync" -> {
                    getAllCalls.incrementAndGet()
                    listOf(metadataOnly)
                }
                else -> null
            }
        } as CachedTrackDao

        val apiProxy = Proxy.newProxyInstance(
            MusicApiService::class.java.classLoader,
            arrayOf(MusicApiService::class.java)
        ) { _, _, _ -> throw AssertionError("Network must not be called offline") } as MusicApiService

        val useCase = MusicSearchUseCase(
            apiService = apiProxy,
            cachedTrackDao = daoProxy,
            isOnline = { false }
        )

        val result = useCase.search(
            query = "Downloaded Anthem",
            backendBaseUrl = "https://api.example.com/"
        )
        assertTrue(result.isOfflineFallback)
        assertEquals(1, getDownloadedCalls.get())
        assertEquals(0, getAllCalls.get())
        assertEquals(1, result.tracks.size)
        assertEquals("abc12345678", result.tracks.first().externalId)
    }

    @Test
    fun audioCacheManagerBypassesLocalFilesRadioAndUnknownLengthFlag() {
        assertTrue(AudioCacheManager.shouldBypassCache("file", "local_1", 0))
        assertTrue(AudioCacheManager.shouldBypassCache("content", "local_2", 0))
        assertTrue(AudioCacheManager.shouldBypassCache("asset", "asset_1", 0))
        assertTrue(AudioCacheManager.shouldBypassCache("https", "radio_101", 0))
        assertTrue(AudioCacheManager.shouldBypassCache("https", "youtube_live1234567", DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN))
        assertFalse(AudioCacheManager.shouldBypassCache("https", "youtube_abc12345678", 0))
    }

    @Test
    fun dynamicLruCacheEvictorTerminatesEvenIfRemoveSpanDoesNotInvokeCallback() {
        val evictor = DynamicLruCacheEvictor(initialMaxBytes = 100L)
        val removeCalls = AtomicInteger(0)
        val cacheProxy = Proxy.newProxyInstance(
            Cache::class.java.classLoader,
            arrayOf(Cache::class.java)
        ) { _, method, _ ->
            if (method.name == "removeSpan") {
                removeCalls.incrementAndGet()
            }
            null
        } as Cache

        val span1 = CacheSpan("k1", 0L, 60L, 1L, null)
        val span2 = CacheSpan("k2", 0L, 60L, 2L, null)
        evictor.onSpanAdded(cacheProxy, span1)
        evictor.onSpanAdded(cacheProxy, span2)

        assertTrue(removeCalls.get() >= 1)
        assertTrue(evictor.trackedSizeBytes <= 100L)
    }
}
