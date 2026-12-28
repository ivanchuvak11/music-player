package com.musicplayer.android.core.audio

import com.musicplayer.android.core.online.CuratedMusicRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CuratedMusicRepositoryTest {

    private fun track(
        id: String,
        title: String,
        artist: String = "Artist",
        durationMs: Long = 180_000L,
        isLiveStream: Boolean = false
    ) = AudioTrack(
        id = id,
        title = title,
        artist = artist,
        audioUrl = "https://example.com/$id.mp3",
        durationMs = durationMs,
        isLiveStream = isLiveStream
    )

    @Test
    fun `catalog contains 10 curated playlists and 10 genres with non-empty searchQueries`() {
        assertEquals(10, CuratedMusicRepository.predefinedPlaylists.size)
        assertEquals(10, CuratedMusicRepository.predefinedGenres.size)

        CuratedMusicRepository.predefinedPlaylists.forEach { playlist ->
            assertTrue("Playlist ${playlist.id} must have searchQueries", playlist.searchQueries.isNotEmpty())
            assertTrue("Playlist ${playlist.id} must have matchTokens", playlist.matchTokens.isNotEmpty())
        }
        CuratedMusicRepository.predefinedGenres.forEach { genre ->
            assertTrue("Genre ${genre.id} must have searchQueries", genre.searchQueries.isNotEmpty())
            assertTrue("Genre ${genre.id} must have matchTokens", genre.matchTokens.isNotEmpty())
        }

        val ids = CuratedMusicRepository.predefinedPlaylists.map { it.id }.toSet()
        assertTrue(ids.contains("curated_ua_rock_indie"))
        assertTrue(ids.contains("curated_ua_rap"))
        assertTrue(ids.contains("curated_phonk"))
        assertTrue(ids.contains("curated_gaming_hype"))
    }

    @Test
    fun `isQualityCuratedTrack rejects short clips, long mixes, and junk titles`() {
        assertTrue(CuratedMusicRepository.isQualityCuratedTrack(track("youtube_1", "Good Song", durationMs = 210_000L)))
        assertFalse(CuratedMusicRepository.isQualityCuratedTrack(track("youtube_2", "Too Short", durationMs = 20_000L)))
        assertFalse(CuratedMusicRepository.isQualityCuratedTrack(track("youtube_3", "Zero Dur", durationMs = 0L)))
        assertFalse(CuratedMusicRepository.isQualityCuratedTrack(track("youtube_4", "Long Set", durationMs = 15L * 60 * 1000L)))
        assertFalse(CuratedMusicRepository.isQualityCuratedTrack(track("youtube_5", "Phonk 1 hour mix", durationMs = 200_000L)))
        assertFalse(CuratedMusicRepository.isQualityCuratedTrack(track("youtube_6", "Пісня караоке", durationMs = 200_000L)))
        assertFalse(CuratedMusicRepository.isQualityCuratedTrack(track("youtube_7", "Цікавий подкаст", durationMs = 200_000L)))
    }

    @Test
    fun `rankAndDeduplicateCuratedTracks removes near duplicates and boosts Ukrainian matches`() {
        val candidates = listOf(
            track("youtube_en", "Some Random Pop Track", artist = "Global Artist", durationMs = 200_000L),
            track("youtube_ua_1", "Вільні (Official Video)", artist = "Океан Ельзи - Topic", durationMs = 210_000L),
            track("youtube_ua_2", "Вільні (Lyrics)", artist = "Океан Ельзи", durationMs = 212_000L),
            track("youtube_junk", "Top Hits 1 hour mix", artist = "Mix Channel", durationMs = 220_000L)
        )

        val ranked = CuratedMusicRepository.rankAndDeduplicateCuratedTracks(
            tracks = candidates,
            matchTokens = listOf("океан", "вільні", "україн"),
            isUkrainian = true
        )

        assertEquals(2, ranked.size)
        assertEquals("youtube_ua_1", ranked.first().id)
        assertEquals("youtube_en", ranked.last().id)
    }

    @Test
    fun `rankAndDeduplicateCuratedTracks falls back to original list when strict filter empties it`() {
        val onlyShort = listOf(track("youtube_short", "Short Clip", durationMs = 15_000L))
        val ranked = CuratedMusicRepository.rankAndDeduplicateCuratedTracks(
            tracks = onlyShort,
            matchTokens = listOf("clip")
        )
        assertEquals(1, ranked.size)
        assertEquals("youtube_short", ranked.first().id)
    }
}
