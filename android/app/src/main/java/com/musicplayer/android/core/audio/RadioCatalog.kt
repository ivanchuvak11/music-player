package com.musicplayer.android.core.audio

import com.musicplayer.android.core.network.RadioStationDto

/**
 * Curated catalog of built-in Ukrainian online radio stations available offline as defaults.
 */
object RadioCatalog {
    val DEFAULT_UA_RADIO_STATIONS: List<RadioStationDto> = listOf(
        RadioStationDto(
            stationId = "hitfm_ua",
            name = "Хіт FM",
            streamUrl = "https://online.hitfm.ua/HitFM_HD",
            country = "Ukraine",
            countryCode = "UA",
            genre = "Хіти / Поп",
            codec = "MP3/AAC"
        ),
        RadioStationDto(
            stationId = "kissfm_ua",
            name = "Kiss FM Ukraine",
            streamUrl = "https://online.kissfm.ua/KissFM_HD",
            country = "Ukraine",
            countryCode = "UA",
            genre = "Dance / EDM",
            codec = "MP3/AAC"
        ),
        RadioStationDto(
            stationId = "radioroks_ua",
            name = "Radio ROKS",
            streamUrl = "https://online.radioroks.ua/RadioROKS_HD",
            country = "Ukraine",
            countryCode = "UA",
            genre = "Рок-класика",
            codec = "MP3/AAC"
        ),
        RadioStationDto(
            stationId = "bayraktar_ua",
            name = "Радіо Байрактар",
            streamUrl = "https://online.radiobayraktar.ua/RadioBayraktar_HD",
            country = "Ukraine",
            countryCode = "UA",
            genre = "Українська музика",
            codec = "MP3/AAC"
        ),
        RadioStationDto(
            stationId = "radiorelax_ua",
            name = "Radio Relax",
            streamUrl = "https://online.radiorelax.ua/RadioRelax_HD",
            country = "Ukraine",
            countryCode = "UA",
            genre = "Легка музика / Chill",
            codec = "MP3/AAC"
        ),
        RadioStationDto(
            stationId = "radiojazz_ua",
            name = "Radio Jazz",
            streamUrl = "https://online.radiojazz.ua/RadioJazz_HD",
            country = "Ukraine",
            countryCode = "UA",
            genre = "Джаз та Блюз",
            codec = "MP3/AAC"
        ),
        RadioStationDto(
            stationId = "melodiafm_ua",
            name = "Мелодія FM",
            streamUrl = "https://online.melodiafm.ua/MelodiaFM_HD",
            country = "Ukraine",
            countryCode = "UA",
            genre = "Ретро та Хіти",
            codec = "MP3/AAC"
        ),
        RadioStationDto(
            stationId = "nasheradio_ua",
            name = "Наше Радіо",
            streamUrl = "https://online.nasheradio.ua/NasheRadio_HD",
            country = "Ukraine",
            countryCode = "UA",
            genre = "Український Поп",
            codec = "MP3/AAC"
        ),
        RadioStationDto(
            stationId = "radiotrek_ua",
            name = "Радіо Трек",
            streamUrl = "http://online2.radiotrek.rv.ua:8000/MP3_128",
            country = "Ukraine",
            countryCode = "UA",
            genre = "Поп / Новини",
            codec = "MP3"
        )
    )
}
