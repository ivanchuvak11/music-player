package com.musicplayer.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.musicplayer.android.R
import com.musicplayer.android.core.online.CuratedPlaylist
import com.musicplayer.android.core.online.MusicGenre
import com.musicplayer.android.ui.theme.DarkRefTheme

/** One discovery section: switch between actual curated playlists and genre browsing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeDiscoverySection(
    playlists: List<CuratedPlaylist>,
    genres: List<MusicGenre>,
    mode: HomeDiscoveryMode,
    onModeChange: (HomeDiscoveryMode) -> Unit,
    playlistRowState: LazyListState,
    genreRowState: LazyListState,
    onOpenExternalPlaylists: () -> Unit,
    onOpenPlaylist: (CuratedPlaylist) -> Unit,
    onPlayPlaylist: (CuratedPlaylist) -> Unit,
    onOpenGenre: (MusicGenre) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val layout = homeShelfLayout(maxWidth.value, LocalDensity.current.fontScale)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.home_discover_music),
                letterSpacing = (-0.4).sp,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 20.sp,
                color = DarkRefTheme.TextPrimary
            )
            // Wrap on narrow screens and large text; minimum 48dp tappable bounds.
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HomeDiscoveryModeChip(
                    label = stringResource(R.string.home_discovery_playlists),
                    selected = mode == HomeDiscoveryMode.PLAYLISTS,
                    onClick = { onModeChange(HomeDiscoveryMode.PLAYLISTS) }
                )
                HomeDiscoveryModeChip(
                    label = stringResource(R.string.home_discovery_genres),
                    selected = mode == HomeDiscoveryMode.GENRES,
                    onClick = { onModeChange(HomeDiscoveryMode.GENRES) }
                )
            }

            when (mode) {
                HomeDiscoveryMode.PLAYLISTS -> {
                    Text(
                        text = stringResource(R.string.home_discovery_playlists_hint),
                        fontSize = 13.sp,
                        color = DarkRefTheme.TextSecondary
                    )
                    if (playlists.isEmpty()) {
                        Text(
                            text = stringResource(R.string.home_discovery_playlists_empty),
                            color = DarkRefTheme.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        LazyRow(
                            state = playlistRowState,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 2.dp)
                        ) {
                            items(items = playlists, key = { "cur_${it.id}" }, contentType = { "playlist" }) { playlist ->
                                HomeCuratedPlaylistCard(
                                    playlist = playlist,
                                    width = layout.cardWidthDp.dp,
                                    artworkSize = layout.artworkSizeDp.dp,
                                    onOpen = { onOpenPlaylist(playlist) },
                                    onPlay = { onPlayPlaylist(playlist) }
                                )
                            }
                        }
                    }
                }
                HomeDiscoveryMode.GENRES -> {
                    Text(
                        text = stringResource(R.string.home_discovery_genres_hint),
                        color = DarkRefTheme.TextSecondary,
                        fontSize = 13.sp
                    )
                    if (genres.isEmpty()) {
                        Text(
                            text = stringResource(R.string.home_discovery_genres_empty),
                            color = DarkRefTheme.TextSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        LazyRow(
                            state = genreRowState,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 2.dp)
                        ) {
                            items(items = genres, key = { "genre_${it.id}" }, contentType = { "genre" }) { genre ->
                                HomeGenreCard(
                                    genre = genre,
                                    width = layout.genreWidthDp.dp,
                                    onOpen = { onOpenGenre(genre) }
                                )
                            }
                        }
                    }
                }
            }
            // The external playlist import/browser is distinct from either discovery mode.
            TextButton(
                onClick = onOpenExternalPlaylists,
                modifier = Modifier.align(Alignment.Start).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = stringResource(R.string.home_open_youtube_playlists),
                    color = DarkRefTheme.AccentAmber,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun HomeDiscoveryModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(if (selected) DarkRefTheme.PrimaryCtaBg else DarkRefTheme.SurfaceCard)
            .border(1.dp, if (selected) Color.Transparent else DarkRefTheme.HairlineBorder, CircleShape)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun HomeCuratedPlaylistCard(
    playlist: CuratedPlaylist,
    width: Dp,
    artworkSize: Dp,
    onOpen: () -> Unit,
    onPlay: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val colors = playlist.gradientColors.map { Color(it) }
        .ifEmpty { listOf(DarkRefTheme.SurfaceCardElevated, DarkRefTheme.SurfaceCard) }
    val openLabel = stringResource(R.string.home_open_playlist, playlist.title)
    val playLabel = stringResource(R.string.home_play_playlist, playlist.title)
    Surface(
        modifier = Modifier.width(width),
        shape = shape,
        color = DarkRefTheme.SurfaceCard,
        border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Two sibling actions: tapping metadata opens details; play is a separate target.
            Row(
                modifier = Modifier.weight(1f)
                    .heightIn(min = 72.dp)
                    .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
                    .padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Box(
                    modifier = Modifier.size(artworkSize).clip(RoundedCornerShape(10.dp))
                        .background(Brush.linearGradient(colors)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                    if (!playlist.coverUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = playlist.coverUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = playlist.title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = DarkRefTheme.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (playlist.description.isNotBlank()) {
                        Text(
                            text = playlist.description,
                            fontSize = 12.sp,
                            color = DarkRefTheme.TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            IconButton(
                onClick = onPlay,
                modifier = Modifier.size(48.dp)
            ) {
                Box(
                    modifier = Modifier.size(32.dp).clip(CircleShape).background(DarkRefTheme.PrimaryCtaBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.PlayArrow, playLabel, tint = DarkRefTheme.PrimaryCtaFg, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun HomeGenreCard(genre: MusicGenre, width: Dp, onOpen: () -> Unit) {
    val colors = genre.gradientColors.map { Color(it) }
        .ifEmpty { listOf(DarkRefTheme.AccentAmber, DarkRefTheme.AccentPrimary) }
    val icon = when (genre.id) {
        "ua_hits" -> Icons.Rounded.MusicNote
        "pop" -> Icons.Rounded.AutoAwesome
        "rock" -> Icons.Rounded.ElectricBolt
        "hiphop" -> Icons.Rounded.Mic
        "lofi" -> Icons.Rounded.Headphones
        "edm" -> Icons.Rounded.GraphicEq
        "workout" -> Icons.Rounded.FitnessCenter
        "relax" -> Icons.Rounded.Bedtime
        "jazz" -> Icons.Rounded.Piano
        else -> Icons.Rounded.MusicNote
    }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier.width(width).heightIn(min = 56.dp)
            .clip(shape)
            .background(DarkRefTheme.SurfaceCard)
            .border(1.dp, DarkRefTheme.HairlineBorder, shape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.home_open_genre, genre.name), onClick = onOpen)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Box(
            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(9.dp))
                .background(Brush.linearGradient(colors)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Text(
            text = genre.name,
            modifier = Modifier.weight(1f),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = DarkRefTheme.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
