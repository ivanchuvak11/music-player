package com.musicplayer.android.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicplayer.android.R
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.network.RadioStationDto
import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import com.musicplayer.android.ui.components.LiveEqualizerBars
import com.musicplayer.android.ui.components.rememberTactilePressScale
import com.musicplayer.android.ui.theme.DarkRefTheme

@Composable
fun RadioScreen(
    stations: List<RadioStationDto>,
    currentRadioIndex: Int,
    currentPlayingTrack: AudioTrack?,
    isPlaybackPlaying: Boolean,
    radioListState: LazyListState,
    headerHeightDp: Dp,
    listContentPadding: PaddingValues,
    viewModel: MainPlayerViewModel,
    onRadioIndexChange: (Int) -> Unit,
    playOnlineSafely: (() -> Unit) -> Unit
) {
    LaunchedEffect(currentRadioIndex, stations.size) {
        if (stations.isEmpty()) return@LaunchedEffect
        val targetListIdx = (currentRadioIndex + 1).coerceIn(0, stations.size)
        val isVisible = radioListState.layoutInfo.visibleItemsInfo.any { it.index == targetListIdx }
        if (!isVisible) {
            radioListState.animateScrollToItem(targetListIdx)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = headerHeightDp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            RadioBar(
                stations = stations,
                currentRadioIndex = currentRadioIndex,
                currentTrack = currentPlayingTrack,
                isPlaying = isPlaybackPlaying,
                viewModel = viewModel,
                onRadioIndexChange = onRadioIndexChange,
                playOnlineSafely = playOnlineSafely
            )
        }

        LazyColumn(
            state = radioListState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = listContentPadding.calculateBottomPadding()
            )
        ) {
            item(key = "radio_stations_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${stringResource(R.string.radio_all_stations)} (${stations.size})",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = DarkRefTheme.TextPrimary,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    Text(
                        text = "FM 88.4–107.6",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = DarkRefTheme.AccentAmber,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(DarkRefTheme.AccentAmber.copy(alpha = 0.14f))
                            .padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            itemsIndexed(
                items = stations,
                key = { _, it -> "radio_${it.stationId}" },
                contentType = { _, _ -> "station" }
            ) { stationIdx, station ->
                val isStationCurrent = currentPlayingTrack?.title == station.name || stationIdx == currentRadioIndex
                val isStationPlaying = currentPlayingTrack?.title == station.name && isPlaybackPlaying
                RadioStationCardRow(
                    station = station,
                    stationIndex = stationIdx,
                    totalStations = stations.size,
                    isCurrent = isStationCurrent,
                    isPlaying = isStationPlaying,
                    onPlayToggle = {
                        playOnlineSafely {
                            if (currentPlayingTrack?.title == station.name) {
                                if (isPlaybackPlaying) viewModel.pause() else viewModel.play()
                            } else {
                                onRadioIndexChange(stationIdx)
                                viewModel.playRadioStation(station)
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun RadioStationCardRow(
    station: RadioStationDto,
    stationIndex: Int = 0,
    totalStations: Int = 1,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlayToggle: () -> Unit
) {
    val cardShape = RoundedCornerShape(16.dp)
    val (rowInteraction, rowScale) = rememberTactilePressScale(0.985f)
    val (ctaInteraction, ctaScale) = rememberTactilePressScale(0.9f)
    val cardBg by animateColorAsState(
        targetValue = if (isCurrent) DarkRefTheme.SurfaceCardElevated else DarkRefTheme.SurfaceCard,
        animationSpec = tween(180),
        label = "StationCardBg"
    )
    val cardBorder by animateColorAsState(
        targetValue = if (isCurrent) DarkRefTheme.AccentAmber.copy(alpha = 0.55f) else DarkRefTheme.HairlineBorder,
        animationSpec = tween(180),
        label = "StationCardBorder"
    )
    val titleColor by animateColorAsState(
        targetValue = if (isCurrent) DarkRefTheme.AccentAmber else DarkRefTheme.TextPrimary,
        animationSpec = tween(180),
        label = "StationTitleColor"
    )
    val fmBadge = formatFmFrequencyForStation(stationIndex, totalStations)

    Surface(
        onClick = onPlayToggle,
        interactionSource = rowInteraction,
        shape = cardShape,
        color = cardBg,
        border = BorderStroke(
            width = 1.dp,
            color = cardBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = rowScale
                scaleY = rowScale
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isCurrent) DarkRefTheme.AccentAmber.copy(alpha = 0.16f)
                        else DarkRefTheme.SurfaceCardElevated
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (isPlaying) {
                    LiveEqualizerBars(
                        isPlaying = true,
                        color = DarkRefTheme.AccentAmber,
                        width = 16.dp,
                        height = 14.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Radio,
                        contentDescription = null,
                        tint = if (isCurrent) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = station.name,
                    fontSize = 14.5.sp,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = fmBadge,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isCurrent) DarkRefTheme.AccentAmber else DarkRefTheme.TextSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (isCurrent) DarkRefTheme.AccentAmber.copy(alpha = 0.14f)
                                else DarkRefTheme.BackgroundDark
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                    Text(
                        text = station.genre ?: "Онлайн радіо",
                        fontSize = 12.sp,
                        color = DarkRefTheme.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Text(
                        text = station.codec ?: "MP3",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = DarkRefTheme.TextMuted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(DarkRefTheme.BackgroundDark)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = ctaScale
                        scaleY = ctaScale
                    }
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (isCurrent) DarkRefTheme.PrimaryCtaBg else DarkRefTheme.SurfaceCardElevated)
                    .clickable(
                        interactionSource = ctaInteraction,
                        indication = LocalIndication.current
                    ) { onPlayToggle() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = if (isCurrent) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
