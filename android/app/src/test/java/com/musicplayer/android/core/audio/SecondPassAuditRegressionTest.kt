package com.musicplayer.android.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.musicplayer.android.core.online.YouTubeExtractorService

class SecondPassAuditRegressionTest {

    @Test
    fun youtubeExtractVideoId_parsesExactVParamShortsAndIgnoresGoogleVideoHostOnly() {
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeExtractorService.extractVideoIdFromUrl("https://www.youtube.com/watch?prev=wrong&v=dQw4w9WgXcQ&list=PL123")
        )
        assertNull(
            YouTubeExtractorService.extractVideoIdFromUrl("https://www.youtube.com/watch?prev=not_a_video_id")
        )
        assertEquals(
            "abc12345678",
            YouTubeExtractorService.extractVideoIdFromUrl("https://www.youtube.com/shorts/abc12345678?feature=share")
        )
        assertEquals(
            "live9876543",
            YouTubeExtractorService.extractVideoIdFromUrl("https://www.youtube.com/live/live9876543")
        )
        assertNull(
            YouTubeExtractorService.extractVideoIdFromUrl("https://rr1---sn.googlevideo.com/videoplayback?id=1")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            YouTubeExtractorService.extractVideoIdFromUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&note=googlevideo.com")
        )
    }

    @Test
    fun autoplayContextualCache_filtersExistingAndUnplayableAndExpiresByTtl() {
        AutoplayService.clearCache()
        UnplayableTrackRegistry.clearAllForTests()
        try {
            val t1 = AudioTrack("youtube_1", "Keep", "Artist", "https://ex/1")
            val t2 = AudioTrack("youtube_2", "AlreadyQueued", "Artist", "https://ex/2")
            val t3 = AudioTrack("youtube_3", "Blocked", "Artist", "https://ex/3")
            AutoplayService.putContextualCacheForTesting("seed_16", listOf(t1, t2, t3), cachedAtMs = 1_000L)

            UnplayableTrackRegistry.markUnplayable("youtube_3")
            val filtered = AutoplayService.getFilteredContextualCache(
                cacheKey = "seed_16",
                existingIds = setOf("youtube_2"),
                nowMs = 5_000L
            )
            assertNotNull(filtered)
            assertEquals(listOf("youtube_1"), filtered!!.map { it.id })

            val expired = AutoplayService.getFilteredContextualCache(
                cacheKey = "seed_16",
                existingIds = emptySet(),
                nowMs = 1_000L + 16L * 60L * 1000L
            )
            assertNull(expired)
        } finally {
            AutoplayService.clearCache()
            UnplayableTrackRegistry.clearAllForTests()
        }
    }
}
