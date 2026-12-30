package com.musicplayer.android.ui.screens

import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.areTrackIdsEqual

/** Separate discovery intents. Each has its own remembered scroll position in MainScreen. */
enum class HomeDiscoveryMode { PLAYLISTS, GENRES }

internal data class HomeShelfLayout(
    val cardWidthDp: Float,
    val artworkSizeDp: Float,
    val genreWidthDp: Float,
    val similarColumnWidthDp: Float
)

/** Bound horizontal shelves to the actual content width, not device screen width. */
internal fun homeShelfLayout(contentWidthDp: Float, fontScale: Float): HomeShelfLayout {
    val width = contentWidthDp.coerceAtLeast(1f)
    val largeText = fontScale >= 1.3f
    // A little next-card preview at standard font sizes; max-width on tablets.
    val cardWidth = (if (largeText || width < 300f) width else width - 24f)
        .coerceAtMost(if (largeText) 360f else 316f)
    val art = if (largeText || cardWidth < 280f) 52f else 64f
    val genreWidth = width.coerceAtMost(if (largeText) 252f else 208f)
    return HomeShelfLayout(cardWidth, art.coerceAtMost(width), genreWidth, width.coerceAtMost(360f))
}

internal fun homeFeaturedTracks(online: List<AudioTrack>, local: List<AudioTrack>): List<AudioTrack> =
    (if (online.isNotEmpty()) online.take(12) + local.take(4) else local.take(6)).distinctBy { it.id }

internal fun homePlayableFeaturedTracks(
    tracks: List<AudioTrack>, isOnline: Boolean, downloadedTrackIds: Set<String>
): List<AudioTrack> = if (isOnline) tracks else tracks.filter { track ->
    track.isLocal || downloadedTrackIds.any { areTrackIdsEqual(it, track.id) }
}
