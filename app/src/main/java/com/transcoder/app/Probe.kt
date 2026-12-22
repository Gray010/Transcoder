package com.transcoder.app

import android.content.Context
import android.net.Uri
import com.antonkarpenko.ffmpegkit.FFmpegKitConfig
import com.antonkarpenko.ffmpegkit.FFprobeKit
import com.transcoder.core.ProbeFailed
import com.transcoder.core.ProbeResult
import com.transcoder.core.parseProbe

/** A saf: URL FFmpeg can read. It is forgotten once closed, so every run needs a new one. */
internal fun openSource(ctx: Context, uri: Uri): String = try {
    FFmpegKitConfig.getSafParameterForRead(ctx, uri)
} catch (e: Exception) {
    throw ProbeFailed(e.message ?: e.javaClass.simpleName)
}

/** Blocks. Throws [ProbeFailed] if the file cannot be read. */
internal fun probeSource(ctx: Context, uri: Uri): ProbeResult = parseProbe(
    FFprobeKit.executeWithArguments(
        arrayOf("-v", "quiet", "-print_format", "json", "-show_streams", "-show_format", openSource(ctx, uri)),
    ).output,
)
