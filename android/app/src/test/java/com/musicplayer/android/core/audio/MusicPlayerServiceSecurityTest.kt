package com.musicplayer.android.core.audio

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPlayerServiceSecurityTest {

    @Test
    fun sanitizeUrlForLog_stripsSignedQueryParamsAndFragment() {
        val signed = "https://rr3---sn-abc.googlevideo.com/videoplayback?expire=123456&sig=SECRET_SIG&token=TOPSECRET#frag"
        val sanitized = MusicPlayerService.sanitizeUrlForLog(signed)
        assertEquals("https://rr3---sn-abc.googlevideo.com/videoplayback", sanitized)
        assertFalse(sanitized.contains("SECRET_SIG"))
        assertFalse(sanitized.contains("TOPSECRET"))
        assertEquals("<empty>", MusicPlayerService.sanitizeUrlForLog("   "))
    }

    @Test
    fun isAuthorizedWidgetIntent_rejectsMissingTokenAndAcceptsInternalToken() {
        assertFalse(MusicPlayerService.isAuthorizedWidgetIntent(null))

        val unauthorized = object : Intent() {
            override fun getStringExtra(name: String?): String? = null
        }
        assertFalse(MusicPlayerService.isAuthorizedWidgetIntent(unauthorized))

        val spoofed = object : Intent() {
            override fun getStringExtra(name: String?): String? = "spoofed-token"
        }
        assertFalse(MusicPlayerService.isAuthorizedWidgetIntent(spoofed))

        val authorized = object : Intent() {
            override fun getStringExtra(name: String?): String? =
                if (name == MusicPlayerService.EXTRA_INTERNAL_TOKEN) MusicPlayerService.internalActionToken else null
        }
        assertTrue(MusicPlayerService.isAuthorizedWidgetIntent(authorized))
    }

    @Test
    fun getCachedProbeResult_returnsFreshValueAndExpiresStaleEntriesWithoutNetwork() {
        MusicPlayerService.clearProbeCacheForTesting()
        try {
            val url = "https://example.com/api/soundcloud/tracks/42/stream"
            assertNull(MusicPlayerService.getCachedProbeResult(url, nowMs = 1_000L))

            MusicPlayerService.putCachedProbeResultForTesting(
                url = url,
                result = MusicPlayerService.Companion.StreamProbeResult.PLAYABLE_HLS,
                cachedAtMs = 1_000L
            )
            assertEquals(
                MusicPlayerService.Companion.StreamProbeResult.PLAYABLE_HLS,
                MusicPlayerService.getCachedProbeResult(url, nowMs = 5_000L)
            )
            assertNull(MusicPlayerService.getCachedProbeResult(url, nowMs = 25_000L))
        } finally {
            MusicPlayerService.clearProbeCacheForTesting()
        }
    }
}
