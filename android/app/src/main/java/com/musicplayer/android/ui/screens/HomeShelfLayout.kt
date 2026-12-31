package com.musicplayer.android.ui.screens

import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.areTrackIdsEqual

/** Separate discovery intents. Each retains its expanded state in MainScreen. */
enum class HomeDiscoveryMode { PLAYLISTS, GENRES }

internal data class HomeShelfLayout(
    val featuredCardWidthDp: Float,
    val featuredArtworkSizeDp: Float,
    val featuredHorizontal: Boolean,
    val discoveryColumns: Int,
    val discoveryCardWidthDp: Float,
    val similarColumnWidthDp: Float
)

internal const val HOME_CARD_GAP_DP = 8f

/**
 * Phone-first sizing from the actual padded content viewport. Normal-size featured
 * tiles expose at least two covers; large text uses a roomy horizontal row instead.
 * Discovery cards share equal-width grid columns, or one full-width row when necessary.
 */
internal fun homeShelfLayout(contentWidthDp: Float, fontScale: Float): HomeShelfLayout {
    val width = contentWidthDp.coerceAtLeast(1f)
    val largeText = fontScale >= 1.3f
    val featuredHorizontal = largeText || width < 248f
    val featuredWidth = if (featuredHorizontal) {
        width.coerceAtMost(360f)
    } else {
        ((width - HOME_CARD_GAP_DP * 2f) / 2.2f).coerceIn(116f, 168f).coerceAtMost(width)
    }
    val art = if (featuredHorizontal) 52f.coerceAtMost(width) else (featuredWidth - 16f).coerceAtLeast(1f)
    val columns = when {
        largeText || width < 280f -> 1
        width >= 690f -> 4
        width >= 520f -> 3
        else -> 2
    }
    val gridWidth = ((width - HOME_CARD_GAP_DP * (columns - 1)) / columns).coerceAtLeast(1f)
    return HomeShelfLayout(featuredWidth, art, featuredHorizontal, columns, gridWidth, width.coerceAtMost(360f))
}

/** Show two complete rows initially; expanding never loses or reorders items. */
internal fun <T> homeDiscoveryItems(items: List<T>, columns: Int, expanded: Boolean): List<T> =
    if (expanded) items else items.take(columns.coerceAtLeast(1) * 2)

private val technicalFileTitle = Regex(
    """^(?:\d{10,}[_-]|file://|/storage/)|\.(?:mp3|flac|wav|m4a|aac|ogg|opus|wma|mp4)$""",
    RegexOption.IGNORE_CASE
)
private val unknownMetadata = setOf(
    "unknown", "unknown artist", "unknown title", "untitled", "невідомий", "невідома",
    "невідомий виконавець", "невідомий трек", "без назви", "неизвестный",
    "неизвестный исполнитель", "неизвестный трек", "без названия"
)

private fun knownHomeMetadata(value: String): Boolean {
    val normalized = value.trim().trim('<', '>').trim().lowercase()
    return normalized.isNotBlank() && normalized !in unknownMetadata
}

internal fun hasHomeDisplayMetadata(track: AudioTrack): Boolean =
    knownHomeMetadata(track.title) && knownHomeMetadata(track.artist) &&
        !technicalFileTitle.containsMatchIn(track.title.trim())

/** Home recommendations never append raw local files to the online feed.
 * A labelled local fallback exists only when no suitable online pick is available.
 */
internal fun homeFeaturedTracks(online: List<AudioTrack>, local: List<AudioTrack>): List<AudioTrack> {
    val onlinePicks = online.asSequence()
        .filter { !it.isLocal && hasHomeDisplayMetadata(it) }
        .distinctBy { it.id }
        .take(12)
        .toList()
    if (onlinePicks.isNotEmpty()) {
        val first = onlinePicks.first()
        return listOf(first) + com.musicplayer.android.core.audio.MixSequence.rank(
            onlinePicks.drop(1), first, strict = false, limit = 11
        )
    }
    return local.asSequence()
        .filter { it.isLocal && hasHomeDisplayMetadata(it) }
        .distinctBy { it.id }
        .take(6)
        .toList()
}

internal fun homePlayableFeaturedTracks(
    tracks: List<AudioTrack>, isOnline: Boolean, downloadedTrackIds: Set<String>
): List<AudioTrack> = if (isOnline) tracks else tracks.filter { track ->
    track.isLocal || downloadedTrackIds.any { areTrackIdsEqual(it, track.id) }
}
