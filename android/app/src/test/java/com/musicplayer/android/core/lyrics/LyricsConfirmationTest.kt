package com.musicplayer.android.core.lyrics

import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.data.managers.canApproveLyrics
import com.musicplayer.android.data.managers.matchesApproval
import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class LyricsConfirmationTest {
    @Test fun sharedManualAndClockMatrix() {
        val dir = File("build/lyrics-audit")
        val input = File(dir,"confirmation.jsonl")
        org.junit.Assume.assumeTrue("Run node tools/lyrics-audit/confirmation.mjs", input.exists())
        var position = 0L
        fun tick(elapsed: Long, rate: Double): Long {
            position += (elapsed*rate).toLong()
            return position
        }
        val clock = listOf(0L,tick(1249,1.0),tick(1,1.0),tick(700,0.0),tick(20,0.0),
            tick(500,0.5),tick(1,1.0),tick(150,2.0),tick(249,2.0),tick(1,1.0),tick(399,1.0),
            tick(1,1.0),tick(1,1.0),1250,2500,900)
        assertEquals(listOf(0L,1249,1250,1250,1250,1500,1501,1801,2299,2300,2699,2700,2701,1250,2500,900),clock)
        val results = input.readLines().map { row ->
            val r = Json.parseToJsonElement(row).jsonObject
            fun field(k: String) = r.getValue(k).jsonPrimitive.content
            val t = AudioTrack(field("uid"),field("title"),field("artist"),"",durationMs=47000)
            val raw = field("raw")
            val result = (LocalLyrics.parse(t,raw) as? LyricsFetchResult.Found)?.copy(originalText=raw)
                ?: return@map "000"
            val key = LocalLyrics.key(t)
            val p = LyricsUiState.Ready(t.id,emptyList(),raw,result.source,originalText=raw,recordingKey=key)
            val auto = matchesApproval(null,key,result)
            val manual = field("click")=="true" && canApproveLyrics(p,p,key) && matchesApproval(p,key,result)
            assertFalse(canApproveLyrics(p,p.copy(),key))
            assertFalse(canApproveLyrics(p,p,key+"x"))
            assertFalse(matchesApproval(p,key,result.copy(originalText=raw+"x")))
            assertFalse(matchesApproval(p,key+"x",result))
            if (manual) for (ms in clock) {
                val mode = field("mode")
                val line = LrcParser.findActiveLineIndex(result.syncedLines,ms)
                assertEquals(row,if(mode!="plain" && ms in 1250L until 2700L) 0 else -1,line)
                val word = result.syncedLines.getOrNull(line)?.words?.indexOfFirst { ms>=it.startMs && ms<it.endMs } ?: -1
                assertEquals(row,when {
                    mode!="words" -> -1
                    ms in 1250L until 1501L -> 0
                    ms in 2300L until 2700L -> 1
                    else -> -1
                },word)
            }
            "1" + (if(auto) "1" else "0") + (if(manual) "1" else "0")
        }
        assertEquals(3600,results.size)
        assertEquals(1260,results.count { it=="101" })
        assertTrue(results.none { it[1]=='1' })
        File(dir,"confirmation-android.txt").writeText(results.joinToString("\n"))
    }
}
