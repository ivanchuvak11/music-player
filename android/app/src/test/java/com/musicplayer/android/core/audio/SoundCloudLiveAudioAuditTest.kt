package com.musicplayer.android.core.audio

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class SoundCloudLiveAudioAuditTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun parseTrackDto_prefersFullDurationForSnippedTrackAndFiltersBlocked() {
        val snippedJson = json.parseToJsonElement(
            """
            {
              "id": 256257257,
              "title": "Without Me",
              "duration": 30000,
              "full_duration": 290351,
              "policy": "SNIP",
              "streamable": true,
              "artwork_url": "https://i1.sndcdn.com/artworks-abc-large.jpg",
              "user": { "username": "Eminem" }
            }
            """.trimIndent()
        ).jsonObject

        val dto = SoundCloudExtractorService.parseTrackDto(snippedJson)
        assertNotNull(dto)
        assertEquals("256257257", dto!!.externalId)
        assertEquals("Eminem", dto.artist)
        assertEquals(290351L, dto.durationMs)
        assertEquals("https://i1.sndcdn.com/artworks-abc-t500x500.jpg", dto.artworkUrl)
        assertEquals("/api/soundcloud/tracks/256257257/stream", dto.streamUrl)

        val blockedJson = json.parseToJsonElement(
            """{"id": 1, "title": "Blocked", "policy": "BLOCK", "streamable": true}"""
        ).jsonObject
        assertNull(SoundCloudExtractorService.parseTrackDto(blockedJson))

        val nonStreamableJson = json.parseToJsonElement(
            """{"id": 2, "title": "NoStream", "policy": "ALLOW", "streamable": false}"""
        ).jsonObject
        assertNull(SoundCloudExtractorService.parseTrackDto(nonStreamableJson))
    }

    @Test
    fun parsePlayableTranscodings_rejectsSnippedPreviewAndEncrypted() {
        val arr = json.parseToJsonElement(
            """
            [
              {
                "url": "https://api-v2.soundcloud.com/media/1/preview/progressive",
                "preset": "mp3_1_0",
                "snipped": true,
                "format": { "protocol": "progressive", "mime_type": "audio/mpeg" }
              },
              {
                "url": "https://api-v2.soundcloud.com/media/1/stream/encrypted-hls",
                "preset": "aac_160k",
                "snipped": false,
                "format": { "protocol": "encrypted-hls", "mime_type": "audio/mp4" }
              },
              {
                "url": "https://api-v2.soundcloud.com/media/1/stream/hls_96",
                "preset": "aac_96k",
                "snipped": false,
                "format": { "protocol": "hls", "mime_type": "audio/mp4" }
              },
              {
                "url": "https://api-v2.soundcloud.com/media/1/stream/hls_160",
                "preset": "aac_160k",
                "snipped": false,
                "format": { "protocol": "hls", "mime_type": "audio/mp4" }
              }
            ]
            """.trimIndent()
        ).jsonArray

        val candidates = SoundCloudExtractorService.parsePlayableTranscodings(arr)
        assertEquals(2, candidates.size)
        val best = candidates.maxByOrNull { it.qualityRank }
        assertEquals("https://api-v2.soundcloud.com/media/1/stream/hls_160", best!!.url)
    }

    @Test
    fun liveAudit200PlusTracks10SecondsAudio() {
        assumeTrue("true" == System.getProperty("liveSoundCloudAudit"))

        val queries = listOf(
            "ukraine", "skofka", "океан ельзи", "kalush", "dorofeeva", "monatik", "boombox", "alyona alyona",
            "eminem", "billie eilish", "the weeknd", "dua lipa", "travis scott", "drake", "kendrick lamar",
            "imagine dragons", "linkin park", "coldplay", "post malone", "ed sheeran", "rihanna", "taylor swift",
            "phonk", "brazilian phonk", "drift phonk", "lofi", "lofi hip hop", "remix", "tiktok remix",
            "slowed", "sped up", "nightcore", "techno", "house", "deep house", "drum and bass", "dubstep",
            "trance", "synthwave", "indie", "rock", "alternative rock", "metal", "rap", "hip hop",
            "pop", "rnb", "jazz", "blues", "classical", "ambient mix", "workout music", "chill", "soundtrack", "ost"
        )

        val collected = LinkedHashMap<String, com.musicplayer.android.core.network.SoundCloudTrackDto>()
        runBlocking {
            for (q in queries) {
                if (collected.size >= 2000) break
                val results = SoundCloudExtractorService.search(q, limit = 50)
                println("SEARCH '$q' -> ${results.size} tracks (unique=${collected.size})")
                for (dto in results) {
                    collected.putIfAbsent(dto.externalId, dto)
                    if (collected.size >= 2000) break
                }
            }
        }

        val tracks = collected.values.toList().take(2000)
        println("TOTAL UNIQUE TRACKS COLLECTED: ${tracks.size}")
        assertTrue("Expected at least 1500 unique tracks, got ${tracks.size}", tracks.size >= 1500)

        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        var scHlsOk = 0
        var scProgOk = 0
        var ytFallbackOk = 0
        var failed = 0
        val failures = mutableListOf<String>()

        tracks.forEachIndexed { idx, dto ->
            val resolved = SoundCloudExtractorService.resolvePlayableStreamSync(
                trackIdOrMediaId = "soundcloud_${dto.externalId}",
                title = dto.title,
                artist = dto.artist,
                fallbackBackendUrl = null,
                allowYoutubeFallback = true
            )
            if (resolved == null) {
                failed++
                failures.add("[${dto.externalId}] NULL resolve: ${dto.artist} - ${dto.title}")
                return@forEachIndexed
            }

            val verifyError = when (resolved) {
                is SoundCloudExtractorService.ResolvedSoundCloudStream.Hls -> {
                    verifyHls10Seconds(client, resolved.playlistUrl)
                }
                is SoundCloudExtractorService.ResolvedSoundCloudStream.Progressive -> {
                    verifyProgressive10Seconds(client, resolved.streamUrl)
                }
            }

            if (verifyError == null) {
                when (resolved) {
                    is SoundCloudExtractorService.ResolvedSoundCloudStream.Hls -> scHlsOk++
                    is SoundCloudExtractorService.ResolvedSoundCloudStream.Progressive -> {
                        if (resolved.cacheKey.startsWith("youtube_")) ytFallbackOk++ else scProgOk++
                    }
                }
            } else {
                failed++
                val kind = when (resolved) {
                    is SoundCloudExtractorService.ResolvedSoundCloudStream.Hls -> "HLS"
                    is SoundCloudExtractorService.ResolvedSoundCloudStream.Progressive -> resolved.cacheKey
                }
                failures.add("[${dto.externalId}] ($kind) $verifyError | ${dto.artist} - ${dto.title}")
            }

            if ((idx + 1) % 25 == 0 || idx + 1 == tracks.size) {
                val okTotal = scHlsOk + scProgOk + ytFallbackOk
                println("PROGRESS ${idx + 1}/${tracks.size} | OK=$okTotal (scHls=$scHlsOk, scProg=$scProgOk, ytFallback=$ytFallbackOk) | FAILED=$failed")
            }
        }

        val okTotal = scHlsOk + scProgOk + ytFallbackOk
        val pct = if (tracks.isNotEmpty()) (okTotal * 100.0 / tracks.size) else 0.0
        println("=== LIVE 10s AUDIO AUDIT SUMMARY ===")
        println("Total: ${tracks.size} | OK: $okTotal (${"%.2f".format(pct)}%) | Failed: $failed")
        println("  SoundCloud direct HLS: $scHlsOk")
        println("  SoundCloud direct MP3: $scProgOk")
        println("  YouTube full-track fallback: $ytFallbackOk")
        if (failures.isNotEmpty()) {
            println("=== FAILURES (${failures.size}) ===")
            failures.take(30).forEach { println("  $it") }
        }
        assertTrue("Playable rate too low: $okTotal/${tracks.size} (${"%.2f".format(pct)}%)", pct >= 95.0)
    }

    private fun verifyHls10Seconds(client: OkHttpClient, playlistUrl: String): String? {
        return try {
            val m3u8 = client.newCall(Request.Builder().url(playlistUrl).build()).execute().use { resp ->
                if (!resp.isSuccessful) return "m3u8 HTTP ${resp.code}"
                resp.body?.string().orEmpty()
            }
            if (!m3u8.trimStart().startsWith("#EXTM3U")) return "invalid m3u8 header"
            if (m3u8.contains("#EXT-X-KEY", ignoreCase = true)) return "unexpected DRM #EXT-X-KEY"

            val lines = m3u8.lineSequence().map { it.trim() }.toList()
            val mapLine = lines.firstOrNull { it.startsWith("#EXT-X-MAP:") }
            val initUrl = mapLine?.let { Regex("""URI="([^"]+)"""").find(it)?.groupValues?.get(1) }
            val firstSegUrl = lines.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
                ?: return "no segment URL in m3u8"

            var totalBytes = 0L
            var initHeaderValid = true
            if (initUrl != null) {
                client.newCall(Request.Builder().url(initUrl).build()).execute().use { resp ->
                    if (resp.code !in 200..206) return "init.mp4 HTTP ${resp.code}"
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    totalBytes += bytes.size
                    initHeaderValid = isValidAudioContainer(bytes)
                }
            }

            val segBytes = client.newCall(Request.Builder().url(firstSegUrl).build()).execute().use { resp ->
                if (resp.code !in 200..206) return "segment HTTP ${resp.code}"
                resp.body?.bytes() ?: ByteArray(0)
            }
            totalBytes += segBytes.size
            if (totalBytes < 20_000L) return "too few bytes: $totalBytes"
            val segHeaderValid = isValidAudioContainer(segBytes)
            if (!initHeaderValid && !segHeaderValid) return "unrecognized audio header"
            null
        } catch (e: Exception) {
            "HLS exception: ${e.message}"
        }
    }

    private fun verifyProgressive10Seconds(client: OkHttpClient, streamUrl: String): String? {
        return try {
            val req = Request.Builder()
                .url(streamUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36")
                .header("Range", "bytes=0-163840")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code !in 200..206) return "progressive HTTP ${resp.code}"
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                if (bytes.size < 30_000) return "too few bytes: ${bytes.size}"
                if (!isValidAudioContainer(bytes)) return "unrecognized audio container header"
                null
            }
        } catch (e: Exception) {
            "progressive exception: ${e.message}"
        }
    }

    private fun isValidAudioContainer(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        // ID3v2 tag
        if (b0 == 0x49 && b1 == 0x44 && b2 == 0x33) return true
        // MP3 / ADTS sync word
        if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) return true
        // MPEG-TS sync byte
        if (b0 == 0x47) return true
        // WebM / Matroska EBML
        if (b0 == 0x1A && b1 == 0x45 && b2 == 0xDF && b3 == 0xA3) return true
        // OggS
        if (b0 == 0x4F && b1 == 0x67 && b2 == 0x67 && b3 == 0x53) return true
        // MP4 / fMP4 box (bytes 4..7 = ftyp / styp / moof / sidx / moov)
        val box = String(bytes, 4, 4, Charsets.US_ASCII)
        if (box == "ftyp" || box == "styp" || box == "moof" || box == "sidx" || box == "moov") return true
        return false
    }
}
