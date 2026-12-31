package com.musicplayer.android.core.lyrics

import com.musicplayer.android.core.audio.AudioTrack
import kotlinx.serialization.json.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.assertEquals

// See tools/lyrics-audit/generate.mjs. No networking or audio.
class LyricsAuditTest {
    private fun JsonObject.str(k: String) = getValue(k).jsonPrimitive.content
    private fun JsonObject.track() = AudioTrack(str("uid"),str("title"),str("artist"),str("path"),
        durationMs=str("durationMs").toLong(),isLocal=str("source")=="local",isLiveStream=str("source")=="radio")

    @get:Rule val tmp = TemporaryFolder()

    @Test fun parallelBindings() = runBlocking {
        val service = LyricsService(OkHttpClient.Builder().addInterceptor { error("Network forbidden") }.build(),tmp.root)
        val tracks = (0 until 32).map { AudioTrack("test_"+it,"Збіг","Дует","",durationMs=91800L) }
        tracks.mapIndexed { i,t -> async {
            service.saveCustomLrc(t,"[00:02.420]W"+i)
        } }.awaitAll()
        repeat(8) { pass ->
            tracks.indices.map { n -> async {
                val i = (31*n+pass)%32
                val result = service.fetchLyrics(tracks[i], true) as LyricsFetchResult.Found
                assertEquals("W"+i,result.syncedLines.single().text)
            } }.awaitAll()
        }
    }

    @Test fun audit() = replay("cases","android")
    @Test fun extra() = replay("extras","android-extra")
    private fun replay(source: String, output: String) {
        val root = File("build/lyrics-audit")
        val input = File(root,source+".jsonl")
        assumeTrue(input.exists())
        File(root,output+".jsonl").bufferedWriter().use { out ->
            input.forEachLine { row ->
                val data = Json.parseToJsonElement(row).jsonObject
                val t = data.getValue("t").jsonObject.track()
                val q = data.getValue("q").jsonObject.track()
                val raw = data.str("raw")
                val hit = data.str("group") != "binding" ||
                    (LocalLyrics.parse(t,raw) is LyricsFetchResult.Found && LocalLyrics.key(t)==LocalLyrics.key(q) && LocalLyrics.compatible(t.durationMs,q.durationMs))
                val parsed = if (hit) LocalLyrics.parse(q,raw) as? LyricsFetchResult.Found else null
                val lines = parsed?.syncedLines.orEmpty()
                val words = lines.flatMap { it.words }
                val result = buildJsonObject {
                    put("ok",parsed!=null)
                    if(data.str("group") in listOf("clock","stress")){
                        put("texts",JsonArray((parsed?.plainLyrics?.lines() ?: lines.map { it.text }).map { JsonPrimitive(it) }))
                        put("starts",JsonArray(lines.map { JsonPrimitive(it.timestampMs) }))
                        put("words",JsonArray(words.map { JsonPrimitive(it.text) }))
                        put("ws",JsonArray(words.map { JsonPrimitive(it.startMs) }))
                        put("we",JsonArray(words.map { JsonPrimitive(it.endMs) }))
                        put("active",JsonArray(data["probes"]?.jsonArray.orEmpty().map {
                            JsonPrimitive(LrcParser.findActiveLineIndex(lines,it.jsonPrimitive.long))
                        }))
                    }
                }
                out.appendLine(result.toString())
            }
        }
    }
}
