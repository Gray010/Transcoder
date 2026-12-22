package com.transcoder.app

import android.app.Application
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.transcoder.core.Mode
import com.transcoder.core.OutputFormat
import com.transcoder.core.ProbeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A chosen file that has not been converted yet. */
data class Picked(
    val uri: Uri,
    val name: String?,
    val sizeBytes: Long?,
    val durationMs: Long?,
    /** Null if FFmpeg could not read it; converting reports why. */
    val probe: ProbeResult? = null,
    val playAnywhere: Boolean = false,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    var mode by mutableStateOf(Mode.VIDEO)
    var picked by mutableStateOf(emptyList<Picked>())
        private set
    private var videoFormat by mutableStateOf(OutputFormat.MP4)
    private var audioFormat by mutableStateOf(OutputFormat.MP3)
    private var pickRequest = 0

    var format: OutputFormat
        get() = if (mode == Mode.VIDEO) videoFormat else audioFormat
        set(value) {
            if (value.mode == Mode.VIDEO) videoFormat = value else audioFormat = value
        }

    fun pick(uris: List<Uri>) {
        // An empty list means the picker was dismissed; keep the earlier choice.
        if (uris.isEmpty()) return
        val request = ++pickRequest
        // Nothing to convert until the new choice is read.
        picked = emptyList()
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                uris.map {
                    val (name, size) = queryNameSize(getApplication(), it)
                    val probe = runCatching { probeSource(getApplication(), it) }.getOrNull()
                    Picked(it, name, size, readDurationMs(getApplication(), it), probe)
                }
            }
            // A slow earlier query must not replace a newer choice.
            if (request == pickRequest) picked = found
        }
    }

    fun setPlayAnywhere(index: Int, value: Boolean) {
        picked = picked.mapIndexed { i, file -> if (i == index) file.copy(playAnywhere = value) else file }
    }

    fun convert() {
        val items = picked.map { Triple(it.uri, format, it.playAnywhere) }
        JobQueue.enqueue(getApplication(), items, picked.map { it.name to it.sizeBytes })
        picked = emptyList()
    }
}

/** Blocks. Null if Android cannot read the file (many .ts files, for one). */
private fun readDurationMs(ctx: Context, uri: Uri): Long? = runCatching {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(ctx, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong()
    } finally {
        retriever.release()
    }
}.getOrNull()
