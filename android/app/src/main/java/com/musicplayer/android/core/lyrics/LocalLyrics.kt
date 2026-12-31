package com.musicplayer.android.core.lyrics

import com.musicplayer.android.core.audio.AudioTrack
import java.security.MessageDigest
import java.text.Normalizer

/** Conservative local text and Enhanced LRC. Never extrapolate missing word ends. */
internal object LocalLyrics {
    private val spaces = Regex("[\\s\\p{Z}]+")
    private fun norm(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC)
        .lowercase().trim().replace(spaces, " ")
    private fun artist(s: String) = norm(s).removeSuffix(" - topic")
    private fun digest(fields: List<String>): String {
        val bytes = fields.joinToString("") { it.length.toString() + ":" + it }.toByteArray()
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
    fun key(t: AudioTrack) = digest(listOf("local-v2",t.id,t.isLocal.toString(),
        if (t.isLocal) t.audioUrl else "",artist(t.artist),norm(t.title)))
    fun legacyKey(t: AudioTrack): String {
        fun old(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC).lowercase().trim().replace(Regex("\\s+"), " ")
        return digest(listOf(t.id,t.isLocal.toString(),if(t.isLocal)t.audioUrl else "",
            old(t.artist),old(t.title),t.durationMs.toString()))
    }
    fun compatible(saved: Long, current: Long) =
        saved <= 0 || current <= 0 || kotlin.math.abs(saved-current) <= 1500

    private val stamp = Regex("""\[(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?]""")
    private val wordTag = Regex("""<(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?>""")
    private val identity = Regex("""(?i)^\[(ar|ti):(.*)]$""")
    private val header = Regex("""(?i)^\[(ar|ti|al|au|by|re|ve|length|lang|offset):([^]]*)]$""")
    private val offsetTag = Regex("""(?i)\[offset:\s*([+-]?\d{1,7})\s*]""")
    private val lengthTag = Regex("""(\d{1,3}):([0-5]\d)""")
    private val strayStamp = Regex("""\[\d""")
    private fun ms(m: MatchResult, offset: Long) = with(m.groupValues) {
        (this[1].toLong()*60000 + this[2].toLong()*1000 + this[3].padEnd(3,'0').toLong() - offset).coerceAtLeast(0)
    }

    private fun segments(body: String, offset: Long, start: Long): List<LyricsWord> {
        val tags = wordTag.findAll(body).toList()
        if (tags.size < 2 || tags.first().range.first != 0 || tags.last().range.last != body.lastIndex) return emptyList()
        val words = mutableListOf<LyricsWord>()
        for (i in 0 until tags.lastIndex) {
            val a = tags[i]
            val b = tags[i+1]
            val from = ms(a,offset)
            val to = ms(b,offset)
            val part = body.substring(a.range.last+1,b.range.first)
            val text = part.trim()
            if (from < start || to <= from || text.any { it.isWhitespace() || it == '<' || it == '>' }) return emptyList()
            if (part.firstOrNull()?.isWhitespace() == true && words.isNotEmpty())
                words[words.lastIndex] = words.last().copy(trailingSpace = true)
            if (text.isNotEmpty()) words.add(LyricsWord(from,to,text,part.last().isWhitespace()))
        }
        return words
    }

    fun parse(t: AudioTrack, content: String): LyricsFetchResult {
        val miss = LyricsFetchResult.NotFound
        if (t.isLiveStream || t.id.isBlank() || content.isBlank() || content.length > 65536 || '\u0000' in content) return miss
        val rows = content.removePrefix("\uFEFF").lineSequence().map { it.trim() }.toList()
        val offsets = rows.filter { it.startsWith("[offset:",true) }
        val offset = offsets.firstOrNull()?.let { offsetTag.matchEntire(it)?.groupValues?.get(1)?.toLong() } ?: 0L
        var invalid = offsets.size > 1 || offsets.any { !offsetTag.matches(it) }
        val plain = mutableListOf<String>()
        val entries = sortedMapOf<Long,LyricsLine>()
        var expanded = 0L
        for (row in rows) {
            if (row.isEmpty()) continue
            val meta = identity.matchEntire(row) ?: header.matchEntire(row)
            if (meta != null) {
                val value = meta.groupValues[2]
                when (meta.groupValues[1].lowercase()) {
                    "ar" -> if (artist(value) != artist(t.artist)) return miss
                    "ti" -> if (norm(value) != norm(t.title)) return miss
                    "length" -> lengthTag.matchEntire(value)?.groupValues?.let {
                        if (!compatible(it[1].toLong()*60000+it[2].toLong()*1000,t.durationMs)) return miss
                    }
                }
                continue
            }
            var pos = 0
            val times = linkedSetOf<Long>()
            while (pos < row.length) {
                val m = stamp.matchAt(row,pos) ?: break
                times.add(ms(m,offset))
                pos = m.range.last+1
                while (pos < row.length && row[pos].isWhitespace()) pos++
            }
            val body = row.substring(pos)
            val text = wordTag.replace(body,"").trim()
            if (text.isNotEmpty()) plain.add(text)
            expanded += times.size.toLong()*(body.length+1)
            if (times.isEmpty() || strayStamp.containsMatchIn(body) || expanded > 262144) invalid = true
            if (invalid) continue
            for (time in times) {
                val previous = entries[time]
                if (previous != null && previous.text.isNotEmpty()) {
                    if (text.isNotEmpty() && previous.text != text)
                        entries[time] = LyricsLine(time,previous.text+"\n"+text)
                } else {
                    val words = if (times.size == 1) segments(body,offset,time) else emptyList()
                    entries[time] = LyricsLine(time,text,words)
                }
            }
        }
        if (plain.isEmpty()) return miss
        fun unsynced() = LyricsFetchResult.Found(emptyList(),plain.joinToString("\n"),LyricsSource.LOCAL_LRC)
        if (invalid) return unsynced()
        val lines = mutableListOf<LyricsLine>()
        for (line in entries.values) {
            if (line.text.isNotEmpty()) lines.add(line)
            else if (lines.isNotEmpty() && lines.last().endTimestampMs == null)
                lines[lines.lastIndex] = lines.last().copy(endTimestampMs = line.timestampMs)
        }
        if (lines.isEmpty() || t.durationMs > 0 && lines.last().timestampMs >= t.durationMs) return unsynced()
        val complete = lines.indices.all { i ->
            val line = lines[i]
            val limit = minOf(line.endTimestampMs ?: Long.MAX_VALUE,
                lines.getOrNull(i+1)?.timestampMs ?: Long.MAX_VALUE,t.durationMs.takeIf { it>0 } ?: Long.MAX_VALUE)
            line.words.isNotEmpty() && line.words.last().endMs <= limit
        }
        val synced = lines.map { line ->
            if (complete) line.copy(endTimestampMs = line.words.last().endMs) else line.copy(words = emptyList())
        }
        return LyricsFetchResult.Found(synced,null,LyricsSource.LOCAL_LRC)
    }
}
