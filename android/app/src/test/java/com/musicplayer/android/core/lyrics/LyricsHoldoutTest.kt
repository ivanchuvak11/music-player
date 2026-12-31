package com.musicplayer.android.core.lyrics

import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.PlaybackState
import com.musicplayer.android.data.managers.LyricsManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LyricsHoldoutTest {
    @get:Rule val folder = TemporaryFolder()
    private val t = AudioTrack("video_A","Небо","Q","",durationMs=78000)
    private fun service() = LyricsService(OkHttpClient.Builder().addInterceptor { error("network") }.build(),folder.root)

    @Test fun sharedCases() {
        val rows = Json.parseToJsonElement(File("../../tools/lyrics-audit/holdout.json").readText()).jsonArray
        assertEquals(18,rows.size)
        for (item in rows) {
            val row = item.jsonArray
            val label = row[0].jsonPrimitive.content
            val result = LocalLyrics.parse(t,row[1].jsonPrimitive.content) as? LyricsFetchResult.Found
            val lines = result?.syncedLines.orEmpty()
            val words = lines.flatMap { it.words }
            val mode = when {
                result == null -> "reject"
                words.isNotEmpty() -> "words"
                lines.isNotEmpty() -> "line"
                else -> "plain"
            }
            assertEquals(label,row[2].jsonPrimitive.content,mode)
            assertEquals(label,row[3].jsonPrimitive.content,result?.plainLyrics ?: lines.joinToString("\n") { it.text })
            assertEquals(label,row.getOrNull(4)?.jsonArray?.map { pair -> pair.jsonArray.map { it.jsonPrimitive.long } }.orEmpty(),
                words.map { listOf(it.startMs,it.endMs) })
        }
    }

    @Test fun fallbackIsolation() {
        val original = LocalLyrics.key(t)
        try {
            LyricsPlayback.resolved(t.id,"youtube_versionA")
            val variant = LocalLyrics.key(LyricsPlayback.recording(t))
            assertNotEquals(original,variant)
            LyricsPlayback.resolved(t.id,"youtube_versionB")
            assertNotEquals(variant,LocalLyrics.key(LyricsPlayback.recording(t)))
            LyricsPlayback.resolved(t.id)
            assertEquals(original,LocalLyrics.key(LyricsPlayback.recording(t)))
        } finally { LyricsPlayback.clear() }
    }

    @Test fun identityAndLegacy() = runBlocking {
        val s = service()
        val early = t.copy(durationMs=0)
        val legacy = File(folder.root,"local_lyrics/"+LocalLyrics.legacyKey(early)+".txt")
        legacy.parentFile!!.mkdirs()
        legacy.writeText("Phase A")
        assertEquals("Phase A",(s.fetchLyrics(t) as LyricsFetchResult.Found).plainLyrics)
        s.saveCustomLrc(early,"Phase B")
        assertEquals("Phase B",(s.fetchLyrics(t) as LyricsFetchResult.Found).plainLyrics)
        assertEquals("Phase B",(s.fetchLyrics(t.copy(durationMs=78900)) as LyricsFetchResult.Found).plainLyrics)
        assertEquals(LyricsFetchResult.NotFound,s.fetchLyrics(t.copy(durationMs=80500)))
        assertEquals("Phase A",legacy.readText())
        assertEquals("Phase B",(s.fetchLyrics(t) as LyricsFetchResult.Found).plainLyrics)
        assertEquals(LyricsFetchResult.NotFound,s.fetchLyrics(t.copy(id="video_A@video_B")))
        assertEquals(LyricsFetchResult.NotFound,s.saveCustomLrc(t,"[ti:Wrong]\n[00:01]Q"))
        assertEquals("Phase B",(s.fetchLyrics(t) as LyricsFetchResult.Found).plainLyrics)
    }

    @Test fun manualApprovalThroughManager() = runBlocking {
        val track = t.copy(isLocal=true,audioUrl=File(folder.root,"sample.wav").path)
        val sidecar = File(folder.root,"sample.lrc")
        sidecar.writeText("[00:01]Kite")
        val state = MutableStateFlow(PlaybackState(currentTrack=track))
        val owner = CoroutineScope(coroutineContext + SupervisorJob())
        val seeks = mutableListOf<Long>()
        val manager = LyricsManager(owner,state,{ seeks.add(it) },{ service() })
        suspend fun ready() = withTimeout(5000) { manager.lyricsState.filterIsInstance<LyricsUiState.Ready>().first() }
        try {
            manager.loadLyricsForCurrentTrack()
            val old = ready()
            assertFalse(old.verified)
            sidecar.writeText("[00:03]Lynx")
            manager.confirmLyrics(old)
            val changed = ready()
            assertEquals("Lynx",changed.plainLyrics)
            assertFalse(changed.verified)
            manager.confirmLyrics(old)
            assertSame(changed,manager.lyricsState.value)
            manager.confirmLyrics(changed)
            val confirmed = ready()
            assertTrue(confirmed.verified)
            val line = confirmed.syncedLines.single()
            manager.seekToLyricLine(line)
            assertEquals(listOf(3000L),seeks)
            sidecar.writeText("[00:02]Nova")
            manager.loadLyricsForCurrentTrack()
            assertEquals("Nova",ready().plainLyrics)
            assertFalse(ready().verified)
            val key = LocalLyrics.key(track)
            val before = state.value
            assertTrue(manager.importLyricsForCurrentTrack("[00:04]Arc",before,key))
            assertTrue(manager.importLyricsForCurrentTrack("[00:05]Lyn",before,key))
            state.value = PlaybackState(currentTrack=t.copy(id="next"))
            manager.loadLyricsForCurrentTrack()
            assertFalse(manager.importLyricsForCurrentTrack("Wrong",before,key))
            withTimeout(5000) { manager.lyricsState.first { it is LyricsUiState.NotFound } }
            state.value = before
            manager.loadLyricsForCurrentTrack()
            val restored = ready()
            assertEquals("Lyn",restored.plainLyrics)
            assertFalse(restored.verified)
            manager.confirmLyrics(restored)
            state.value = PlaybackState(currentTrack=t.copy(id="other"))
            manager.loadLyricsForCurrentTrack()
            withTimeout(5000) { manager.lyricsState.first { it is LyricsUiState.NotFound } }
            manager.seekToLyricLine(line)
            assertEquals(1,seeks.size)
        } finally { owner.cancel() }
    }
}
