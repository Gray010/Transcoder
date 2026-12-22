package com.transcoder.app

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.transcoder.core.Mode
import com.transcoder.core.OutputFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A chosen file that has not been converted yet. */
data class Picked(val uri: Uri, val name: String, val sizeBytes: Long?)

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
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                uris.map {
                    val (name, size) = queryNameSize(getApplication(), it)
                    Picked(it, name ?: it.lastPathSegment.orEmpty(), size)
                }
            }
            // A slow earlier query must not replace a newer choice.
            if (request == pickRequest) picked = found
        }
    }

    fun convert() {
        JobQueue.enqueue(getApplication(), picked.map { it.uri to format })
        picked = emptyList()
    }
}
