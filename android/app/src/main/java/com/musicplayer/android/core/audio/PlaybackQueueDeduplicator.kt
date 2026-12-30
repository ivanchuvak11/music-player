package com.musicplayer.android.core.audio

import java.text.Normalizer

/**
 * Pure, deterministic composition-identity and queue deduplication logic for search playback queues
 * and autoplay continuation boundaries.
 *
 * Keeps all track versions visible in search results, while ensuring automatically built queues
 * preserve the exact selected track version (and ID) and follow it with distinct compositions
 * rather than remasters, music videos, remixes, or reuploads of the same song.
 */
object PlaybackQueueDeduplicator {

    data class SearchPlaybackQueue(
        val tracks: List<AudioTrack>,
        val startIndex: Int = 0
    )

    data class CompositionIdentity(
        val coreTitle: String,
        val artists: List<String>,
        val rawArtistNorm: String,
        val isUploaderGeneric: Boolean,
        val hasVersionOrNoiseTag: Boolean,
        val swappedCoreTitle: String,
        val swappedArtists: List<String>
    )

    private val fileExtRegex = Regex("""\.(?:mp3|m4a|flac|wav|ogg|opus|aac|webm|mp4)\s*$""", RegexOption.IGNORE_CASE)
    private val dashSplitRegex = Regex("""\s+[-–—]\s+""")
    private val pipeSplitRegex = Regex("""\s*(?:\||//)\s*""")
    private val bracketRegex = Regex("""[\(\[\{]([^()\[\]{}]{1,140})[\)\]\}]""")
    private val partMarkerRegex = Regex("""(?i)\b(?:part|pt|vol|volume|chapter|ch|act|episode|ep)\.?\s*(?:\d+|[ivx]+)\b""")

    private val versionOrNoiseKeywordRegex = Regex(
        """(?i)(?:^|[\s,._+\-/])(?:official(?:\s+(?:music\s+)?(?:video|audio|clip|mv|m/v|lyric\s+video|visualizer))?|music\s*video|lyric\s*video|lyrics?|visualizer|audio\s*only|full\s*(?:song|audio|version|track)|mv|m/v|clip|hd|4k|8k|hq|1080p|720p|60fps|uhd|vevo|topic|remaster(?:ed)?|remix(?:ed)?|rework|bootleg|flip|blend|vip|mashup|megamix|radio\s*edit|single\s*edit|album\s*edit|video\s*edit|extended(?:\s*(?:mix|version))?|club\s*mix|original\s*(?:mix|version)|album\s*version|single\s*version|clean|explicit|deluxe|bonus(?:\s*track)?|anniversary(?:\s*edition)?|edition|mono|stereo|taylor'?s\s*version|slowed|reverb|sped\s*up|speed\s*up|speeding\s*up|nightcore|8d|16d|3d\s*audio|bass\s*boost(?:ed)?|pitched|chopped|screwed|tiktok|live(?:\s+at\b.*)?|concert|acoustic|unplugged|instrumental|karaoke|minus|cover|tribute|demo|session|orchestral|symphonic|piano\s*version|guitar\s*version|studio\s*version|re-?upload(?:ed)?|mirror|unreleased|leak(?:ed)?|prod\.?\s*by|feat\.?|ft\.?|featuring|from\s+["“«']|soundtrack|ost|motion\s+picture|за\s+участю(?:\s+виконавців)?|при\s+участии|с\s+участием|прем['’]?єра|премьера|офіційн[а-яіїєґ]*|официальн[а-я]*|кліп|клип|відео|видео|слова|текст|з\s+текстом|ремікс\w*|ремикс\w*|ремастер\w*|кавер\w*|сповільн\w*|прискор\w*|наживо|вживу|концерт\w*|акусти\w*|караоке|інструментал\w*|мінус|перезалив\w*)(?=$|[\s,._+\-/])"""
    )

    private val yearOnlyRegex = Regex("""(?i)^(?:19|20)\d{2}(?:\s*(?:remaster(?:ed)?|mix|version|edition|live))?$""")

    private val featInlineRegex = Regex("""(?i)\s*(?:feat\.?|ft\.?|featuring|за\s+участю(?:\s+виконавців)?|при\s+участии)\s+([^()\[\]{}|]+)$""")
    private val featInBracketRegex = Regex("""(?i)^(?:feat\.?|ft\.?|featuring|за\s+участю(?:\s+виконавців)?|при\s+участии)\s+(.+)$""")

    private val trailingNoiseWordRegex = Regex(
        """(?i)\s+(?:official\s+(?:music\s+)?(?:video|audio|clip|mv)|music\s+video|lyric\s+video|lyrics|visualizer|remastered(?:\s+\d{4})?|remaster(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|remix|slowed(?:\s*\+?\s*reverb)?|reverb|sped\s+up|speed\s+up|nightcore|8d(?:\s+audio)?|16d|bass\s+boost(?:ed)?|karaoke|instrumental|acoustic|unplugged|live|cover|re-?upload(?:ed)?|audio\s+only|radio\s+edit|extended\s+mix|hd|4k|hq|кліп|відео|слова|ремікс|ремикс|кавер|караоке|перезалив|наживо|вживу|сповільнена|акустика)\s*$"""
    )

    private val channelBracketNoiseRegex = Regex("""(?i)\s*[\(\[\{](?:official|vevo|topic|music|channel|hd|4k|lyrics?|audio|re-?upload\w*)[\)\]\}]\s*""")
    private val channelSuffixRegex = Regex("""(?i)(?:\s*-\s*topic\s*$|\s+\b(?:official|vevo|music|channel|records|recordings|tv|hd|4k|hq|lyrics?|audio|uploads?|clips?)\b\s*$)""")
    private val attachedChannelSuffixRegex = Regex("""(?i)([a-z0-9])(?:vevo|official)$""")
    private val youtubePrefixRegex = Regex("""(?i)^YouTube(?:\s+Music)?\s*[-–—:]?\s*""")
    private val artistSplitRegex = Regex("""(?i)\s*(?:,|&|\+|/|×|\bx\b|\band\b|\bі\b|\bта\b|\bfeat\.?\b|\bft\.?\b|\bfeaturing\b|\bwith\b)\s*""")

    private val genericUploaderRegex = Regex("""(?i)^(?:|unknown(?:\s+artist)?|<unknown>|various\s+artists?|music|youtube(?:\s+music)?|soundcloud|audio|radio|local)$""")
    private val aggregatorUploaderRegex = Regex(
        """(?i)\b(?:7clouds|lyric\s*videos?|lyrics?(?:\s+(?:hub|channel|world|music|hd|4k))?|trap\s*nation|bass\s*nation|music\s*(?:hub|channel|vault|archive|uploads?)|dopemusic|karaoke|party\s*tyme|speeding\s*up|sped\s*up|slowed(?:\s*(?:\+|&|and)?\s*reverb)?|reverb\s*(?:audio|music|channel|edits?|vault)|nightcore|8d\s*(?:tunes?|audio|music)|bass\s*boost(?:ed)?|re-?upload(?:ed|s|er)?|fan\s*channel|daily\s*music)\b"""
    )
    private val genericFilenameRegex = Regex("""(?i)^(?:track|audio|song|untitled|recording|record|voice|memo)\s*\d*$""")

    private val cyrillicRegex = Regex("""[\u0400-\u04ff]""")
    private val latinDiacriticRegex = Regex("""[\u00c0-\u024f\u1e00-\u1eff]""")
    private val latinWordRegex = Regex("""[A-Za-z\u00c0-\u024f\u1e00-\u1eff]+""")
    private val combiningMarksRegex = Regex("""\p{Mn}+""")
    private val intraWordApostropheRegex = Regex("""([\p{L}\p{N}])['’`]([\p{L}\p{N}])""")
    private val nonAlnumRegex = Regex("""[^\p{L}\p{N}]+""")
    private val multiSpaceRegex = Regex("""\s+""")

    private val cyrToLat = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "h", 'ґ' to "g", 'д' to "d", 'е' to "e",
        'є' to "ye", 'ж' to "zh", 'з' to "z", 'и' to "y", 'і' to "i", 'ї' to "yi", 'й' to "y",
        'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r",
        'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch",
        'ш' to "sh", 'щ' to "shch", 'ю' to "yu", 'я' to "ya", 'ы' to "y", 'э' to "e", 'ё' to "yo",
        'ь' to "", 'ъ' to ""
    )

    /**
     * Normalizes text while preserving distinct Ukrainian Cyrillic characters (ї/і, й/и)
     * and folding Latin diacritics (é -> e, ë -> e) plus intra-word apostrophes.
     */
    fun normalizeCompositionText(value: String): String {
        if (value.isBlank()) return ""
        var s = Normalizer.normalize(value, Normalizer.Form.NFC).lowercase()
        if (latinDiacriticRegex.containsMatchIn(s)) {
            s = latinWordRegex.replace(s) { m ->
                Normalizer.normalize(m.value, Normalizer.Form.NFD).replace(combiningMarksRegex, "")
            }
        }
        s = s.replace('ё', 'е').replace('ґ', 'г')
        s = intraWordApostropheRegex.replace(s, "$1$2")
        return s.replace(nonAlnumRegex, " ").trim().replace(multiSpaceRegex, " ")
    }

    private fun transliterateForMatch(norm: String): String {
        if (norm.isBlank() || !cyrillicRegex.containsMatchIn(norm)) return norm
        val sb = StringBuilder(norm.length * 2)
        for (ch in norm) {
            sb.append(cyrToLat[ch] ?: ch)
        }
        return sb.toString().replace(multiSpaceRegex, " ").trim()
    }

    private fun stripChannelSuffixes(artist: String): String {
        var cur = artist.trim()
        cur = youtubePrefixRegex.replace(cur, "")
        cur = channelBracketNoiseRegex.replace(cur, " ").trim()
        var prev = ""
        while (cur != prev) {
            prev = cur
            cur = channelSuffixRegex.replace(cur, "").trim()
        }
        cur = attachedChannelSuffixRegex.replace(cur, "$1").trim()
        return cur
    }

    private fun splitArtistTokens(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val withFeat = featInlineRegex.replace(raw) { ", ${it.groupValues[1]}" }
        val normalizedSeparators = artistSplitRegex.replace(withFeat, ",")
        return normalizedSeparators
            .split(',')
            .map { normalizeCompositionText(stripChannelSuffixes(it)) }
            .filter { it.isNotEmpty() && !genericUploaderRegex.matches(it) }
            .distinct()
    }

    private fun isNoiseOrVersionSegment(seg: String): Boolean {
        val t = seg.trim()
        if (t.isEmpty()) return true
        if (partMarkerRegex.containsMatchIn(t) && !versionOrNoiseKeywordRegex.containsMatchIn(t)) return false
        return yearOnlyRegex.matches(t) || versionOrNoiseKeywordRegex.containsMatchIn(t)
    }

    private fun isGenericOrAggregatorArtist(rawArtist: String): Boolean {
        val trimmed = rawArtist.trim()
        if (genericUploaderRegex.matches(trimmed)) return true
        if (aggregatorUploaderRegex.containsMatchIn(trimmed)) return true
        val stripped = stripChannelSuffixes(trimmed)
        return genericUploaderRegex.matches(stripped)
    }

    private fun cleanCoreTitle(text: String): String {
        var cur = text.trim()
        repeat(4) {
            val next = trailingNoiseWordRegex.replace(cur, "").trim()
            if (next == cur || next.isEmpty()) return@repeat
            cur = next
        }
        return normalizeCompositionText(cur)
    }

    private fun stripLeadingThe(norm: String): String {
        return if (norm.startsWith("the ") && norm.length > 5) norm.substring(4) else norm
    }

    private fun sameArtistName(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        if (stripLeadingThe(a) == stripLeadingThe(b)) return true

        val aCompact = a.replace(" ", "")
        val bCompact = b.replace(" ", "")
        if (aCompact.length >= 4 && aCompact == bCompact) return true

        // Transliterate only when comparing across Cyrillic and Latin scripts
        if (cyrillicRegex.containsMatchIn(a) == cyrillicRegex.containsMatchIn(b)) return false

        val aLat = transliterateForMatch(a)
        val bLat = transliterateForMatch(b)
        if (aLat == bLat) return true
        val aLatCompact = aLat.replace(" ", "")
        val bLatCompact = bLat.replace(" ", "")
        return aLatCompact.length >= 4 && aLatCompact == bLatCompact
    }

    private fun sameCoreTitle(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        if (cyrillicRegex.containsMatchIn(a) == cyrillicRegex.containsMatchIn(b)) return false
        val aLat = transliterateForMatch(a)
        val bLat = transliterateForMatch(b)
        return aLat.isNotEmpty() && aLat == bLat
    }

    private fun artistsOverlap(a: List<String>, b: List<String>): Boolean {
        for (x in a) {
            for (y in b) {
                if (sameArtistName(x, y)) return true
            }
        }
        return false
    }

    private fun titleEmbedsArtistAndTitle(holder: CompositionIdentity, target: CompositionIdentity): Boolean {
        if (holder.coreTitle.isEmpty() || target.coreTitle.isEmpty() || target.artists.isEmpty()) return false
        val holderLat = transliterateForMatch(holder.coreTitle)
        val targetTitleLat = transliterateForMatch(target.coreTitle)
        if (!holderLat.endsWith(" $targetTitleLat")) return false
        val prefix = holderLat.substring(0, holderLat.length - targetTitleLat.length).trim()
        return target.artists.any { art -> sameArtistName(prefix, art) }
    }

    fun extractCompositionIdentity(title: String, artist: String): CompositionIdentity {
        val rawTitle = title.trim()
        val rawArtist = artist.trim()

        var working = fileExtRegex.replace(rawTitle, "").trim()
        var hasVersionOrNoiseTag = false
        val featArtists = mutableListOf<String>()

        if (pipeSplitRegex.containsMatchIn(working)) {
            val pipeParts = working.split(pipeSplitRegex).map { it.trim() }.filter { it.isNotEmpty() }
            if (pipeParts.size > 1) {
                val kept = mutableListOf(pipeParts[0])
                for (i in 1 until pipeParts.size) {
                    if (isNoiseOrVersionSegment(pipeParts[i])) {
                        hasVersionOrNoiseTag = true
                    } else if (dashSplitRegex.containsMatchIn(pipeParts[0])) {
                        hasVersionOrNoiseTag = true
                    } else {
                        kept.add(pipeParts[i])
                    }
                }
                working = kept.joinToString(" ").trim()
            }
        }

        working = bracketRegex.replace(working) { m ->
            val innerTrim = m.groupValues[1].trim()
            if (innerTrim.isEmpty()) return@replace " "
            val featInBracket = featInBracketRegex.find(innerTrim)
            if (featInBracket != null) {
                featArtists.addAll(splitArtistTokens(featInBracket.groupValues[1]))
                hasVersionOrNoiseTag = true
                return@replace " "
            }
            if (partMarkerRegex.containsMatchIn(innerTrim) && !versionOrNoiseKeywordRegex.containsMatchIn(innerTrim)) {
                return@replace m.value
            }
            if (isNoiseOrVersionSegment(innerTrim)) {
                hasVersionOrNoiseTag = true
                return@replace " "
            }
            m.value
        }.trim()

        val featMatch = featInlineRegex.find(working)
        if (featMatch != null) {
            featArtists.addAll(splitArtistTokens(featMatch.groupValues[1]))
            working = working.substring(0, featMatch.range.first).trim()
            hasVersionOrNoiseTag = true
        }

        val dashSegments = working.split(dashSplitRegex).map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        while (dashSegments.size > 1 && isNoiseOrVersionSegment(dashSegments.last())) {
            dashSegments.removeAt(dashSegments.lastIndex)
            hasVersionOrNoiseTag = true
        }

        val fieldArtists = splitArtistTokens(rawArtist)
        val uploaderGeneric = isGenericOrAggregatorArtist(rawArtist)
        var titlePart = dashSegments.joinToString(" - ")
        var extractedArtists: List<String> = emptyList()
        var swappedCoreTitle = ""
        var swappedArtists: List<String> = emptyList()

        if (dashSegments.size >= 2) {
            val left = dashSegments[0]
            val right = dashSegments.drop(1).joinToString(" - ")
            val leftArtists = splitArtistTokens(left)
            val rightArtists = splitArtistTokens(right)
            val leftWords = left.split(multiSpaceRegex).count { it.isNotEmpty() }
            val rightIsPartOnly = partMarkerRegex.containsMatchIn(right) && right.split(multiSpaceRegex).size <= 3

            val fieldMatchesLeft = fieldArtists.any { fa -> leftArtists.any { la -> sameArtistName(fa, la) } }
            val fieldMatchesRight = fieldArtists.any { fa -> rightArtists.any { ra -> sameArtistName(fa, ra) } }

            if (!rightIsPartOnly) {
                when {
                    fieldMatchesLeft -> {
                        extractedArtists = leftArtists
                        titlePart = right
                    }
                    fieldMatchesRight -> {
                        extractedArtists = rightArtists
                        titlePart = left
                    }
                    leftWords <= 5 -> {
                        extractedArtists = leftArtists
                        titlePart = right
                        if (rightArtists.isNotEmpty() && right.split(multiSpaceRegex).size <= 4) {
                            swappedCoreTitle = cleanCoreTitle(left)
                            swappedArtists = rightArtists
                        }
                    }
                }
            }
        }

        var cleanedTitle = titlePart
        repeat(4) {
            val next = trailingNoiseWordRegex.replace(cleanedTitle, "").trim()
            if (next == cleanedTitle || next.isEmpty()) return@repeat
            hasVersionOrNoiseTag = true
            cleanedTitle = next
        }

        val coreTitle = cleanCoreTitle(cleanedTitle).ifEmpty { normalizeCompositionText(rawTitle) }
        val allArtists = LinkedHashSet<String>().apply {
            addAll(extractedArtists)
            if (!(uploaderGeneric && extractedArtists.isNotEmpty())) {
                addAll(fieldArtists)
            }
            addAll(featArtists)
        }.toList()

        return CompositionIdentity(
            coreTitle = coreTitle,
            artists = allArtists,
            rawArtistNorm = normalizeCompositionText(stripChannelSuffixes(rawArtist)),
            isUploaderGeneric = uploaderGeneric && extractedArtists.isEmpty(),
            hasVersionOrNoiseTag = hasVersionOrNoiseTag,
            swappedCoreTitle = swappedCoreTitle,
            swappedArtists = swappedArtists
        )
    }

    fun identitiesMatch(a: CompositionIdentity, b: CompositionIdentity): Boolean {
        if (a.swappedCoreTitle.isNotEmpty() &&
            sameCoreTitle(a.swappedCoreTitle, b.coreTitle) &&
            artistsOverlap(a.swappedArtists, b.artists)
        ) {
            return true
        }
        if (b.swappedCoreTitle.isNotEmpty() &&
            sameCoreTitle(b.swappedCoreTitle, a.coreTitle) &&
            artistsOverlap(b.swappedArtists, a.artists)
        ) {
            return true
        }

        if (titleEmbedsArtistAndTitle(a, b) || titleEmbedsArtistAndTitle(b, a)) {
            return true
        }

        if (!sameCoreTitle(a.coreTitle, b.coreTitle)) {
            return false
        }

        if (artistsOverlap(a.artists, b.artists)) {
            return true
        }

        if (a.isUploaderGeneric != b.isUploaderGeneric) {
            return true
        }

        if (a.isUploaderGeneric && b.isUploaderGeneric) {
            return !genericFilenameRegex.matches(a.coreTitle)
        }

        return false
    }

    fun isSameComposition(a: AudioTrack, b: AudioTrack): Boolean {
        if (areTrackIdsEqual(a.id, b.id)) return true
        if (a.isLiveStream || b.isLiveStream) return false
        return identitiesMatch(
            extractCompositionIdentity(a.title, a.artist),
            extractCompositionIdentity(b.title, b.artist)
        )
    }

    fun buildCompositionSignature(artist: String, title: String): String {
        val id = extractCompositionIdentity(title, artist)
        if (id.coreTitle.isEmpty()) return ""
        if (id.isUploaderGeneric && genericFilenameRegex.matches(id.coreTitle)) return ""
        val primaryArtist = id.artists.firstOrNull()?.let { transliterateForMatch(it) }.orEmpty()
        return "$primaryArtist|${transliterateForMatch(id.coreTitle)}"
    }

    /**
     * Builds an automatic playback queue from search results:
     * - Keeps the exact selected track version and its ID at index 0.
     * - Drops duplicates, remasters, music videos, remixes, and reuploads of the selected composition
     *   as well as duplicates among subsequent tracks so upcoming items are distinct compositions.
     * - Never collapses different songs that merely share a title or similar artist name.
     */
    fun buildSearchPlaybackQueue(
        searchResults: List<AudioTrack>,
        selectedTrack: AudioTrack
    ): SearchPlaybackQueue {
        if (selectedTrack.isLiveStream) {
            val idx = searchResults.indexOfFirst { areTrackIdsEqual(it.id, selectedTrack.id) }.coerceAtLeast(0)
            return if (searchResults.isNotEmpty()) SearchPlaybackQueue(searchResults, idx)
            else SearchPlaybackQueue(listOf(selectedTrack), 0)
        }

        val selectedIdx = searchResults.indexOfFirst { areTrackIdsEqual(it.id, selectedTrack.id) }
        val orderedCandidates = if (selectedIdx >= 0) {
            searchResults.drop(selectedIdx + 1) + searchResults.take(selectedIdx)
        } else {
            searchResults
        }

        val queue = mutableListOf(selectedTrack)
        val acceptedIdentities = mutableListOf(extractCompositionIdentity(selectedTrack.title, selectedTrack.artist))
        val seenIds = mutableSetOf(selectedTrack.id)

        for (cand in orderedCandidates) {
            if (cand.isLiveStream) continue
            if (seenIds.any { areTrackIdsEqual(it, cand.id) }) continue
            val candIdentity = extractCompositionIdentity(cand.title, cand.artist)
            if (acceptedIdentities.any { existing -> identitiesMatch(existing, candIdentity) }) {
                continue
            }
            seenIds.add(cand.id)
            acceptedIdentities.add(candIdentity)
            queue.add(cand)
        }

        return SearchPlaybackQueue(tracks = queue, startIndex = 0)
    }

    /**
     * Filters autoplay candidates against existing queue/history tracks (and against each other)
     * so duplicates, remasters, music videos, remixes, and reuploads cannot re-enter at the autoplay boundary.
     */
    fun filterTracksAgainstExisting(
        candidates: List<AudioTrack>,
        existingTracks: List<AudioTrack>,
        excludedIds: Set<String> = emptySet(),
        excludedSignatures: Set<String> = emptySet()
    ): List<AudioTrack> {
        val seenIds = excludedIds.map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
        val seenSigs = excludedSignatures.toMutableSet()
        val existingIdentities = mutableListOf<CompositionIdentity>()

        for (ex in existingTracks) {
            val exId = ex.id.trim()
            if (exId.isNotEmpty()) seenIds.add(exId)
            if (!ex.isLiveStream) {
                existingIdentities.add(extractCompositionIdentity(ex.title, ex.artist))
                val sig = buildCompositionSignature(ex.artist, ex.title)
                if (sig.isNotBlank()) seenSigs.add(sig)
            }
        }

        val accepted = mutableListOf<AudioTrack>()
        for (cand in candidates) {
            if (cand.isLiveStream) continue
            val candId = cand.id.trim()
            if (candId.isNotEmpty() && (candId in seenIds || seenIds.any { areTrackIdsEqual(it, candId) })) {
                continue
            }

            val candIdentity = extractCompositionIdentity(cand.title, cand.artist)
            if (existingIdentities.any { existing -> identitiesMatch(existing, candIdentity) }) {
                continue
            }

            val sig = buildCompositionSignature(cand.artist, cand.title)
            if (sig.isNotBlank() && sig in seenSigs) continue

            if (candId.isNotEmpty()) seenIds.add(candId)
            if (sig.isNotBlank()) seenSigs.add(sig)
            existingIdentities.add(candIdentity)
            accepted.add(cand)
        }

        return accepted
    }
}
