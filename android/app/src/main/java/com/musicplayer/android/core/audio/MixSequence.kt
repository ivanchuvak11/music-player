package com.musicplayer.android.core.audio

/** Same text-only evidence as desktop mixSequence. Script is a weak hint, not vocal language. */
internal object MixSequence {
    private val styles = listOf(
        listOf("jazz","джаз"), listOf("blues","блюз"), listOf("rock","рок"), listOf("metal","метал"),
        listOf("rap","реп","hip hop","хіп хоп"), listOf("lofi","lo fi","chillhop"), listOf("ambient","ембієнт"),
        listOf("phonk","фонк"), listOf("synthwave","retrowave"), listOf("folk","фолк"), listOf("pop","поп"),
        listOf("techno","техно"), listOf("house","хаус"), listOf("classical","класика"),
    )
    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private val suffix = Regex(" (topic|official)$|vevo$")
    private val unknown = setOf("music","unknown","unknown artist","невідомий виконавець","youtube","soundcloud")
    private val moods = listOf("chill","relax","sleep","workout","meditation")
    private val versions = listOf("live at","live version","наживо","remix","cover","slowed","sped up","karaoke","remaster","remastered","кавер","ремікс")
    private fun normalize(text: String) = text.lowercase().replace(separators," ").trim()

    private class Profile(val track: AudioTrack) {
        val artist = normalize(track.artist).replace(suffix,"").trim().takeUnless { it in unknown }.orEmpty()
        val title = normalize(track.title)
        private val genre = " " + normalize(track.genre.orEmpty()) + " "
        private val words = " " + title + genre
        private fun has(tag: String) = " $tag " in words
        val genres = styles.filter { group -> group.any { " $it " in genre } }
            .ifEmpty { styles.filter { it.any(::has) } }
        val script = when {
            title.any { it in "іїєґ" } -> "uk"
            title.any { it in 'а'..'я' } -> "cyr"
            title.any { it in 'a'..'z' } -> "latin"
            else -> ""
        }
        val mood = moods.find(::has)
        val version = versions.find(::has)
        fun same(b: Profile) = artist.isNotBlank() && artist == b.artist
        fun overlaps(b: Profile) = genres.any { it in b.genres }
        fun conflicts(b: Profile) = genres.isNotEmpty() && b.genres.isNotEmpty() && !overlaps(b)
        fun affinity(b: Profile) = (if (same(b)) 5 else 0) + (if (overlaps(b)) 6 else 0) +
            (if (script.isNotEmpty() && script == b.script) 1 else 0) +
            (if (mood != null && mood == b.mood) 2 else 0)
    }

    fun rank(pool: List<AudioTrack>, current: AudioTrack, origin: AudioTrack = current,
             strict: Boolean = true, limit: Int = 12, related: Boolean = false): List<AudioTrack> {
        val root = Profile(origin)
        val seed = Profile(current)
        var previous = seed
        val remaining = pool.map(::Profile).filter { p ->
            !p.track.isLiveStream && p.title.isNotBlank() && p.artist.isNotBlank() &&
                p.title !in listOf("unknown", "untitled", "без назви") &&
                !root.conflicts(p) && !seed.conflicts(p) &&
                (p.version == null || p.version == root.version || p.version == seed.version) &&
                (!strict || root.same(p) || root.overlaps(p) ||
                    (root.genres.isEmpty() && root.same(seed) && seed.overlaps(p)) ||
                    (related && origin.id == current.id && root.artist.isNotBlank()))
        }.toMutableList()
        val result = mutableListOf<AudioTrack>()
        val counts = mutableMapOf<String,Int>()
        while (remaining.isNotEmpty() && result.size < limit) {
            val best = remaining.maxBy { p ->
                root.affinity(p) + seed.affinity(p) + previous.affinity(p) -
                    (if (previous.same(p)) 8 else 0) - 7 * (counts[p.artist] ?: 0)
            }
            remaining.remove(best)
            result.add(best.track)
            counts[best.artist] = (counts[best.artist] ?: 0) + 1
            previous = best
        }
        return result
    }
}
