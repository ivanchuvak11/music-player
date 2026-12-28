package com.musicplayer.android.core.online

import com.musicplayer.android.core.audio.AudioTrack

/**
 * Repository providing pre-configured music categories, curated ready-made playlists,
 * quality filtering, deduplication/ranking, and artist aggregations for Android Core.
 *
 * Catalog is synchronized with Desktop (`desktop/src/utils/musicDiscovery.ts`).
 */
object CuratedMusicRepository {

    const val DEFAULT_MAX_SONG_DURATION_MS: Long = 9L * 60 * 1000L
    const val MIN_SONG_DURATION_MS: Long = 45L * 1000L

    private val noiseRegex = Regex(
        """\s*[(\[{]?(?:official\s*(?:video|audio|music\s*video|clip)?|lyric\s*video|lyrics|hd|4k|hq|visualizer|remastered|extended|mix)[)\]}]?""",
        RegexOption.IGNORE_CASE
    )
    private val featRegex = Regex("""\s*(?:feat\.|ft\.|featuring).*""", RegexOption.IGNORE_CASE)
    private val topicRegex = Regex("""\s*-\s*Topic""", RegexOption.IGNORE_CASE)
    private val nonAlnumUnicodeRegex = Regex("""[^\p{L}\p{N}]+""")
    private val uaCyrillicRegex = Regex("""[іїєґІЇЄҐ]""")
    private val junkTitleRegex = Regex(
        """(?:1\s*hour|2\s*hour|3\s*hour|\bhours\b|full\s*album|compilation|playlist|medley|podcast|tutorial|reaction|karaoke|8d\s*audio|24/7|live\s*stream|nonstop|mix\s*20\d\d|мегамикс|сборник|збірка|плейліст|плейлист|реакц[а-яіїєґ]*|караоке|смотрит|розбір|разбор|інтерв['’]?ю|интервью|подкаст)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Standard curated genres / mood categories (10 genres synced with Desktop).
     */
    val predefinedGenres: List<MusicGenre> = listOf(
        MusicGenre(
            id = "ua_music",
            name = "Українська музика",
            searchQuery = "українські пісні official",
            iconEmoji = "🇺🇦",
            gradientColors = listOf(0xFF134A8E, 0xFFC99E20),
            searchQueries = listOf(
                "українські пісні official",
                "українські хіти 2025",
                "Океан Ельзи Пивоваров Yaktak"
            ),
            matchTokens = listOf(
                "україн", "ua", "yaktak", "klavdia", "parfeniuk", "пивоваров",
                "kalush", "skofka", "океан", "бумбокс", "дорофєєва", "антитіла"
            ),
            isUkrainian = true
        ),
        MusicGenre(
            id = "phonk",
            name = "Фонк / Phonk",
            searchQuery = "drift phonk track",
            iconEmoji = "🔥",
            gradientColors = listOf(0xFF661D2C, 0xFFB83931),
            searchQueries = listOf(
                "drift phonk track",
                "brazilian phonk Kordhell DVRST",
                "aggressive phonk bass"
            ),
            matchTokens = listOf("phonk", "drift", "kordhell", "dvrst", "brazilian", "funk", "cowbell", "фонк")
        ),
        MusicGenre(
            id = "workout",
            name = "Тренування / Спорт",
            searchQuery = "gym workout motivation track",
            iconEmoji = "💪",
            gradientColors = listOf(0xFF9B3B12, 0xFFDC7422),
            searchQueries = listOf(
                "gym workout motivation track",
                "hardstyle gym bass track",
                "workout rap energy song"
            ),
            matchTokens = listOf("workout", "gym", "hardstyle", "motivation", "bass", "energy", "training", "phonk")
        ),
        MusicGenre(
            id = "pop",
            name = "Поп-хіти",
            searchQuery = "pop hits 2025 official music video",
            iconEmoji = "✨",
            gradientColors = listOf(0xFF712382, 0xFFC9447A),
            searchQueries = listOf(
                "pop hits 2025 official music video",
                "The Weeknd Dua Lipa Billie Eilish song",
                "global pop chart hits"
            ),
            matchTokens = listOf("pop", "hits", "weeknd", "dua lipa", "billie eilish", "chart", "official")
        ),
        MusicGenre(
            id = "rock",
            name = "Рок & Метал",
            searchQuery = "rock hits official music video",
            iconEmoji = "🎸",
            gradientColors = listOf(0xFF842913, 0xFFC95E38),
            searchQueries = listOf(
                "rock hits official music video",
                "hard rock alternative metal song",
                "Linkin Park Rammstein System of a Down"
            ),
            matchTokens = listOf("rock", "metal", "linkin park", "rammstein", "system of a down", "guitar", "alternative", "рок")
        ),
        MusicGenre(
            id = "hiphop",
            name = "Хіп-хоп / Реп",
            searchQuery = "hip hop rap official song",
            iconEmoji = "🎤",
            gradientColors = listOf(0xFF2A363F, 0xFF4E6370),
            searchQueries = listOf(
                "hip hop rap official song",
                "Travis Scott Kendrick Lamar Eminem track",
                "modern rap trap hits"
            ),
            matchTokens = listOf("hip", "hop", "rap", "trap", "travis", "kendrick", "eminem", "реп")
        ),
        MusicGenre(
            id = "edm",
            name = "Електроніка / EDM",
            searchQuery = "electronic house dance official track",
            iconEmoji = "⚡",
            gradientColors = listOf(0xFF12505B, 0xFF288FA0),
            searchQueries = listOf(
                "electronic house dance official track",
                "drum and bass techno rave track",
                "Calvin Harris David Guetta Martin Garrix"
            ),
            matchTokens = listOf("electronic", "edm", "house", "dance", "techno", "dnb", "rave", "calvin harris", "guetta", "garrix")
        ),
        MusicGenre(
            id = "lofi",
            name = "Чіл & Лоу-фай",
            searchQuery = "lofi chill beats instrumental",
            iconEmoji = "☕",
            gradientColors = listOf(0xFF441D73, 0xFF7A42A8),
            searchQueries = listOf(
                "lofi chill beats instrumental",
                "chillhop study beat",
                "ambient lofi track"
            ),
            matchTokens = listOf("lofi", "lo-fi", "chill", "chillhop", "beat", "study", "ambient"),
            maxDurationMs = 12L * 60 * 1000L
        ),
        MusicGenre(
            id = "jazz",
            name = "Джаз & Блюз",
            searchQuery = "classic jazz saxophone track",
            iconEmoji = "🎷",
            gradientColors = listOf(0xFF3F2A22, 0xFF7D5C4C),
            searchQueries = listOf(
                "classic jazz saxophone track",
                "smooth jazz blues instrumental",
                "Miles Davis Frank Sinatra jazz"
            ),
            matchTokens = listOf("jazz", "blues", "sax", "saxophone", "miles davis", "sinatra", "smooth", "swing")
        ),
        MusicGenre(
            id = "relax",
            name = "Релакс & Сон",
            searchQuery = "relaxing ambient piano track",
            iconEmoji = "🌙",
            gradientColors = listOf(0xFF1D2763, 0xFF3F52A3),
            searchQueries = listOf(
                "relaxing ambient piano track",
                "deep sleep calm instrumental",
                "acoustic chill relaxing melody"
            ),
            matchTokens = listOf("relax", "ambient", "piano", "sleep", "calm", "instrumental", "acoustic", "melody"),
            maxDurationMs = 12L * 60 * 1000L
        )
    )

    /**
     * Standard ready-made curated playlists (10 playlists synced with Desktop).
     */
    val predefinedPlaylists: List<CuratedPlaylist> = listOf(
        CuratedPlaylist(
            id = "curated_top_ua",
            title = "Топ Чарти України",
            description = "Найгарячіші новинки та улюблені хіти українського простору",
            coverUrl = "https://images.unsplash.com/photo-1511671782779-c97d3d27a1d4?w=1200&q=90",
            gradientColors = listOf(0xFF1E5AA8, 0xFFD4A82A),
            searchQuery = "українські хіти 2025 official",
            searchQueries = listOf(
                "українські хіти 2025 official",
                "Yaktak Klavdia Petrivna Parfeniuk Дорофєєва",
                "Артем Пивоваров Kalush Skofka пісня"
            ),
            matchTokens = listOf(
                "україн", "ua", "yaktak", "klavdia", "parfeniuk", "пивоваров",
                "kalush", "skofka", "дорофєєва", "океан", "бумбокс", "kola", "жадан"
            ),
            isUkrainian = true
        ),
        CuratedPlaylist(
            id = "curated_ua_rock_indie",
            title = "Український Рок та Інді",
            description = "Живі гітари, сильний вокал і легендарні українські гурти",
            gradientColors = listOf(0xFF1B4D3E, 0xFF2F8F77),
            searchQuery = "Океан Ельзи Бумбокс Антитіла official",
            searchQueries = listOf(
                "Океан Ельзи Бумбокс Антитіла official",
                "The Hardkiss Жадан і Собаки Один в каное",
                "український рок інді пісня"
            ),
            matchTokens = listOf(
                "океан", "бумбокс", "антитіла", "hardkiss", "жадан", "каное",
                "україн", "рок", "rock", "indie", "без обмежень", "скай", "друга ріка"
            ),
            isUkrainian = true
        ),
        CuratedPlaylist(
            id = "curated_ua_rap",
            title = "Український Реп & Хіп-Хоп",
            description = "Сучасний український біт, флоу та вулична енергія",
            gradientColors = listOf(0xFF3A3058, 0xFF6B56A8),
            searchQuery = "український реп Kalush Skofka alyona alyona",
            searchQueries = listOf(
                "український реп Kalush Skofka alyona alyona",
                "Wellboy Krechet Golubenko реп",
                "укр реп хіп хоп трек"
            ),
            matchTokens = listOf(
                "kalush", "skofka", "alyona", "wellboy", "krechet",
                "реп", "rap", "hip", "hop", "україн", "укр"
            ),
            isUkrainian = true
        ),
        CuratedPlaylist(
            id = "curated_phonk",
            title = "Phonk & Drift",
            description = "Агресивний бас, cowbell і нічний дріфт",
            gradientColors = listOf(0xFF6E1F2E, 0xFFC43E32),
            searchQuery = "phonk drift Kordhell DVRST",
            searchQueries = listOf(
                "phonk drift Kordhell DVRST",
                "brazilian phonk cowbell bass track",
                "aggressive phonk PlayaPhonk Pharmacist"
            ),
            matchTokens = listOf(
                "phonk", "drift", "kordhell", "dvrst", "brazilian", "funk",
                "playaphonk", "pharmacist", "cowbell", "фонк", "murder"
            )
        ),
        CuratedPlaylist(
            id = "curated_gym_power",
            title = "Для тренувань / Gym Beast",
            description = "Потужний біт, максимальна концентрація та мотивація",
            coverUrl = "https://images.unsplash.com/photo-1517838277536-f5f99be501cd?w=1200&q=90",
            gradientColors = listOf(0xFF8A2C12, 0xFFD46224),
            searchQuery = "workout gym phonk hardstyle track",
            searchQueries = listOf(
                "workout gym phonk hardstyle track",
                "gym motivation rap rock energy song",
                "high energy workout bass boosted track"
            ),
            matchTokens = listOf(
                "workout", "gym", "hardstyle", "phonk", "motivation", "bass",
                "beast", "training", "energy", "zyzz", "tevez"
            )
        ),
        CuratedPlaylist(
            id = "curated_chill_lofi",
            title = "Chill & Lofi Beats",
            description = "Затишний ритм для роботи, кодингу, читання та навчання",
            coverUrl = "https://images.unsplash.com/photo-1518495973542-4542c06a5843?w=1200&q=90",
            gradientColors = listOf(0xFF4E2368, 0xFF834EA6),
            searchQuery = "lofi hip hop chill beat track",
            searchQueries = listOf(
                "lofi hip hop chill beat track",
                "chillhop jazzhop instrumental beat",
                "study lofi aesthetic track"
            ),
            matchTokens = listOf("lofi", "lo-fi", "chill", "chillhop", "beat", "study", "jazzhop", "ambient"),
            maxDurationMs = 12L * 60 * 1000L
        ),
        CuratedPlaylist(
            id = "curated_night_drive",
            title = "Нічний Драйв & Synthwave",
            description = "Неонова естетика, аналогові синтезатори та нічні дороги",
            coverUrl = "https://images.unsplash.com/photo-1508700115892-45ecd05ae2ad?w=1200&q=90",
            gradientColors = listOf(0xFF154B6B, 0xFF2F88B2),
            searchQuery = "synthwave retrowave Kavinsky Carpenter Brut",
            searchQueries = listOf(
                "synthwave retrowave Kavinsky Carpenter Brut",
                "night drive electronic atmospheric track",
                "outrun darksynth track"
            ),
            matchTokens = listOf(
                "synthwave", "retrowave", "outrun", "darksynth", "kavinsky",
                "carpenter", "night", "drive", "cyberpunk", "80s"
            )
        ),
        CuratedPlaylist(
            id = "curated_rock_drive",
            title = "Drive & Heavy Rock",
            description = "Вибухова енергія, гітарні рифи та драйв для дороги",
            coverUrl = "https://images.unsplash.com/photo-1498038432885-c6f3f1b912ee?w=1200&q=90",
            gradientColors = listOf(0xFF7F2A17, 0xFFC95A3A),
            searchQuery = "Linkin Park Metallica Rammstein official",
            searchQueries = listOf(
                "Linkin Park Metallica Rammstein official",
                "alternative hard rock hits song",
                "Imagine Dragons Nirvana Foo Fighters song"
            ),
            matchTokens = listOf(
                "rock", "metal", "linkin park", "metallica", "rammstein",
                "nirvana", "foo fighters", "imagine dragons", "guitar", "alternative"
            )
        ),
        CuratedPlaylist(
            id = "curated_gaming_hype",
            title = "Для ігор / Gaming & Bass",
            description = "Динамічні біти, DnB і бас для катків та геймінгу",
            gradientColors = listOf(0xFF1A4D61, 0xFF3B8CA0),
            searchQuery = "gaming electronic dnb trap track",
            searchQueries = listOf(
                "gaming electronic dnb trap track",
                "NCS electronic hype bass song",
                "cyberpunk gaming phonk track"
            ),
            matchTokens = listOf(
                "gaming", "ncs", "dnb", "trap", "bass", "phonk",
                "cyberpunk", "electronic", "dubstep", "hype"
            )
        ),
        CuratedPlaylist(
            id = "curated_acoustic_relax",
            title = "Акустичний Затишок & Релакс",
            description = "Тепле живе звучання гітари, фортепіано та спокійні мелодії",
            coverUrl = "https://images.unsplash.com/photo-1510915361894-db8b60106cb1?w=1200&q=90",
            gradientColors = listOf(0xFF3B2E2A, 0xFF7E6458),
            searchQuery = "acoustic guitar indie chill song",
            searchQueries = listOf(
                "acoustic guitar indie chill song",
                "calm ambient relaxing piano track",
                "soft acoustic ballad official"
            ),
            matchTokens = listOf(
                "acoustic", "guitar", "ambient", "piano", "relax", "calm",
                "chill", "indie", "soft"
            ),
            maxDurationMs = 12L * 60 * 1000L
        )
    )

    fun buildTitleKey(title: String): String {
        var clean = title
            .replace(noiseRegex, "")
            .replace(featRegex, "")
            .trim()

        if (clean.contains(" - ")) {
            val parts = clean.split(" - ")
            if (parts.size >= 2 && parts[1].isNotBlank()) {
                clean = parts.drop(1).joinToString(" - ").trim()
            }
        }

        return clean.lowercase().replace(nonAlnumUnicodeRegex, " ").trim()
    }

    fun buildTrackSignature(artist: String, title: String): String {
        val cleanTitleKey = buildTitleKey(title)
        if (cleanTitleKey.isBlank()) return ""
        val cleanArtistKey = artist
            .replace(topicRegex, "")
            .replace(featRegex, "")
            .replace(Regex("""^YouTube\s*-?\s*""", RegexOption.IGNORE_CASE), "")
            .lowercase()
            .replace(nonAlnumUnicodeRegex, " ")
            .trim()
        return "$cleanArtistKey|$cleanTitleKey"
    }

    /**
     * Filters out short clips (<45s), overly long mixes/sets (>maxDurationMs),
     * YouTube tracks without duration metadata, and junk titles (1h mix, karaoke, podcast, etc.).
     */
    fun isQualityCuratedTrack(
        track: AudioTrack,
        maxDurationMs: Long = DEFAULT_MAX_SONG_DURATION_MS
    ): Boolean {
        if (track.isLiveStream || track.isLocal) return true
        if (track.id.startsWith("youtube_") && track.durationMs <= 0L) return false
        if (track.durationMs in 1 until MIN_SONG_DURATION_MS) return false
        if (track.durationMs > maxDurationMs) return false
        if (junkTitleRegex.containsMatchIn(track.title)) return false
        return true
    }

    private fun scoreCuratedTrack(
        track: AudioTrack,
        matchTokens: List<String>,
        isUkrainian: Boolean
    ): Int {
        val titleLower = track.title.lowercase()
        val hay = "$titleLower ${track.artist.lowercase()}"
        var score = 0
        for (rawTok in matchTokens) {
            val tok = rawTok.lowercase().trim()
            if (tok.isNotEmpty() && hay.contains(tok)) {
                score += if (titleLower.contains(tok)) 14 else 9
            }
        }
        if (isUkrainian && uaCyrillicRegex.containsMatchIn("${track.title} ${track.artist}")) {
            score += 22
        }
        if (track.durationMs in 90_000L..(6L * 60 * 1000L)) {
            score += 6
        }
        return score
    }

    /**
     * Filters, scores by token/Ukrainian Cyrillic relevance, and deduplicates tracks by
     * normalized artist|title signature (falling back to unfiltered input if strict quality
     * filtering removes every track).
     */
    fun rankAndDeduplicateCuratedTracks(
        tracks: List<AudioTrack>,
        matchTokens: List<String>,
        isUkrainian: Boolean = false,
        maxDurationMs: Long = DEFAULT_MAX_SONG_DURATION_MS
    ): List<AudioTrack> {
        if (tracks.isEmpty()) return emptyList()
        val qualityTracks = tracks.filter { isQualityCuratedTrack(it, maxDurationMs) }
        val pool = if (qualityTracks.isNotEmpty()) qualityTracks else tracks

        val seenSignatures = HashSet<String>()
        val seenIds = HashSet<String>()
        return pool
            .mapIndexed { idx, track ->
                Triple(track, scoreCuratedTrack(track, matchTokens, isUkrainian), idx)
            }
            .sortedWith(compareByDescending<Triple<AudioTrack, Int, Int>> { it.second }.thenBy { it.third })
            .map { it.first }
            .filter { track ->
                if (!seenIds.add(track.id)) return@filter false
                val sig = buildTrackSignature(track.artist, track.title)
                if (sig.isNotEmpty() && !seenSignatures.add(sig)) return@filter false
                true
            }
    }

    /**
     * Aggregates and groups any list of AudioTrack by artist name,
     * sorting artists by track count descending.
     */
    fun extractArtists(tracks: List<AudioTrack>): List<ArtistInfo> {
        if (tracks.isEmpty()) return emptyList()

        return tracks
            .filter { it.artist.isNotBlank() && it.artist != "<unknown>" && it.artist != "Unknown Artist" }
            .groupBy { it.artist.trim() }
            .map { (artistName, artistTracks) ->
                val bestArtwork = artistTracks.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
                ArtistInfo(
                    name = artistName,
                    artworkUrl = bestArtwork,
                    trackCount = artistTracks.size,
                    tracks = artistTracks
                )
            }
            .sortedByDescending { it.trackCount }
    }
}
