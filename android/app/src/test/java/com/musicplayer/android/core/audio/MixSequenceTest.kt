package com.musicplayer.android.core.audio

import org.junit.Test
import org.junit.Assert.assertEquals

class MixSequenceTest {
    private fun song(title: String, artist: String, genre: String) =
        AudioTrack("$artist:$title", title, artist, "", genre = genre)

    private fun verify(label: String, origin: AudioTrack, current: AudioTrack,
                       pool: List<AudioTrack>, expected: List<Int>) {
        val ranked = MixSequence.rank(pool, current, origin)
        assertEquals(label, expected, ranked.map { pool.indexOf(it) })
    }

    @Test fun syntheticOrder() {
        verify("declared genre beats ambiguous title", song("Rock garden","A","jazz"), song("Rock garden","A","jazz"),
            listOf(song("Rock anthem","B","rock"), song("Live Forever","C","jazz"), song("Untitled","C","jazz")), listOf(1))
        verify("Український джаз", song("Мої хвилі", "Астра", "джаз"), song("Мої хвилі", "Астра", "джаз"),
            listOf(song("Power", "Loud", "metal"), song("Night", "Cloud", "jazz"), song("Світанок", "Липа", "jazz")), listOf(2, 1))
        verify("artist and versions", song("North", "Amber", ""), song("North", "Amber", ""),
            listOf(song("Else", "Guest", ""), song("South (Remix)", "Amber", ""), song("West", "Amber - Topic", "")), listOf(2))
        verify("genre drift", song("Start", "Alpha", "ambient"), song("Step", "Beta", "ambient"),
            listOf(song("Dance", "Beta", "techno"), song("Glow", "Gamma", "ambient"), song("Heat", "Alpha", "metal")), listOf(1))
        verify("weak", song("Untitled", "Unknown", ""), song("Untitled", "Unknown", ""),
            listOf(song("Hello", "Other", ""), song("Title", "Unknown", "")), listOf())
        verify("diversity", song("Root", "Origin", "folk"), song("Root", "Origin", "folk"),
            listOf(song("First", "Artist A", "folk"), song("Second", "Artist A", "folk"), song("Third", "Artist B", "folk")), listOf(0, 2, 1))
        verify("explicit mood", song("Chill", "North", "lofi"), song("Chill", "North", "lofi"),
            listOf(song("Day", "Guest", "lo fi"), song("Chill rain", "South", "lofi")), listOf(1, 0))
        verify("current artist", song("Вітер", "Бузок", "рок"), song("Night", "Beacon", "rock"),
            listOf(song("Sky", "Other", "rock"), song("Dust", "Beacon", "rock")), listOf(1, 0))
        verify("cross script", song("Річка", "Ліра", "хіп хоп"), song("Річка", "Ліра", "хіп хоп"),
            listOf(song("Місто", "Ліра", "metal"), song("Thin ice", "Other", "rap"), song("Пісня", "Тінь", "реп")), listOf(2, 1))
        verify("no substring style", song("Rocket", "North", ""), song("Rocket", "North", ""),
            listOf(song("Beat", "South", "rock")), listOf())
        verify("anchor survives sparse metadata", song("Shore", "Amber", ""), song("Sun", "Beacon", ""),
            listOf(song("Cloud", "Beacon", ""), song("Moon", "Amber", "")), listOf(1))
    }
}
