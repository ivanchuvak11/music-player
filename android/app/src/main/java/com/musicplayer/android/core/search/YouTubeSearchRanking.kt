package com.musicplayer.android.core.search

import com.musicplayer.android.core.network.YouTubeTrackDto
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.calculateSearchRelevanceScore

internal fun shouldSupplementYouTubeSearch(
    query: String,
    primaryResults: List<YouTubeTrackDto>,
    limit: Int
): Boolean {
    if (primaryResults.isEmpty()) return true

    val minimumStrongResults = minOf(3, limit.coerceAtLeast(1))
    val strongResults = primaryResults.count { track ->
        AudioTrack.fromYouTube(track).calculateSearchRelevanceScore(query) >= 300
    }
    return strongResults < minimumStrongResults
}

/** Both lists contain provider-ranked cards. IDs are opaque and case-sensitive. */
internal fun mergeYouTubeSearchResults(
    primaryResults: List<YouTubeTrackDto>,
    supplementalResults: List<YouTubeTrackDto>,
    limit: Int
): List<YouTubeTrackDto> {
    if (limit <= 0) return emptyList()

    val seenIds = mutableSetOf<String>()
    return (primaryResults.asSequence() + supplementalResults.asSequence())
        .filter { it.externalId.isBlank() || seenIds.add(it.externalId) }
        .take(limit)
        .toList()
}
