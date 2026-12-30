package com.musicplayer.android.ui

import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.ui.screens.HOME_CARD_GAP_DP
import com.musicplayer.android.ui.screens.hasHomeDisplayMetadata
import com.musicplayer.android.ui.screens.homeDiscoveryItems
import com.musicplayer.android.ui.screens.homeFeaturedTracks
import com.musicplayer.android.ui.screens.homePlayableFeaturedTracks
import com.musicplayer.android.ui.screens.homeShelfLayout
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class HomeShelfLayoutTest {
    @Test
    fun `phone cards fit actual padded content and show two complete covers at normal text`() {
        for (viewport in listOf(320f, 360f, 393f, 480f, 600f, 840f)) {
            val contentWidth = viewport - 32f
            for (fontScale in listOf(1f, 1.15f, 1.3f, 1.5f, 2f)) {
                val metrics = homeShelfLayout(contentWidth, fontScale)
                assertTrue(metrics.featuredCardWidthDp in 1f..contentWidth)
                assertTrue(metrics.featuredArtworkSizeDp in 1f..metrics.featuredCardWidthDp)
                assertTrue(metrics.similarColumnWidthDp <= contentWidth)
                val reconstructed = metrics.discoveryCardWidthDp * metrics.discoveryColumns +
                    HOME_CARD_GAP_DP * (metrics.discoveryColumns - 1)
                assertEquals(contentWidth, reconstructed, 0.01f)
                if (fontScale < 1.3f) {
                    assertFalse(metrics.featuredHorizontal)
                    assertTrue("Two whole featured covers must fit at $viewport/$fontScale",
                        metrics.featuredCardWidthDp * 2 + HOME_CARD_GAP_DP <= contentWidth)
                    assertTrue(metrics.discoveryColumns >= 2)
                    assertTrue(metrics.discoveryCardWidthDp >= 136f)
                } else {
                    assertTrue(metrics.featuredHorizontal)
                    assertEquals(1, metrics.discoveryColumns)
                    assertTrue("Room for title and artist alongside cover and play",
                        metrics.featuredCardWidthDp - metrics.featuredArtworkSizeDp - 36f - 34f >= 120f)
                }
            }
        }
    }

    @Test
    fun `very narrow content and large text fall back to one wide readable column`() {
        val narrow = homeShelfLayout(218f, 1f)
        assertTrue(narrow.featuredHorizontal)
        assertEquals(1, narrow.discoveryColumns)
        val normal = homeShelfLayout(328f, 1f)
        val large = homeShelfLayout(328f, 1.5f)
        assertFalse(normal.featuredHorizontal)
        assertTrue(large.featuredHorizontal)
        assertEquals(2, normal.discoveryColumns)
        assertEquals(1, large.discoveryColumns)
        assertTrue(large.featuredCardWidthDp > normal.featuredCardWidthDp)
        assertTrue(large.featuredArtworkSizeDp < normal.featuredArtworkSizeDp)
        assertEquals(4, homeShelfLayout(808f, 1f).discoveryColumns)
    }

    @Test
    fun `discovery preview is two complete rows and expansion retains every original card`() {
        val original = (1..11).map { "playlist_$it" }
        for (columns in 1..4) {
            assertEquals(original.take(columns * 2), homeDiscoveryItems(original, columns, false))
            assertEquals(original, homeDiscoveryItems(original, columns, true))
        }
        assertEquals(emptyList<String>(), homeDiscoveryItems(emptyList<String>(), 2, false))
        assertEquals(original.take(1), homeDiscoveryItems(original.take(1), 2, false))
    }

    @Test
    fun `featured online picks never mix in arbitrary local files and retain order and source identity`() {
        val online = (1..16).map { track("youtube_$it") }
        val local = (1..10).map { track("local_$it", local = true) }
        assertEquals(online.take(12), homeFeaturedTracks(online, local))
        assertEquals(local.take(6), homeFeaturedTracks(emptyList(), local))
        val crossSource = track("soundcloud_1")
        assertEquals(listOf(online.first(), crossSource), homeFeaturedTracks(
            listOf(online.first(), crossSource, online.first()), emptyList()))
    }

    @Test
    fun `technical filenames and unknown metadata do not surface in automatically chosen home feed`() {
        val valid = track("local_valid", local = true).copy(title = "1989", artist = "Fixture Artist")
        val technical = track("local_technical", local = true).copy(
            title = "1700000000000_dzidzio-kadlak", artist = "<unknown>")
        val rawFile = track("local_mp3", local = true).copy(title = "demo.MP3")
        val noArtist = track("local_no_artist", local = true).copy(artist = "  <UNKNOWN>  ")
        val genuineArtist = track("local_genuine", local = true).copy(
            title = "A Known Song", artist = "Unknown Mortal Orchestra")
        val local = listOf(technical, valid, noArtist, rawFile, genuineArtist)
        assertFalse(hasHomeDisplayMetadata(technical))
        assertFalse(hasHomeDisplayMetadata(rawFile))
        assertFalse(hasHomeDisplayMetadata(noArtist))
        assertTrue(hasHomeDisplayMetadata(valid))
        assertTrue(hasHomeDisplayMetadata(genuineArtist))
        assertEquals(listOf(valid, genuineArtist), homeFeaturedTracks(emptyList(), local))
        // Local fallback does not mutate the original library's entries.
        assertEquals(5, local.size)
        val malformedRemote = track("youtube_bad").copy(title = "", artist = "<unknown>")
        assertEquals(listOf(valid, genuineArtist), homeFeaturedTracks(listOf(malformedRemote), local))
        val remote = track("youtube_good")
        assertEquals(listOf(remote), homeFeaturedTracks(listOf(malformedRemote, remote), local))
        assertTrue(homeFeaturedTracks(emptyList(), listOf(technical, rawFile, noArtist)).isEmpty())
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

    /** Structural regression guard: a measured sibling, never an estimated overlay inset. */
    @Test
    fun `main content uses a dedicated clipped viewport after the measured header`() {
        val sourceRoot = listOf(File("src/main/java"), File("app/src/main/java"), File("android/app/src/main/java"))
            .first { File(it, "com/musicplayer/android/ui/MainScreen.kt").isFile }
        val shell = File(sourceRoot, "com/musicplayer/android/ui/MainScreen.kt").readText()
        val viewport = File(sourceRoot, "com/musicplayer/android/ui/components/MainContentViewport.kt").readText()
        assertTrue(shell.contains("MainContentViewport("))
        assertTrue(shell.contains("top = 8.dp"))
        assertFalse(shell.contains("headerHeightPx"))
        assertFalse(shell.contains("top = headerHeightDp +"))
        val header = viewport.indexOf("header()")
        val clippedBody = viewport.indexOf("weight(1f).fillMaxWidth().clipToBounds()")
        assertTrue(header >= 0 && clippedBody > header)
        assertTrue(viewport.indexOf("content()", clippedBody) > clippedBody)
        assertTrue(shell.indexOf("// BOTTOM DOCK") > shell.indexOf("MainContentViewport("))
    }

    private fun track(id: String, local: Boolean = false) =
        AudioTrack(id, "Fixture $id", "Synthetic Artist", "fixture://$id", isLocal = local)
}
