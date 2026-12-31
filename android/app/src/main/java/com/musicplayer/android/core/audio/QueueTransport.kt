package com.musicplayer.android.core.audio

import androidx.media3.common.Player

/** Media3 owns shuffle order. A Next request at a finite boundary must not call play(). */
internal object QueueTransport {
    fun next(player: Player): Boolean {
        when {
            player.hasNextMediaItem() -> player.seekToNextMediaItem()
            player.repeatMode == Player.REPEAT_MODE_ALL && player.mediaItemCount > 0 ->
                player.seekToDefaultPosition(0)
            else -> return false
        }
        player.play()
        return true
    }

    fun previous(player: Player) {
        if (player.mediaItemCount == 0) return
        if (player.currentPosition > 3500L) {
            player.seekTo(0L)
            return
        }
        if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
        else player.seekTo(0L)
        player.play()
    }
}
