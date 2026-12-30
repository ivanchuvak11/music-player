package com.musicplayer.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicplayer.android.R
import com.musicplayer.android.core.network.ReleaseNotes
import com.musicplayer.android.ui.theme.DarkRefTheme

@Composable
internal fun rememberUpdateNotes(body: String): List<String> {
    val locale = LocalConfiguration.current.locales[0]?.language ?: "uk"
    return remember(body, locale) { ReleaseNotes.parse(body, locale) }
}

/** Display plain text only: no Markdown renderer, auto-link or clickable external URLs. */
@Composable
internal fun ReleaseNotesList(items: List<String>, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (items.isEmpty()) {
            Text(stringResource(R.string.update_notes_unavailable),
                color = DarkRefTheme.TextSecondary, style = MaterialTheme.typography.bodyMedium)
        } else {
            for (item in items) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    Text("•", color = DarkRefTheme.AccentAmber, fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium)
                    Text(item, modifier = Modifier.weight(1f), color = DarkRefTheme.TextSecondary,
                        style = MaterialTheme.typography.bodyMedium, lineHeight = 20.sp)
                }
            }
        }
    }
}

/** Bundled, localized notes describe the actual installed build and need no internet. */
@Composable
internal fun CurrentReleaseNotesDialog(version: String, onDismiss: () -> Unit, onCheckForUpdates: (() -> Unit)? = null) {
    val notes = stringArrayResource(R.array.current_release_notes).asList()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DarkRefTheme.SurfaceCard,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(stringResource(R.string.update_whats_new_version, version),
                fontWeight = FontWeight.ExtraBold, color = DarkRefTheme.TextPrimary)
        },
        text = {
            ReleaseNotesList(notes, Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_done), color = DarkRefTheme.AccentAmber) }
        },
        dismissButton = if (onCheckForUpdates != null) {
            {
                TextButton(onClick = { onDismiss(); onCheckForUpdates() }) {
                    Text(stringResource(R.string.update_check), color = DarkRefTheme.TextSecondary)
                }
            }
        } else null
    )
}
