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
    val playAnywhere: Boolean = false,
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

    /** Each item is a source, its format and its "play anywhere" choice. [known] is each item's name and size where the caller already has them, in the same order. */
    fun enqueue(ctx: Context, items: List<Triple<Uri, OutputFormat, Boolean>>, known: List<Pair<String?, Long?>> = emptyList()) {
        if (items.isEmpty()) return
        val added = items.mapIndexed { i, (uri, format, playAnywhere) ->
            val (name, size) = known.getOrNull(i) ?: (null to null)
            Job(nextId.incrementAndGet(), uri, name ?: FALLBACK_NAME, size, null, format, JobState.Queued, playAnywhere)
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
        CoroutineScope(Dispatchers.IO).launch { added.filter { it.name == FALLBACK_NAME }.forEach { describe(app, it.id, it.source) } }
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
        val (name, size) = queryNameSize(ctx, uri)
        val found = name ?: _jobs.value.firstOrNull { it.id == id }?.name ?: FALLBACK_NAME
        _jobs.update { list ->
            list.map { if (it.id == id) it.copy(name = found, sizeBytes = size ?: it.sizeBytes) else it }
        }
        return found
    }
}

/** Blocks. Either part is null if the provider does not say; probing reports an unreadable file. */
internal fun queryNameSize(ctx: Context, uri: Uri): Pair<String?, Long?> = runCatching {
    val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    ctx.contentResolver.query(uri, columns, null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) to (if (it.isNull(1)) null else it.getLong(1)) else null
    }
}.getOrNull() ?: (null to null)

private const val FALLBACK_NAME = "converted"
