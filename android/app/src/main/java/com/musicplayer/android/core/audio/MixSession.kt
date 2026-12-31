package com.musicplayer.android.core.audio

/** Main-thread ownership shared by the UI and the background media session.
 * A cold restore is finite until a new mix is chosen. No history is written to disk.
 */
internal object MixSession {
    var generation = 0L
        private set
    var queueVersion = 0L
        private set
    private var pending: Long? = null
    private val reserved = linkedMapOf<String, AudioTrack>()
    val origin get() = reserved.values.firstOrNull()
    val active get() = reserved.isNotEmpty()

    fun start(tracks: List<AudioTrack> = emptyList()) {
        invalidate()
        queueVersion++
        reserved.clear()
        remember(tracks)
    }

    fun remember(tracks: List<AudioTrack>) {
        tracks.forEach { reserved[it.id] = it }
    }

    fun invalidate() {
        generation++
        pending = null
    }

    fun begin(seed: AudioTrack): Long? {
        if (!active || seed.isLocal || seed.isLiveStream || seed.id !in reserved || pending != null) return null
        return (++generation).also { pending = it }
    }

    fun finish(token: Long) {
        if (pending == token) pending = null
    }

    fun exclusions() = reserved.values.toList()

    fun appendToPlayer(token: Long, controller: PlayerController, seed: AudioTrack,
                       original: List<AudioTrack>, page: List<AudioTrack>, advance: Boolean) {
        val state = controller.playbackState.value
        if (state.queue.size != original.size || original.indices.any { original[it].id != state.queue[it].id }) return
        val fresh = accept(token, seed, state.currentTrack?.id, state.hasNext,
            state.repeatMode == PlaybackState.REPEAT_MODE_OFF, page, state.queue)
        if (fresh.isEmpty()) return
        controller.addTracksToQueue(fresh)
        if (advance && controller.playbackState.value.currentTrack?.id == seed.id) controller.playNext()
    }

    fun accept(token: Long, seed: AudioTrack, currentId: String?, hasNext: Boolean,
               repeatOff: Boolean, candidates: List<AudioTrack>, queue: List<AudioTrack>): List<AudioTrack> {
        if (pending != token || currentId != seed.id || hasNext || !repeatOff) return emptyList()
        return PlaybackQueueDeduplicator.filterTracksAgainstExisting(
            candidates, (queue + exclusions()).distinctBy { it.id }
        ).also { remember(it) }
    }
}
