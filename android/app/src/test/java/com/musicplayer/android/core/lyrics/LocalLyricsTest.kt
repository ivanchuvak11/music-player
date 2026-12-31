package com.musicplayer.android.core.lyrics

import com.musicplayer.android.core.audio.AudioTrack
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalLyricsTest {
    @get:Rule val folder = TemporaryFolder()
    private val t = AudioTrack("video_1","Іскра","Я & Ти","",durationMs=60000)
    @Test fun identity() {
        val raw = "[ti:ІСКРА]\n[ar:Я & Ти]\n[00:01]A"
        assertTrue(LocalLyrics.parse(t,raw) is LyricsFetchResult.Found)
        for (version in listOf("Live","Remix","Cover","Clean","Explicit","Instrumental","Official Video")) {
            assertEquals(LyricsFetchResult.NotFound,LocalLyrics.parse(t.copy(title=t.title+" "+version),raw))
        }
        for (other in listOf(t.copy(artist="Я"),t.copy(title="Iskra"),t.copy(artist="Інші"))) {
            assertEquals(LyricsFetchResult.NotFound,LocalLyrics.parse(other,raw))
        }
    }
    @Test fun clock() {
        val raw = "[offset:+100]\n[00:01.101][00:03.1]A\n[00:02.10]\n[00:04]B"
        val lines = (LocalLyrics.parse(t,raw) as LyricsFetchResult.Found).syncedLines
        assertEquals(listOf(1001L,3000L,3900L),lines.map { it.timestampMs })
        assertEquals(listOf(-1,0,0,-1,2,1,0,0),listOf(1000L,1001L,1999L,2000L,3900L,3000L,1001L,1001L).map { LrcParser.findActiveLineIndex(lines,it) })
        for (bad in listOf("[00:99]A","[01:01]B","[offset:bad]\n[00:01]B")) assertTrue((LocalLyrics.parse(t,bad) as LyricsFetchResult.Found).syncedLines.isEmpty())
        assertEquals(LyricsFetchResult.NotFound,LocalLyrics.parse(t,"[ti:Іскра]"))
    }
    @Test fun storage() = runBlocking {
        val service = LyricsService(OkHttpClient.Builder().addInterceptor { error("network disabled") }.build(),folder.root)
        service.saveCustomLrc(t,"A\nB")
        assertEquals("A\nB",(service.fetchLyrics(t,true) as LyricsFetchResult.Found).plainLyrics)
        for (other in listOf(t.copy(id="video_2"), t.copy(durationMs=70000), t.copy(isLiveStream=true),
            t.copy(title="Іскра (live)"),t.copy(artist="Я"))) assertEquals(LyricsFetchResult.NotFound,service.fetchLyrics(other))
        service.saveCustomLrc(t,"[00:03]C")
        assertEquals("C",(service.fetchLyrics(t) as LyricsFetchResult.Found).syncedLines.single().text)
    }
}
