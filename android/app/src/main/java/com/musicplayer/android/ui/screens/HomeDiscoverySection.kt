package com.musicplayer.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.musicplayer.android.R
import com.musicplayer.android.core.online.CuratedPlaylist
import com.musicplayer.android.core.online.MusicGenre
import com.musicplayer.android.ui.theme.DarkRefTheme

/** One discovery section: no horizontal clipping or hidden partial playlist cards. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeDiscoverySection(
    playlists: List<CuratedPlaylist>,
    genres: List<MusicGenre>,
    mode: HomeDiscoveryMode,
    onModeChange: (HomeDiscoveryMode) -> Unit,
    playlistsExpanded: Boolean,
    genresExpanded: Boolean,
    onPlaylistsExpandedChange: (Boolean) -> Unit,
    onGenresExpandedChange: (Boolean) -> Unit,
    onOpenExternalPlaylists: () -> Unit,
    onOpenPlaylist: (CuratedPlaylist) -> Unit,
    onPlayPlaylist: (CuratedPlaylist) -> Unit,
    onOpenGenre: (MusicGenre) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val layout = homeShelfLayout(maxWidth.value, LocalDensity.current.fontScale)
        val columns = layout.discoveryColumns
        val compact = columns > 1
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.home_discover_music),
                letterSpacing = (-0.4).sp,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 20.sp,
                color = DarkRefTheme.TextPrimary
            )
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
                        Text(stringResource(R.string.home_discovery_playlists_empty),
                            color = DarkRefTheme.TextSecondary, fontSize = 13.sp)
                    } else {
                        val visible = homeDiscoveryItems(playlists, columns, playlistsExpanded)
                        HomeDiscoveryGrid(visible, columns, { it.id }) { playlist, cellModifier ->
                            HomeCuratedPlaylistCard(
                                playlist = playlist,
                                compact = compact,
                                modifier = cellModifier,
                                onOpen = { onOpenPlaylist(playlist) },
                                onPlay = { onPlayPlaylist(playlist) }
                            )
                        }
                        HomeDiscoveryExpand(
                            count = playlists.size, columns = columns, expanded = playlistsExpanded,
                            onToggle = { onPlaylistsExpandedChange(!playlistsExpanded) }
                        )
                    }
                }
                HomeDiscoveryMode.GENRES -> {
                    Text(
                        text = stringResource(R.string.home_discovery_genres_hint),
                        color = DarkRefTheme.TextSecondary,
                        fontSize = 13.sp
                    )
                    if (genres.isEmpty()) {
                        Text(stringResource(R.string.home_discovery_genres_empty),
                            color = DarkRefTheme.TextSecondary, fontSize = 13.sp)
                    } else {
                        val visible = homeDiscoveryItems(genres, columns, genresExpanded)
                        HomeDiscoveryGrid(visible, columns, { it.id }) { genre, cellModifier ->
                            HomeGenreCard(genre, compact, cellModifier) { onOpenGenre(genre) }
                        }
                        HomeDiscoveryExpand(
                            count = genres.size, columns = columns, expanded = genresExpanded,
                            onToggle = { onGenresExpandedChange(!genresExpanded) }
                        )
                    }
                }
            }

            // Distinct external import/browser action stays available in both modes.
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

/** The host LazyColumn is the only vertical scroll container. All grid cells fit inside it. */
@Composable
private fun <T> HomeDiscoveryGrid(
    entries: List<T>,
    columns: Int,
    keyOf: (T) -> String,
    content: @Composable (T, Modifier) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(HOME_CARD_GAP_DP.dp)) {
        entries.chunked(columns.coerceAtLeast(1)).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(HOME_CARD_GAP_DP.dp)) {
                row.forEach { entry ->
                    key(keyOf(entry)) {
                        content(entry, Modifier.weight(1f))
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun HomeDiscoveryExpand(count: Int, columns: Int, expanded: Boolean, onToggle: () -> Unit) {
    if (count <= columns * 2) return
    TextButton(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    ) {
        Text(
            if (expanded) stringResource(R.string.home_discovery_show_less)
            else stringResource(R.string.home_discovery_show_all, count),
            color = DarkRefTheme.AccentAmber,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
internal fun HomeDiscoveryModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier.heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(if (selected) DarkRefTheme.PrimaryCtaBg else DarkRefTheme.SurfaceCard)
            .border(1.dp, if (selected) Color.Transparent else DarkRefTheme.HairlineBorder, CircleShape)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (selected) DarkRefTheme.PrimaryCtaFg else DarkRefTheme.TextPrimary,
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun HomeCuratedPlaylistCard(
    playlist: CuratedPlaylist,
    compact: Boolean,
    modifier: Modifier,
    onOpen: () -> Unit,
    onPlay: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val colors = safeGradient(playlist.gradientColors.map { Color(it) })
    val openLabel = stringResource(R.string.home_open_playlist, playlist.title)
    val playLabel = stringResource(R.string.home_play_playlist, playlist.title)
    Surface(
        modifier = modifier,
        shape = shape,
        color = DarkRefTheme.SurfaceCard,
        border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder)
    ) {
        if (compact) {
            // Separate sibling targets: the card opens details; the overlay button plays.
            Box {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    PlaylistArt(
                        playlist, colors,
                        Modifier.fillMaxWidth().height(56.dp),
                        alignment = Alignment.CenterStart
                    )
                    PlaylistMetadata(playlist, compact = true, modifier = Modifier.fillMaxWidth())
                }
                PlaylistPlayButton(playLabel, onPlay, Modifier.align(Alignment.TopEnd).padding(12.dp))
            }
        } else {
            // One-column fallback: plenty of metadata width, 48dp play control.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f).heightIn(min = 76.dp)
                        .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen)
                        .padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    PlaylistArt(playlist, colors, Modifier.size(52.dp))
                    PlaylistMetadata(playlist, compact = false, modifier = Modifier.weight(1f))
                }
                PlaylistPlayButton(playLabel, onPlay, Modifier)
            }
        }
    }
}

@Composable
private fun PlaylistArt(
    playlist: CuratedPlaylist,
    colors: List<Color>,
    modifier: Modifier,
    alignment: Alignment = Alignment.Center
) {
    Box(
        modifier = modifier.clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(colors)),
        contentAlignment = alignment
    ) {
        Icon(Icons.Rounded.MusicNote, contentDescription = null,
            tint = Color.White, modifier = Modifier.padding(horizontal = 8.dp).size(24.dp))
        if (!playlist.coverUrl.isNullOrBlank()) {
            AsyncImage(playlist.coverUrl, contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun PlaylistMetadata(playlist: CuratedPlaylist, compact: Boolean, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            playlist.title,
            fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp,
            color = DarkRefTheme.TextPrimary,
            minLines = if (compact) 3 else 1, maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        if (compact || playlist.description.isNotBlank()) {
            Text(
                playlist.description, fontSize = 12.sp, lineHeight = 15.sp,
                color = DarkRefTheme.TextSecondary,
                minLines = if (compact) 2 else 1, maxLines = if (compact) 2 else 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PlaylistPlayButton(label: String, onPlay: () -> Unit, modifier: Modifier) {
    IconButton(onClick = onPlay, modifier = modifier.size(48.dp)) {
        Box(
            modifier = Modifier.size(34.dp).clip(CircleShape).background(DarkRefTheme.PrimaryCtaBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.PlayArrow, label, tint = DarkRefTheme.PrimaryCtaFg, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun HomeGenreCard(genre: MusicGenre, compact: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    val colors = safeGradient(genre.gradientColors.map { Color(it) })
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
        modifier = modifier.heightIn(min = 56.dp).clip(shape)
            .background(DarkRefTheme.SurfaceCard)
            .border(1.dp, DarkRefTheme.HairlineBorder, shape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.home_open_genre, genre.name), onClick = onOpen)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            modifier = Modifier.size(if (compact) 30.dp else 36.dp).clip(RoundedCornerShape(9.dp))
                .background(Brush.linearGradient(colors)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        Text(
            genre.name, modifier = Modifier.weight(1f),
            fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = DarkRefTheme.TextPrimary,
            minLines = if (compact) 3 else 1, maxLines = 3, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun safeGradient(colors: List<Color>): List<Color> = when {
    colors.isEmpty() -> listOf(DarkRefTheme.SurfaceCardElevated, DarkRefTheme.SurfaceCard)
    colors.size == 1 -> listOf(colors[0], colors[0])
    else -> colors
}
