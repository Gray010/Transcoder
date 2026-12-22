package com.transcoder.app

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.transcoder.core.OutputFormat
import com.transcoder.core.StreamInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
        val added = items.map { (uri, format) ->
            Job(nextId.incrementAndGet(), uri, FALLBACK_NAME, null, null, format, JobState.Queued)
        }
        _jobs.update { it + added }
        // Granting the URIs to the service keeps them readable after the activity is gone.
        val clip = ClipData.newRawUri(null, items[0].first)
        items.drop(1).forEach { clip.addItem(ClipData.Item(it.first)) }
        val intent = Intent(ctx, ConversionService::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = clip
        ctx.startForegroundService(intent)
        // The service starts above, while the app is surely in the foreground; names follow off the main thread.
        val app = ctx.applicationContext
        CoroutineScope(Dispatchers.IO).launch { added.forEach { describe(app, it.id, it.source) } }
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

    /** Fills in the job's name and size and returns the name. Blocks, so not for the main thread. */
    internal fun describe(ctx: Context, id: Long, uri: Uri): String {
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
        val found = name ?: FALLBACK_NAME
        _jobs.update { list -> list.map { if (it.id == id) it.copy(name = found, sizeBytes = size) else it } }
        return found
    }
}

private const val FALLBACK_NAME = "converted"
