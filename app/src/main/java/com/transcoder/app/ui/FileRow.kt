package com.transcoder.app.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.transcoder.app.Job
import com.transcoder.app.JobState
import com.transcoder.app.R
import com.transcoder.core.OutputFormat

/** Name, then size and duration where known, then whatever [below] adds about the file's state. */
@Composable
fun FileRow(
    name: String,
    sizeBytes: Long?,
    durationMs: Long?,
    modifier: Modifier = Modifier,
    below: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val facts = listOfNotNull(
        sizeBytes?.let { Formatter.formatShortFileSize(context, it) },
        durationMs?.let { DateUtils.formatElapsedTime(it / 1000) },
    )
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        if (facts.isNotEmpty()) Note(facts.joinToString(" · "))
        below()
    }
}

@Composable
fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)

@Composable
fun JobRow(job: Job, onCancel: () -> Unit) {
    val context = LocalContext.current
    var showLog by rememberSaveable { mutableStateOf(false) }
    FileRow(job.name, job.sizeBytes, job.durationMs) {
        when (val state = job.state) {
            JobState.Queued -> {
                Note(stringResource(R.string.state_queued))
                Action(R.string.cancel, R.string.cancel_file, job.name, onCancel)
            }
            JobState.Probing -> {
                Note(stringResource(R.string.state_probing))
                Action(R.string.cancel, R.string.cancel_file, job.name, onCancel)
            }
            is JobState.Running -> {
                val fraction = state.fraction
                if (fraction == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Note(stringResource(R.string.state_converting))
                } else {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    val percent = (fraction * 100).toInt()
                    val left = state.remainingMs
                    Note(
                        if (left == null) stringResource(R.string.percent, percent)
                        // Rounded up, so it never says 0 minutes.
                        else stringResource(R.string.percent_left, percent, ((left + 59_999) / 60_000).coerceAtLeast(1)),
                    )
                }
                Action(R.string.cancel, R.string.cancel_file, job.name, onCancel)
            }
            is JobState.Done -> {
                // The word carries the meaning; the mark is decoration.
                Note("✓ " + stringResource(R.string.state_done), MaterialTheme.colorScheme.primary)
                if (state.dropped.isNotEmpty()) {
                    val mkv = job.format == OutputFormat.MKV
                    Note(stringResource(if (mkv) R.string.subs_dropped_mkv else R.string.subs_dropped))
                }
                Row {
                    Action(R.string.open, R.string.open_file, job.name) {
                        context.launch(
                            Intent(Intent.ACTION_VIEW)
                                .setDataAndType(state.output, job.format.mime)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                        )
                    }
                    Action(R.string.share, R.string.share_file, job.name) {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType(job.format.mime)
                            .putExtra(Intent.EXTRA_STREAM, state.output)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        send.clipData = ClipData.newRawUri(null, state.output)
                        context.launch(Intent.createChooser(send, null))
                    }
                }
            }
            is JobState.Failed -> {
                Note(stringResource(state.messageRes), MaterialTheme.colorScheme.error)
                Action(R.string.details, R.string.details_file, job.name) { showLog = true }
                if (showLog) LogDialog(state.log) { showLog = false }
            }
            JobState.Cancelled -> Note(stringResource(R.string.state_cancelled))
        }
    }
}

/** [spoken] names the file for screen readers, so the buttons of different rows can be told apart. */
@Composable
private fun Action(label: Int, spoken: Int, file: String, onClick: () -> Unit) {
    val description = stringResource(spoken, file)
    TextButton(onClick, Modifier.semantics { contentDescription = description }) {
        Text(stringResource(label), Modifier.clearAndSetSemantics {})
    }
}

@Composable
private fun LogDialog(log: String, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
    title = { Text(stringResource(R.string.details)) },
    text = {
        SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
            // shortcut: only the end of the log is shown, where FFmpeg puts the error; add "copy all" if needed.
            Text(log.takeLast(20_000), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    },
)

private fun Context.launch(intent: Intent) {
    runCatching { startActivity(intent) }
        .onFailure { Toast.makeText(this, R.string.no_app, Toast.LENGTH_LONG).show() }
}
