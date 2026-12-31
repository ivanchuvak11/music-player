package com.musicplayer.android.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.musicplayer.android.R
import com.musicplayer.android.core.charts.*
import com.musicplayer.android.ui.theme.DarkRefTheme
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale

private const val CHART_REFRESH_MS = 15L * 60L * 1000L

@Composable
internal fun rememberHomeChartState(baseUrl: String, isOnline: Boolean): HomeChartState {
    val context = LocalContext.current
    val preferences = remember(context.applicationContext) { ChartPreferences(context) }
    val repository = remember(preferences, baseUrl) { preferences.repository(baseUrl) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var region by remember(preferences) { mutableStateOf(preferences.region()) }
    var kind by remember(preferences) { mutableStateOf(preferences.kind()) }
    val key = remember(region, kind) { ChartKey(region, kind) }
    var snapshot by remember(repository, key) { mutableStateOf<ChartSnapshot?>(null) }
    var refreshing by remember(repository, key) { mutableStateOf(false) }
    var refresh by remember(repository, key) { mutableIntStateOf(0) }

    // Only the visible Home screen's selected region/kind is requested, never the whole world.
    // Cancelling the old key invalidates both its displayed state and its response.
    LaunchedEffect(repository, key, isOnline, lifecycle, refresh) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (snapshot == null || !isOnline) snapshot = repository.cached(key)
            if (!isOnline) {
                while (true) {
                    delay(CHART_REFRESH_MS)
                    snapshot = repository.cached(key)
                }
            }
            while (true) {
                refreshing = true
                try {
                    snapshot = repository.refresh(key)
                } finally {
                    refreshing = false
                }
                delay(CHART_REFRESH_MS)
            }
        }
    }

    return HomeChartState(
        key = key,
        snapshot = snapshot,
        refreshing = refreshing,
        onRefresh = { refresh++ },
        onRegionChange = { preferences.setRegion(it); region = it },
        onKindChange = { preferences.setKind(it); kind = it }
    )
}

internal data class HomeChartState(
    val key: ChartKey,
    val snapshot: ChartSnapshot?,
    val refreshing: Boolean,
    val onRefresh: () -> Unit,
    val onRegionChange: (String) -> Unit,
    val onKindChange: (String) -> Unit
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeChartSection(state: HomeChartState, isOnline: Boolean, modifier: Modifier = Modifier) {
    val region = state.key.region
    val kind = state.key.kind
    val refreshing = state.refreshing
    val current = state.snapshot
    var expanded by remember(state.key) { mutableStateOf(false) }
    var selectRegion by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.chart_heading),
                fontSize = 20.sp,
                letterSpacing = (-0.4).sp,
                fontWeight = FontWeight.ExtraBold,
                color = DarkRefTheme.TextPrimary
            )
            TextButton(modifier = Modifier.weight(1f), onClick = { selectRegion = true }) {
                Text(
                    stringResource(R.string.chart_region, chartRegionName(region, stringResource(R.string.chart_world))),
                    color = DarkRefTheme.TextPrimary, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(enabled = isOnline && !refreshing, onClick = state.onRefresh) {
                Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.chart_refresh),
                    tint = if (isOnline && !refreshing) DarkRefTheme.AccentAmber else DarkRefTheme.TextMuted)
            }
        }
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("popular" to R.string.chart_popular, "viral" to R.string.chart_viral).forEach { (value, label) ->
                HomeDiscoveryModeChip(
                    label = stringResource(label),
                    selected = kind == value,
                    onClick = { if (kind != value) state.onKindChange(value) }
                )
            }
        }
        if (current == null || current.status == "unavailable") {
            val message = when {
                !isOnline -> R.string.chart_offline
                refreshing || current == null -> R.string.chart_loading
                current.refreshFailed -> R.string.chart_load_failed
                else -> R.string.chart_unavailable
            }
            Text(stringResource(message), color = DarkRefTheme.TextSecondary,
                style = MaterialTheme.typography.bodyMedium)
            if (isOnline && !refreshing && current?.status == "unavailable" && !current.refreshFailed &&
                (kind != "popular" || region != "GLOBAL")) {
                TextButton(onClick = {
                    if (kind != "popular") state.onKindChange("popular")
                    if (region != "GLOBAL") state.onRegionChange("GLOBAL")
                }) {
                    Text(stringResource(R.string.chart_view_global), color = DarkRefTheme.TextPrimary)
                }
            }
        } else {
            // The source supplied by the server is authoritative. Never imply TikTok if another source is used.
            Text(
                stringResource(R.string.chart_source, current.source.orEmpty()),
                color = DarkRefTheme.TextSecondary,
                style = MaterialTheme.typography.bodySmall
            )
            current.updatedAt?.let { updated ->
                val label = remember(updated) {
                    runCatching {
                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                            .format(Date.from(Instant.parse(updated)))
                    }.getOrDefault(updated)
                }
                Text(stringResource(R.string.chart_updated_at, label),
                    color = DarkRefTheme.TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            if (current.status == "stale" || !isOnline) Text(
                stringResource(R.string.chart_stale), color = DarkRefTheme.AccentAmber,
                style = MaterialTheme.typography.bodySmall
            )
            if (refreshing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            current.items.take(if (expanded) 50 else 5).forEach { entry ->
                key(entry.rank) { HomeChartRow(entry, isOnline) }
            }
            if (current.items.size > 5) {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { expanded = !expanded }
                ) {
                    Text(if (expanded) stringResource(R.string.chart_show_less)
                        else stringResource(R.string.chart_show_all, current.items.size))
                }
            }
        }
    }
    if (selectRegion) ChartRegionDialog(
        currentRegion = region,
        onDismiss = { selectRegion = false },
        onChoose = {
            state.onRegionChange(it)
            selectRegion = false
        }
    )
}

@Composable
private fun HomeChartRow(entry: ChartEntry, isOnline: Boolean) {
    val context = LocalContext.current
    val link = remember(entry.url) { safeChartLink(entry.url) }
    val failedMessage = stringResource(R.string.chart_open_failed)
    val actionLabel = stringResource(R.string.chart_open_source)
    val click = if (link != null && isOnline) Modifier.clickable(
        role = Role.Button,
        onClickLabel = actionLabel
    ) {
        // Only an explicit click can launch an allowlisted provider's official track page.
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
            .onFailure { Toast.makeText(context, failedMessage, Toast.LENGTH_SHORT).show() }
    } else Modifier
    Surface(
        modifier = Modifier.fillMaxWidth().then(click),
        shape = RoundedCornerShape(14.dp),
        color = DarkRefTheme.SurfaceCard,
        border = BorderStroke(1.dp, DarkRefTheme.HairlineBorder)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(Modifier.size(36.dp).background(DarkRefTheme.SurfaceCardElevated, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Text(entry.rank.toString(), fontWeight = FontWeight.ExtraBold, color = DarkRefTheme.AccentAmber)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(entry.title, fontWeight = FontWeight.SemiBold, color = DarkRefTheme.TextPrimary,
                    style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(entry.artist + " · " + entry.source, color = DarkRefTheme.TextSecondary,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (link != null && isOnline) Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = null, tint = DarkRefTheme.AccentAmber, modifier = Modifier.size(18.dp)
            )
        }
    }
}

private fun chartRegionName(code: String, world: String): String =
    if (code == "GLOBAL") world else Locale("", code).getDisplayCountry(Locale.getDefault()).ifBlank { code }

@Composable
private fun ChartRegionDialog(currentRegion: String, onDismiss: () -> Unit, onChoose: (String) -> Unit) {
    val world = stringResource(R.string.chart_world)
    val regions = remember(world) {
        listOf("GLOBAL" to world) + chartCountries.map { it to chartRegionName(it, world) }.sortedBy { it.second }
    }
    var query by remember { mutableStateOf("") }
    val filtered = remember(regions, query) {
        regions.filter { (code, label) -> code.contains(query.trim(), true) || label.contains(query.trim(), true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.chart_choose_region)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it.take(60) },
                    label = { Text(stringResource(R.string.chart_find_region)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filtered, key = { it.first }) { (code, label) ->
                        val selected = code == currentRegion
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected, role = Role.RadioButton, onClick = { onChoose(code) })
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(if (code == "GLOBAL") label else "$label ($code)", modifier = Modifier.weight(1f))
                        }
                    }
                }
                if (filtered.isEmpty()) Text(stringResource(R.string.chart_no_region))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.chart_close)) } }
    )
}
