package com.musicplayer.android.ui

import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.ui.screens.homeFeaturedTracks
import com.musicplayer.android.ui.screens.homePlayableFeaturedTracks
import com.musicplayer.android.ui.screens.homeShelfLayout
import org.junit.Assert.*
import org.junit.Test

class HomeShelfLayoutTest {
    @Test
    fun `cards fit actual content at phone tablet and accessibility widths`() {
        for (contentWidth in listOf(256f, 280f, 296f, 328f, 360f, 480f, 600f, 840f)) {
            for (fontScale in listOf(1f, 1.15f, 1.3f, 1.5f, 2f)) {
                val metrics = homeShelfLayout(contentWidth, fontScale)
                assertTrue(metrics.cardWidthDp > 0 && metrics.cardWidthDp <= contentWidth)
                assertTrue(metrics.genreWidthDp > 0 && metrics.genreWidthDp <= contentWidth)
                assertTrue(metrics.similarColumnWidthDp <= contentWidth)
                assertTrue(metrics.artworkSizeDp <= 64f)
                // Playlist has 48dp play target, 8dp start padding and 9dp artwork gap.
                assertTrue("Metadata needs meaningful room at $contentWidth/$fontScale",
                    metrics.cardWidthDp - metrics.artworkSizeDp - 48f - 8f - 9f >= 120f)
            }
        }
    }

    @Test
    fun `standard scale previews next card while larger text receives more space`() {
        val standard = homeShelfLayout(360f, 1f)
        val large = homeShelfLayout(360f, 1.5f)
        assertTrue(standard.cardWidthDp < 360f)
        assertTrue(large.cardWidthDp > standard.cardWidthDp)
        assertTrue(large.artworkSizeDp < standard.artworkSizeDp)
        assertTrue(large.genreWidthDp > standard.genreWidthDp)
        assertEquals(316f, homeShelfLayout(900f, 1f).cardWidthDp)
        assertEquals(360f, homeShelfLayout(900f, 1.5f).cardWidthDp)
    }

    @Test
    fun `featured tracks retain order limits and exact source identities`() {
        val online = (1..16).map { track("youtube_$it") }
        val local = (1..10).map { track("local_$it", local = true) }
        assertEquals(online.take(12) + local.take(4), homeFeaturedTracks(online, local))
        assertEquals(local.take(6), homeFeaturedTracks(emptyList(), local))
        val crossSource = track("soundcloud_1")
        assertEquals(listOf(online.first(), crossSource), homeFeaturedTracks(listOf(online.first(), crossSource, online.first()), emptyList()))
    }

    @Test
    fun `offline playable featured queue includes only local or downloaded tracks in visible order`() {
        val remote = track("youtube_1")
        val otherProvider = track("soundcloud_1")
        val notDownloaded = track("youtube_2")
        val local = track("local_3", local = true)
        val all = listOf(remote, otherProvider, local, notDownloaded)
        assertEquals(all, homePlayableFeaturedTracks(all, true, emptySet()))
        val playable = homePlayableFeaturedTracks(all, false, setOf("youtube_1"))
        assertEquals(listOf(remote, local), playable)
        assertEquals(1, playable.indexOfFirst { it.id == local.id })
        assertEquals(-1, playable.indexOfFirst { it.id == otherProvider.id })
        assertTrue(homePlayableFeaturedTracks(listOf(remote), false, emptySet()).isEmpty())
    }

    private fun track(id: String, local: Boolean = false) =
        AudioTrack(id, "Fixture $id", "Synthetic Artist", "fixture://$id", isLocal = local)
}
