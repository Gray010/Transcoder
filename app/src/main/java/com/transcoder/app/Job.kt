package com.transcoder.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.transcoder.core.OutputFormat
import com.transcoder.core.StreamInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

/** [durationMs] is filled in after probing. */
data class Job(
    val id: Long,
    val source: Uri,
    val name: String,
    val sizeBytes: Long?,
    val durationMs: Long? = null,
    val format: OutputFormat,
    val state: JobState,
)

sealed interface JobState {
    data object Queued : JobState
    data object Probing : JobState
    data class Running(val fraction: Float?, val remainingMs: Long?) : JobState
    data class Done(val output: Uri, val dropped: List<StreamInfo>) : JobState
    data class Failed(val messageRes: Int, val log: String) : JobState
    data object Cancelled : JobState
}

object JobQueue {
    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs.asStateFlow()

    private val nextId = AtomicLong()

    /** Job id to FFmpeg session id of the running conversion. */
    @Volatile
    internal var session: Pair<Long, Long>? = null

    fun enqueue(ctx: Context, items: List<Pair<Uri, OutputFormat>>) {
        if (items.isEmpty()) return
        _jobs.update { it + items.map { (uri, format) -> newJob(ctx, uri, format) } }
        // Granting the URIs to the service keeps them readable after the activity is gone.
        val clip = ClipData.newRawUri(null, items[0].first)
        items.drop(1).forEach { clip.addItem(ClipData.Item(it.first)) }
        val intent = Intent(ctx, ConversionService::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = clip
        ctx.startForegroundService(intent)
    }

    fun cancel(id: Long) {
        setState(id, JobState.Cancelled)
        session?.takeIf { it.first == id }?.let { FFmpegKit.cancel(it.second) }
    }

    internal fun isCancelled(id: Long) = _jobs.value.any { it.id == id && it.state == JobState.Cancelled }

    /** Finished jobs keep their state, so a late callback or cancel cannot overwrite it. */
    internal fun setState(id: Long, state: JobState, durationMs: Long? = null) = _jobs.update { list ->
        list.map {
            if (it.id != id || it.state.isFinished) it
            else it.copy(state = state, durationMs = durationMs ?: it.durationMs)
        }
    }

    private val JobState.isFinished
        get() = this is JobState.Done || this is JobState.Failed || this == JobState.Cancelled

    private fun newJob(ctx: Context, uri: Uri, format: OutputFormat): Job {
        var name: String? = null
        var size: Long? = null
        // A failed query only costs the name and size; probing reports an unreadable file.
        runCatching {
            val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            ctx.contentResolver.query(uri, columns, null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getString(0)
                    size = if (it.isNull(1)) null else it.getLong(1)
                }
            }
        }
        return Job(nextId.incrementAndGet(), uri, name ?: "converted", size, null, format, JobState.Queued)
    }
}
