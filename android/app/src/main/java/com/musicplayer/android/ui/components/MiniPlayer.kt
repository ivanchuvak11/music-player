package com.musicplayer.android.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.PlaybackState
import com.musicplayer.android.ui.theme.DarkRefTheme

@Composable
fun MiniPlayer(
    playbackState: PlaybackState,
    currentOrRememberedTrack: AudioTrack?,
    rememberedPosition: Long,
    isSleepTimerActive: Boolean,
    sleepTimerRemainingSeconds: Long,
    onExpandNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    isFavorite: Boolean,
    modifier: Modifier = Modifier
) {
    if (currentOrRememberedTrack == null) return

    val configuration = LocalConfiguration.current
    val showPrevButton = configuration.screenWidthDp >= 350 && configuration.fontScale < 1.4f
    val totalDuration = if (playbackState.durationMs > 0L) playbackState.durationMs else currentOrRememberedTrack.durationMs
    val currentPos = if (playbackState.currentTrack != null) playbackState.currentPositionMs else rememberedPosition
    val progressFraction = if (totalDuration > 0L) (currentPos.toFloat() / totalDuration.toFloat()).coerceIn(0f, 1f) else 0f
    val dockShape = RoundedCornerShape(20.dp)
    val dockGradient = Brush.linearGradient(
        colors = listOf(
            DarkRefTheme.SurfaceCardElevated,
            DarkRefTheme.SurfaceCard
        )
    )
    val swipeThresholdPx = with(LocalDensity.current) { 52.dp.toPx() }
    var horizontalDragAccum by remember { mutableFloatStateOf(0f) }
    val latestOnPrevious by rememberUpdatedState(onPrevious)
    val latestOnNext by rememberUpdatedState(onNext)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(dockShape)
            .background(dockGradient)
            .border(
                width = 1.dp,
                color = if (playbackState.isPlaying) DarkRefTheme.AccentAmber.copy(alpha = 0.42f) else DarkRefTheme.HairlineBorder,
                shape = dockShape
            )
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { horizontalDragAccum = 0f },
                    onDragEnd = {
                        if (horizontalDragAccum <= -swipeThresholdPx) {
                            latestOnNext()
                        } else if (horizontalDragAccum >= swipeThresholdPx) {
                            latestOnPrevious()
                        }
                        horizontalDragAccum = 0f
                    },
                    onDragCancel = { horizontalDragAccum = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        horizontalDragAccum += dragAmount
                    }
                )
            }
            .clickable(
                onClickLabel = "Відкрити плеєр",
                role = Role.Button
            ) { onExpandNowPlaying() }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TrackArtwork(
                    artworkUrl = currentOrRememberedTrack.artworkUrl,
                    isLiveStream = currentOrRememberedTrack.isLiveStream,
                    size = 44.dp,
                    shape = RoundedCornerShape(12.dp),
                    showBorder = true,
                    seedHash = currentOrRememberedTrack.id.hashCode()
                )

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = currentOrRememberedTrack.title,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            letterSpacing = (-0.2).sp,
                            color = DarkRefTheme.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isSleepTimerActive && sleepTimerRemainingSeconds > 0L) {
                            val timerLabel = if (sleepTimerRemainingSeconds < 60L) {
                                "< 1 хв"
                            } else {
                                "${(sleepTimerRemainingSeconds + 59L) / 60L} хв"
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = timerLabel,
                                fontSize = 11.sp,
                                color = DarkRefTheme.AccentAmber,
                                fontWeight = FontWeight.SemiBold,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (playbackState.isPlaying) {
                            LiveEqualizerBars(
                                isPlaying = true,
                                color = DarkRefTheme.AccentAmber,
                                width = 10.dp,
                                height = 9.dp
                            )
                        }
                        Text(
                            text = currentOrRememberedTrack.artist,
                            fontSize = 12.sp,
                            lineHeight = 15.sp,
                            color = DarkRefTheme.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(2.dp))

                Box(
                    modifier = Modifier
                        .sizeIn(minWidth = 40.dp, minHeight = 44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onToggleFavorite() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isFavorite) "Прибрати з улюблених" else "Додати в улюблені",
                        tint = if (isFavorite) DarkRefTheme.AccentPink else DarkRefTheme.TextMuted,
                        modifier = Modifier.size(19.dp)
                    )
                }

                if (showPrevButton) {
                    Box(
                        modifier = Modifier
                            .sizeIn(minWidth = 38.dp, minHeight = 44.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { onPrevious() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = "Попередній трек",
                            tint = DarkRefTheme.TextSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                val (miniPlayInteraction, miniPlayScale) = rememberTactilePressScale()
                Box(
                    modifier = Modifier
                        .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
                        .clickable(
                            interactionSource = miniPlayInteraction,
                            indication = null,
                            role = Role.Button
                        ) { onTogglePlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = miniPlayScale
                                scaleY = miniPlayScale
                            }
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(DarkRefTheme.PrimaryCtaBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) "Пауза" else "Відтворити",
                            tint = DarkRefTheme.PrimaryCtaFg,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .sizeIn(minWidth = 40.dp, minHeight = 44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onNext() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Наступний трек",
                        tint = DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            if (totalDuration > 0L) {
                LinearProgressIndicator(
                    progress = { progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = DarkRefTheme.AccentAmber,
                    trackColor = DarkRefTheme.DividerSubtle
                )
            }
        }
    }
}
