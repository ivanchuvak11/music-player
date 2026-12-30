package com.musicplayer.android.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.musicplayer.android.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.ui.theme.DarkRefTheme

/**
 * Editorial opening Hero spotlight at the top of Home.
 * Anchors a single Warm Alabaster Primary CTA next to crisp cover art and Serif display title.
 */
@Composable
fun FeaturedSpotlightHero(
    track: AudioTrack,
    isPlaying: Boolean,
    isActiveTrack: Boolean,
    onPlayPause: () -> Unit,
    onExploreSimilar: (() -> Unit)? = null,
    onOpenPlayer: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val cardShape = RoundedCornerShape(22.dp)
    val accent = DarkRefTheme.AccentAmber
    val spotlightGlow = Brush.radialGradient(
        colors = listOf(
            accent.copy(alpha = 0.18f),
            accent.copy(alpha = 0.06f),
            Color.Transparent
        ),
        center = Offset(120f, 120f),
        radius = 520f
    )
    val badgeText = when {
        isPlaying -> "Зараз звучить"
        isActiveTrack -> "Пауза"
        else -> "У центрі уваги"
    }
    val borderColor by animateColorAsState(
        targetValue = if (isPlaying) DarkRefTheme.AccentAmber.copy(alpha = 0.52f) else DarkRefTheme.HairlineBorder,
        animationSpec = tween(durationMillis = 220),
        label = "HeroBorderColor"
    )
    val (playInteraction, playScale) = rememberTactilePressScale()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(DarkRefTheme.SurfaceCard)
            .background(spotlightGlow)
            .border(
                width = 1.dp,
                color = borderColor,
                shape = cardShape
            )
            .clickable { (onOpenPlayer ?: onPlayPause)() }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        TrackArtwork(
            artworkUrl = track.artworkUrl,
            isLiveStream = track.isLiveStream,
            size = 104.dp,
            shape = RoundedCornerShape(14.dp),
            showBorder = true,
            seedHash = track.id.hashCode()
        )

        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f))
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isPlaying) {
                    LiveEqualizerBars(
                        isPlaying = true,
                        color = accent,
                        width = 11.dp,
                        height = 10.dp
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.80f))
                    )
                }
                Text(
                    text = badgeText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = DarkRefTheme.AccentAmber,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.height(7.dp))

            AnimatedContent(
                targetState = track,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(130)) },
                contentKey = { it.id },
                label = "HeroTrackText"
            ) { displayTrack ->
                Column {
                    Text(
                        text = displayTrack.title,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.3).sp,
                        fontSize = 17.sp,
                        lineHeight = 21.sp,
                        color = DarkRefTheme.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = displayTrack.artist,
                        fontSize = 12.5.sp,
                        color = DarkRefTheme.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Single Dominant Primary CTA (Warm Alabaster pill + tactile spring scale)
                Row(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = playScale
                            scaleY = playScale
                        }
                        .height(34.dp)
                        .clip(CircleShape)
                        .background(DarkRefTheme.PrimaryCtaBg)
                        .clickable(
                            interactionSource = playInteraction,
                            indication = LocalIndication.current
                        ) { onPlayPause() }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = DarkRefTheme.PrimaryCtaFg,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = if (isPlaying) "Пауза" else "Слухати",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = DarkRefTheme.PrimaryCtaFg
                    )
                }

                if (onExploreSimilar != null) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(DarkRefTheme.SurfaceCardElevated)
                            .border(0.75.dp, DarkRefTheme.HairlineBorder, CircleShape)
                            .clickable { onExploreSimilar() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = "Схожі треки",
                            tint = DarkRefTheme.AccentAmber,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FeaturedTrackCard(
    track: AudioTrack,
    onPlay: () -> Unit,
    isCurrentTrack: Boolean = false,
    isPlayingThisTrack: Boolean = false,
    modifier: Modifier = Modifier,
    cardWidth: Dp = 144.dp,
    artworkSize: Dp = 128.dp,
    horizontal: Boolean = false
) {
    val shape = RoundedCornerShape(14.dp)
    val action = stringResource(if (isPlayingThisTrack) R.string.btn_pause else R.string.btn_play)
    val cardModifier = modifier
        .width(cardWidth)
        .clip(shape)
        .background(DarkRefTheme.SurfaceCard)
        .border(
            width = if (isCurrentTrack) 1.5.dp else 1.dp,
            color = if (isCurrentTrack) DarkRefTheme.AccentAmber else DarkRefTheme.HairlineBorder,
            shape = shape
        )
        .clickable(role = Role.Button, onClickLabel = action, onClick = onPlay)
        .padding(8.dp)

    // Both variants expose a single accessible play/pause action on the entire card.
    if (horizontal) {
        Row(
            modifier = cardModifier.heightIn(min = 64.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TrackArtwork(
                artworkUrl = track.artworkUrl,
                isLiveStream = track.isLiveStream,
                size = artworkSize,
                shape = RoundedCornerShape(10.dp),
                seedHash = track.id.hashCode()
            )
            FeaturedMetadata(
                track = track, isCurrentTrack = isCurrentTrack,
                modifier = Modifier.weight(1f), horizontal = true
            )
            FeaturedPlayBadge(isCurrentTrack, isPlayingThisTrack)
        }
    } else {
        Column(modifier = cardModifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TrackArtwork(
                    artworkUrl = track.artworkUrl,
                    isLiveStream = track.isLiveStream,
                    size = artworkSize,
                    shape = RoundedCornerShape(10.dp),
                    seedHash = track.id.hashCode()
                )
                FeaturedPlayBadge(
                    current = isCurrentTrack,
                    playing = isPlayingThisTrack,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp),
                    overArtwork = true
                )
            }
            FeaturedMetadata(track, isCurrentTrack, Modifier.fillMaxWidth(), horizontal = false)
        }
    }
}

@Composable
private fun FeaturedMetadata(
    track: AudioTrack,
    isCurrentTrack: Boolean,
    modifier: Modifier,
    horizontal: Boolean
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = track.title,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp, lineHeight = 17.sp,
            color = if (isCurrentTrack) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
            minLines = if (horizontal) 1 else 2,
            maxLines = if (horizontal) 3 else 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = track.artist,
            fontSize = 12.sp, lineHeight = 15.sp,
            color = DarkRefTheme.TextSecondary,
            maxLines = if (horizontal) 2 else 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun FeaturedPlayBadge(
    current: Boolean,
    playing: Boolean,
    modifier: Modifier = Modifier,
    overArtwork: Boolean = false
) {
    Box(
        modifier = modifier.size(36.dp)
            .clip(CircleShape)
            .background(
                when {
                    current -> DarkRefTheme.PrimaryCtaBg
                    overArtwork -> Color(0xE6111216)
                    else -> DarkRefTheme.SurfaceCardElevated
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = when {
                current -> DarkRefTheme.PrimaryCtaFg
                overArtwork -> Color.White
                else -> DarkRefTheme.TextPrimary
            },
            modifier = Modifier.size(20.dp)
        )
    }
}
