package com.musicplayer.android.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds

/**
 * A measured header and a clipped content viewport in normal layout flow.
 * No scrolling child can draw underneath the header or bottom dock.
 */
@Composable
internal fun MainContentViewport(
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Column(modifier) {
        header()
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            content()
        }
    }
}
