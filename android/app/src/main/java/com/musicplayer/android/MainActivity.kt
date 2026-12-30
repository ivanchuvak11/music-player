package com.musicplayer.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner as UiLifecycleOwner
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.PlaybackSettingsStore
import com.musicplayer.android.core.overlay.OverlayPillService
import com.musicplayer.android.ui.AppShell
import com.musicplayer.android.ui.theme.AppAppearanceStore
import com.musicplayer.android.ui.theme.DarkRefTheme

enum class SearchSourceFilter(val label: String) {
    ALL("Загально"),
    LOCAL("На пристрої"),
    YOUTUBE("YouTube Music"),
    SOUNDCLOUD("SoundCloud")
}

enum class LibrarySubTab {
    ON_DEVICE,
    FAVORITES,
    PLAYLISTS
}

enum class TrackSortOrder(val labelResId: Int) {
    DEFAULT(R.string.sort_default),
    TITLE_ASC(R.string.sort_title_asc),
    TITLE_DESC(R.string.sort_title_desc),
    ARTIST_ASC(R.string.sort_artist_asc),
    DURATION_DESC(R.string.sort_duration_desc),
    DURATION_ASC(R.string.sort_duration_asc)
}

fun List<AudioTrack>.sortedByOrder(order: TrackSortOrder): List<AudioTrack> = when (order) {
    TrackSortOrder.DEFAULT -> this
    TrackSortOrder.TITLE_ASC -> this.sortedBy { it.title.lowercase() }
    TrackSortOrder.TITLE_DESC -> this.sortedByDescending { it.title.lowercase() }
    TrackSortOrder.ARTIST_ASC -> this.sortedWith(compareBy({ it.artist.lowercase() }, { it.title.lowercase() }))
    TrackSortOrder.DURATION_DESC -> this.sortedByDescending { it.durationMs }
    TrackSortOrder.DURATION_ASC -> this.sortedBy { it.durationMs }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppAppearanceStore.init(this)
        PlaybackSettingsStore.init(this)
        setContent {
            val bgColor by animateColorAsState(
                targetValue = DarkRefTheme.BackgroundDark,
                animationSpec = tween(450),
                label = "AppBackgroundTransition"
            )
            val isLightBg = DarkRefTheme.isLightMode
            SideEffect {
                val argb = android.graphics.Color.argb(
                    (bgColor.alpha * 255).toInt(),
                    (bgColor.red * 255).toInt(),
                    (bgColor.green * 255).toInt(),
                    (bgColor.blue * 255).toInt()
                )
                @Suppress("DEPRECATION")
                window.statusBarColor = argb
                @Suppress("DEPRECATION")
                window.navigationBarColor = argb
                val insetsController = WindowCompat.getInsetsController(window, window.decorView)
                insetsController.isAppearanceLightStatusBars = isLightBg
                insetsController.isAppearanceLightNavigationBars = isLightBg
            }
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = bgColor
                ) {
                    // Compose UI 1.6 and Lifecycle 2.8.0 use separate composition locals.
                    CompositionLocalProvider(LocalLifecycleOwner provides UiLifecycleOwner.current) {
                        AppShell()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        try {
            OverlayPillService.setAppInForeground(true)
            OverlayPillService.startIfEnabled(this)
        } catch (t: Throwable) {
            android.util.Log.e("MainActivity", "OverlayPillService onStart failed", t)
        }
    }

    override fun onStop() {
        try {
            OverlayPillService.setAppInForeground(false)
        } catch (t: Throwable) {
            android.util.Log.e("MainActivity", "OverlayPillService onStop failed", t)
        }
        super.onStop()
    }
}
