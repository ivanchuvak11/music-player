package com.musicplayer.android.core.lyrics

import com.musicplayer.android.core.audio.AudioTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Resolution can replace an audio source without changing the queue's media ID. */
internal object LyricsPlayback {
    private val mutable = MutableStateFlow<Map<String,String>>(emptyMap())
    val replacements = mutable.asStateFlow()

    fun recording(t: AudioTrack): AudioTrack {
        val replacement = replacements.value[t.id] ?: return t
        return t.copy(id=t.id+"@"+replacement)
    }

    @Synchronized fun resolved(mediaId: String?, replacement: String? = null) {
        if (mediaId.isNullOrBlank() || mutable.value[mediaId] == replacement) return
        mutable.value = if (replacement == null) mutable.value - mediaId
            else mutable.value + (mediaId to replacement)
    }

    @Synchronized fun clear() { mutable.value = emptyMap() }
}
