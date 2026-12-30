package com.musicplayer.android.core.search

import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.foldLatinAccents
import com.musicplayer.android.core.audio.transliterateCyrillicToLatin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.text.Normalizer

/** One local or downloaded library snapshot. Always return the caller's original cards. */
internal class LocalTrackSearch {
    @Volatile private var cached: Index? = null

    private class Index(val tracks: List<AudioTrack>) {
        val postings = HashMap<String, Posting>()
    }

    private class Posting(val word: Word) {
        val documents = mutableListOf<Document>()
    }

    private class Document(val index: Int, val title: String, val artist: String) {
        val words = mutableListOf<Word>()
    }

    private suspend fun index(tracks: List<AudioTrack>): Index {
        cached?.takeIf { it.tracks == tracks }?.let { return it }
        val next = Index(tracks.toList())
        val seen = HashSet<String>()
        val context = currentCoroutineContext()
        next.tracks.forEachIndexed { i, track ->
            if (i % 128 == 0) context.ensureActive()
            if (track.id.isNotBlank() && !seen.add(track.id)) return@forEachIndexed
            val doc = Document(i, key(track.title), key(track.artist))
            for (text in (doc.title + " " + doc.artist).split(' ')) {
                if (text.isEmpty()) continue
                val posting = next.postings.getOrPut(text) { Posting(Word(text)) }
                if (posting.documents.lastOrNull() !== doc) posting.documents.add(doc)
                doc.words.add(posting.word)
            }
        }
        context.ensureActive()
        cached = next
        return next
    }

    suspend fun search(tracks: List<AudioTrack>, query: String): List<AudioTrack> {
        val context = currentCoroutineContext()
        context.ensureActive()
        val original = key(query)
        if (original.isEmpty()) return emptyList()
        val index = index(tracks)
        val scores = HashMap<Document, Int>()

        fun collect(phrase: String, alternative: Boolean) {
            val terms = phrase.split(' ').sortedByDescending { it.length }.map(::Word)
            val minTypo = when {
                alternative || phrase.length > 128 || terms.size > 12 -> Int.MAX_VALUE
                terms.size > 1 -> 3
                else -> 5
            }
            // Start with the longest term, expanding prefixes and typos over unique words.
            val anchor = terms.first()
            val candidates = HashSet<Document>()
            index.postings[anchor.text]?.let { candidates.addAll(it.documents) }
            index.postings.values.forEachIndexed { i, posting ->
                if (i % 128 == 0) context.ensureActive()
                if (anchor.text != posting.word.text && anchor.match(posting.word, minTypo) > 0) {
                    candidates.addAll(posting.documents)
                }
            }
            candidates.forEachIndexed { i, doc ->
                if (i % 128 == 0) context.ensureActive()
                val score = doc.score(phrase, terms, minTypo)
                if (score > 0) {
                    val tier = if (alternative) 3000 + score else score * 100
                    if (tier > (scores[doc] ?: 0)) scores[doc] = tier
                }
            }
        }

        collect(original, false)
        val raw = query.trim().lowercase()
        if (raw.length in 4..128) {
            val layout = key(switchLayout(raw))
            if (layout.isNotEmpty() && layout != original) collect(layout, true)
        }
        // Preserve the existing foreign artist/genre aliases, once per query.
        if (raw.length in 3..128 && MultilingualSearchHelper.hasCyrillic(raw)) {
            val alias = MultilingualSearchHelper.translateMusicKeywordsToEnglish(raw)?.let(::key)
            if (!alias.isNullOrEmpty() && alias != original) collect(alias, true)
        }
        context.ensureActive()
        return scores.keys.sortedWith(
            compareByDescending<Document> { scores[it] }
                .thenBy { it.words.size }
                .thenBy { tracks[it.index].id }
        ).map { tracks[it.index] }
    }

    private fun Document.score(query: String, terms: List<Word>, minTypo: Int): Int {
        if (title == query || "$title $artist" == query || "$artist $title" == query) return 100
        if (artist == query) return 90
        if (terms.size > words.size) return 0

        // Require all terms and distinct positions. The weakest match sets the tier.
        val used = BooleanArray(words.size)
        var score = 80
        for (term in terms) {
            var best = 0
            var position = -1
            for (i in words.indices) {
                if (used[i]) continue
                val quality = term.match(words[i], minTypo)
                if (quality > best) {
                    best = quality
                    position = i
                }
            }
            if (position < 0 || (best == TYPO && score == TYPO)) return 0
            used[position] = true
            score = minOf(score, best)
        }
        return score
    }
}

private val apostrophes = Regex("[’ʼ‘]")
private val outerQuotes = Regex("(?<!\\p{L})'|'(?!\\p{L})")
private val separators = Regex("[^\\p{L}\\p{N}\\p{M}']+")

private fun key(value: String): String = Normalizer.normalize(value.lowercase(), Normalizer.Form.NFC)
    .replace(apostrophes, "'").replace(outerQuotes, " ").replace(separators, " ").trim()

private const val EN = "qwertyuiop[]asdfghjkl;'zxcvbnm,.\u0060"
private const val UA = "йцукенгшщзхїфівапролджєячсмитьбюґ"

private fun switchLayout(raw: String): String {
    val latin = raw.any { it in 'a'..'z' }
    if (latin == MultilingualSearchHelper.hasCyrillic(raw)) return ""
    val from = if (latin) EN else UA
    val to = if (latin) UA else EN
    return buildString { for (c in raw) append(to.getOrNull(from.indexOf(c)) ?: c) }
}

private const val TYPO = 20
private val medial = mapOf('я' to "ia", 'ю' to "iu", 'є' to "ie", 'ї' to "i", 'й' to "i")

private class Word(val text: String) {
    val folded = foldLatinAccents(text).replace("'", "")
    val latin = if (MultilingualSearchHelper.hasCyrillic(folded)) {
        val standard = buildString {
            folded.replace("зг", "zgh").forEachIndexed { i, c ->
                if (i > 0 && c in medial) append(medial[c]) else append(c)
            }
        }
        listOf(transliterateCyrillicToLatin(folded), transliterateCyrillicToLatin(standard))
    } else emptyList()

    val infix = text.length >= 3 || text.any { it in '\u3040'..'\u30ff' || it in '\u3400'..'\u9fff' }
    val typoEligible = text.length <= 32 && text.all { it in 'a'..'z' || it in 'а'..'я' || it in "іїєґё" }

    fun match(other: Word, minTypo: Int): Int = when {
        text == other.text -> 80
        other.text.startsWith(text) -> 70
        folded.isNotEmpty() && other.folded.startsWith(folded) -> 60
        folded.length >= 3 && (folded in other.latin || other.folded in latin) -> 50
        infix && other.text.contains(text) -> 40
        text.length >= minTypo && other.text.length >= minTypo &&
            typoEligible && other.typoEligible && oneEdit(text, other.text) -> TYPO
        else -> 0
    }
}

// One insertion, deletion, substitution or adjacent transposition without a distance matrix.
private fun oneEdit(a: String, b: String): Boolean {
    if (a.length > b.length) return oneEdit(b, a)
    if (b.length - a.length > 1) return false
    var i = 0
    while (i < a.length && a[i] == b[i]) i++
    if (a.length != b.length) return a.regionMatches(i, b, i + 1, a.length - i)
    if (i == a.length) return false
    return a.regionMatches(i + 1, b, i + 1, a.length - i - 1) ||
        (i + 1 < a.length && a[i] == b[i + 1] && a[i + 1] == b[i] &&
            a.regionMatches(i + 2, b, i + 2, a.length - i - 2))
}
