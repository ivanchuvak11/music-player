package com.musicplayer.android.core.charts

import kotlinx.serialization.Serializable
import java.net.URI
import java.time.Instant
import java.util.Locale

internal val chartCountries = Locale.getISOCountries().toSet()
internal const val CHART_CACHE_AGE_MS = 72L * 60 * 60 * 1000

@Serializable
internal data class ChartEntry(
    val rank: Int,
    val title: String,
    val artist: String,
    val url: String,
    val source: String,
    val artworkUrl: String? = null
)

@Serializable
internal data class ChartSnapshot(
    val region: String,
    val kind: String,
    val status: String,
    val snapshotId: String? = null,
    val updatedAt: String? = null,
    val source: String? = null,
    val items: List<ChartEntry> = emptyList(),
    @kotlinx.serialization.Transient val refreshFailed: Boolean = false
)

internal data class ChartKey(val region: String, val kind: String) {
    init {
        require(isChartRegion(region))
        require(kind == "popular" || kind == "viral")
    }
}

@Serializable
internal data class CachedChart(val snapshot: ChartSnapshot, val receivedAtMs: Long)

internal fun isChartRegion(region: String): Boolean = region == "GLOBAL" || region in chartCountries

internal fun defaultChartRegion(country: String): String =
    country.uppercase(Locale.ROOT).takeIf { it in chartCountries } ?: "UA"

internal fun validChart(snapshot: ChartSnapshot, key: ChartKey): Boolean {
    if (snapshot.region != key.region || snapshot.kind != key.kind) return false
    if (snapshot.status == "unavailable") return snapshot.items.isEmpty()
    if (snapshot.status !in setOf("ready", "stale")) return false
    if (snapshot.snapshotId.isNullOrBlank() || snapshot.snapshotId.length > 160 ||
        snapshot.source.isNullOrBlank() || snapshot.source.length > 160 ||
        runCatching { Instant.parse(snapshot.updatedAt) }.isFailure ||
        snapshot.items.isEmpty() || snapshot.items.size > 50) return false
    return snapshot.items.zipWithNext().all { (a, b) -> a.rank < b.rank } &&
        snapshot.items.all {
            it.rank in 1..50 && it.title.isNotBlank() && it.title.length <= 512 &&
                it.artist.isNotBlank() && it.artist.length <= 512 &&
                it.source.isNotBlank() && it.source.length <= 160 && it.url.length <= 2048
        }
}

internal fun freshChartDate(snapshot: ChartSnapshot, key: ChartKey, now: Long): Boolean {
    val sourceMs = runCatching { Instant.parse(snapshot.updatedAt).toEpochMilli() }.getOrNull() ?: return false
    val ageLimit = if (key.kind == "viral") CHART_CACHE_AGE_MS else 336L * 60 * 60 * 1000
    return sourceMs > now - ageLimit && sourceMs <= now + 5L * 60 * 1000
}
internal fun staleChart(cache: CachedChart?, key: ChartKey, now: Long): ChartSnapshot? =
    cache?.takeIf {
        it.receivedAtMs in (now - CHART_CACHE_AGE_MS)..now &&
            validChart(it.snapshot, key) && it.snapshot.status != "unavailable" && freshChartDate(it.snapshot, key, now)
    }?.snapshot?.copy(status = "stale")

/** Never dispatch arbitrary, redirected, executable, download or custom-scheme URL from a chart. */
internal fun safeChartLink(raw: String): String? {
    if (raw.length > 2048 || raw.any { it.isISOControl() || it == '\\' || it.isWhitespace() }) return null
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    if (!"https".equals(uri.scheme, true) || uri.rawUserInfo != null || uri.port != -1 ||
        uri.rawFragment != null || uri.host == null) return null
    val host = uri.host.lowercase(Locale.ROOT)
    val path = uri.rawPath ?: return null
    // Accept encoded display-name segments, never encoded separators, traversal or control bytes.
    if (Regex("(?i)%2f|%5c|%2e|%25|%00|%0[0-9a-f]|%1[0-9a-f]|%7f").containsMatchIn(path) ||
        path.split('/').any { it == "." || it == ".." }) return null
    val q = uri.rawQuery
    val yt = "[A-Za-z0-9_-]{11}"
    val slug = "[^/?#]+"
    val safe = when (host) {
        "youtube.com", "www.youtube.com", "music.youtube.com" ->
            (path == "/watch" && q?.matches(Regex("v=$yt")) == true) ||
                (path.matches(Regex("/shorts/$yt")) && q == null)
        "youtu.be" -> path.matches(Regex("/$yt")) && q == null
        "tiktok.com", "www.tiktok.com" -> path.matches(Regex("/music/$slug-[0-9]{5,30}")) && q == null
        "open.spotify.com" -> path.matches(Regex("/track/[A-Za-z0-9]{22}")) && q == null
        "music.apple.com" ->
            (path.matches(Regex("/[A-Za-z]{2}/song/$slug/[0-9]+")) && q == null) ||
                (path.matches(Regex("/[A-Za-z]{2}/album/$slug/[0-9]+")) && q?.matches(Regex("i=[0-9]+")) == true)
        "soundcloud.com", "www.soundcloud.com", "audius.co", "www.audius.co" ->
            path.matches(Regex("/[A-Za-z0-9_-]+/[A-Za-z0-9_-]+")) && q == null &&
                path.substringAfter('/').substringBefore('/').lowercase(Locale.ROOT) !in setOf("download", "redirect", "login", "oauth", "settings", "stream", "search", "api")
        "last.fm", "www.last.fm" -> path.matches(Regex("/music/$slug/_/$slug")) && q == null
        "musicbrainz.org" -> path.matches(Regex("/recording/[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")) && q == null
        "listenbrainz.org" -> path.matches(Regex("/track/[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")) && q == null
        "jamendo.com", "www.jamendo.com" -> path.matches(Regex("/track/[0-9]+(/$slug)?")) && q == null
        "deezer.com", "www.deezer.com" -> path.matches(Regex("/([A-Za-z]{2}/)?track/[0-9]+")) && q == null
        "shazam.com", "www.shazam.com" -> path.matches(Regex("/track/[0-9]+(/$slug)?")) && q == null
        else -> false
    }
    return raw.takeIf { safe }
}
