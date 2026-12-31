package com.musicplayer.android.core.audio

import androidx.media3.common.Player
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy

class QueueTransportTest {
    private var repeat = Player.REPEAT_MODE_OFF
    private var position = 0L
    private var order = listOf(0, 1, 2)
    private var cursor = 0
    private var plays = 0
    private val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
        when (method.name) {
            "getMediaItemCount" -> order.size
            "getRepeatMode" -> repeat
            "getCurrentPosition" -> position
            "hasNextMediaItem" -> cursor < order.lastIndex
            "hasPreviousMediaItem" -> cursor > 0
            "seekToNextMediaItem" -> cursor++
            "seekToPreviousMediaItem" -> cursor--
            "seekToDefaultPosition" -> { cursor = order.indexOf(args!![0] as Int) }
            "seekTo" -> { position = args!!.last() as Long }
            "play" -> plays++
            else -> error("Unexpected call: " + method.name)
        }
    } as Player

    @Test fun widgetAndControllerRespectShuffleBoundaryAndPrevious() {
        order = listOf(2, 0, 1)
        val heard = mutableListOf(order[cursor])
        repeat(2) {
            assertTrue(QueueTransport.next(player))
            heard.add(order[cursor])
        }
        assertEquals(order, heard)
        assertFalse(QueueTransport.next(player))
        assertEquals(2, plays)
        assertEquals(1, order[cursor])
        position = 4500L
        QueueTransport.previous(player)
        assertEquals(0L, position)
        assertEquals(1, order[cursor])
        QueueTransport.previous(player)
        assertEquals(0, order[cursor])
    }

    @Test fun coldNextOnlyWrapsWhenExplicitlyRepeatingAll() {
        cursor = order.lastIndex
        for (mode in listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE)) {
            repeat = mode
            assertFalse(QueueTransport.next(player))
            assertEquals(0, plays)
        }
        repeat = Player.REPEAT_MODE_ALL
        assertTrue(QueueTransport.next(player))
        assertEquals(0, cursor)
        assertEquals(1, plays)
        order = emptyList()
        cursor = -1
        assertFalse(QueueTransport.next(player))
        assertEquals(1, plays)
    }
}
