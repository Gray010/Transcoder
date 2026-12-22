package com.transcoder.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.transcoder.app.R
import com.transcoder.core.OutputFormat

@Composable
fun FormatList(formats: List<OutputFormat>, selected: OutputFormat, onSelect: (OutputFormat) -> Unit) {
    Column(Modifier.selectableGroup()) {
        formats.forEachIndexed { i, format ->
            if (i > 0) Separator()
            val (name, hint) = format.labels
            Row(
                Modifier
                    .fillMaxWidth()
                    .selectable(selected = format == selected, role = Role.RadioButton) { onSelect(format) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(name), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Screen readers already hear "selected" from the row.
                if (format == selected) {
                    Text(
                        "✓",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 12.dp).clearAndSetSemantics {},
                    )
                }
            }
        }
    }
}

private val OutputFormat.labels: Pair<Int, Int>
    get() = when (this) {
        OutputFormat.MP4 -> R.string.fmt_mp4 to R.string.hint_mp4
        OutputFormat.MKV -> R.string.fmt_mkv to R.string.hint_mkv
        OutputFormat.MOV -> R.string.fmt_mov to R.string.hint_mov
        OutputFormat.WEBM -> R.string.fmt_webm to R.string.hint_webm
        OutputFormat.AVI -> R.string.fmt_avi to R.string.hint_avi
        OutputFormat.TS -> R.string.fmt_ts to R.string.hint_ts
        OutputFormat.FLV -> R.string.fmt_flv to R.string.hint_flv
        OutputFormat.THREE_GP -> R.string.fmt_three_gp to R.string.hint_three_gp
        OutputFormat.GIF -> R.string.fmt_gif to R.string.hint_gif
        OutputFormat.MP3 -> R.string.fmt_mp3 to R.string.hint_mp3
        OutputFormat.M4A_AAC -> R.string.fmt_m4a_aac to R.string.hint_m4a_aac
        OutputFormat.FLAC -> R.string.fmt_flac to R.string.hint_flac
        OutputFormat.WAV -> R.string.fmt_wav to R.string.hint_wav
        OutputFormat.OGG -> R.string.fmt_ogg to R.string.hint_ogg
        OutputFormat.OPUS -> R.string.fmt_opus to R.string.hint_opus
        OutputFormat.M4A_ALAC -> R.string.fmt_m4a_alac to R.string.hint_m4a_alac
        OutputFormat.AIFF -> R.string.fmt_aiff to R.string.hint_aiff
    }
