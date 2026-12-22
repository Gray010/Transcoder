package com.transcoder.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.transcoder.app.JobQueue
import com.transcoder.app.MainViewModel
import com.transcoder.app.R
import com.transcoder.core.Mode
import com.transcoder.core.OutputFormat
import com.transcoder.core.hasSpeedChoice

@Composable
fun MainScreen(vm: MainViewModel) = TranscoderTheme(vm.mode) {
    val context = LocalContext.current
    val jobs by JobQueue.jobs.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.pick(it) }
    // Any file in Video mode: .ts files often have no video MIME type. Audio can come out of a video.
    val choose = { picker.launch(if (vm.mode == Mode.VIDEO) arrayOf("*/*") else arrayOf("audio/*", "video/*", "*/*")) }
    // The answer does not matter: conversion runs either way, only the progress notification is hidden.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.padding(top = 24.dp).semantics { heading() },
                )
                SegmentedControl(
                    labels = listOf(stringResource(R.string.mode_video), stringResource(R.string.mode_audio)),
                    selected = vm.mode.ordinal,
                    onSelect = { vm.mode = Mode.entries[it] },
                )
                GroupedCard(stringResource(R.string.files_header)) {
                    jobs.forEach { job ->
                        key(job.id) {
                            JobRow(job) { JobQueue.cancel(job.id) }
                            Separator()
                        }
                    }
                    vm.picked.forEachIndexed { index, file ->
                        FileRow(file.name ?: file.uri.lastPathSegment.orEmpty(), file.sizeBytes, file.durationMs, Modifier.clickable(role = Role.Button) { choose() }) {
                            Note(stringResource(if (file.probing) R.string.reading_file else R.string.state_ready))
                        }
                        val format = vm.format
                        val choice = remember(file.probe, format) {
                            file.probe != null && hasSpeedChoice(file.probe, format)
                        }
                        if (choice) PlayAnywhereRow(file.playAnywhere) { vm.setPlayAnywhere(index, it) }
                        Separator()
                    }
                    Text(
                        stringResource(
                            if (vm.picked.isEmpty()) R.string.choose_files else R.string.choose_other_files,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { choose() }
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
                GroupedCard(stringResource(R.string.format_header)) {
                    val formats = remember(vm.mode) { OutputFormat.entries.filter { it.mode == vm.mode } }
                    FormatList(formats, vm.format) { vm.format = it }
                }
            }
            ConvertButton(enabled = vm.picked.isNotEmpty() && vm.picked.none { it.probing }) {
                vm.convert()
                if (shouldAskForNotifications(context)) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

/** The whole row is one switch for screen readers and touch. */
@Composable
private fun PlayAnywhereRow(checked: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .toggleable(checked, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = 48.dp)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.play_anywhere), style = MaterialTheme.typography.bodyLarge)
        Note(stringResource(if (checked) R.string.play_anywhere_hint_on else R.string.play_anywhere_hint_off))
    }
    // The theme's primary is the accent of the current mode, so the default colours match.
    Switch(checked, onCheckedChange = null)
}

/** True once, on the first Convert, when the permission exists and is not yet granted. */
private fun shouldAskForNotifications(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 33) return false
    if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
        return false
    }
    val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
    if (prefs.getBoolean("asked_notifications", false)) return false
    prefs.edit().putBoolean("asked_notifications", true).apply()
    return true
}

@Composable
private fun ConvertButton(enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // Shrinks the instant the finger lands, springs back on release.
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, if (pressed) snap() else motionSpec(), label = "press")
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .heightIn(min = 50.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
    ) {
        Text(stringResource(R.string.convert), style = MaterialTheme.typography.titleMedium)
    }
}
