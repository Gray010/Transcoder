package com.transcoder.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToLong

enum class StreamType { VIDEO, AUDIO, SUBTITLE, DATA }

data class StreamInfo(
    val index: Int,
    val type: StreamType,
    val codec: String,
    val pixFmt: String? = null,
    val attachedPic: Boolean = false,
    val bitsPerSample: Int? = null,
)

data class ProbeResult(val durationMs: Long?, val streams: List<StreamInfo>)

class ProbeFailed(msg: String) : Exception(msg)

/** Parses `ffprobe -v quiet -print_format json -show_streams -show_format`. */
fun parseProbe(json: String): ProbeResult {
    val result = try {
        val root = Json.parseToJsonElement(json).jsonObject
        val streams = root["streams"]?.jsonArray.orEmpty().map { parseStream(it.jsonObject) }
        val seconds = root["format"]?.jsonObject?.string("duration")?.toDoubleOrNull()
        ProbeResult(seconds?.let { (it * 1000).roundToLong() }, streams)
    } catch (e: IllegalArgumentException) {
        // Covers bad JSON (SerializationException), wrong element types and bad numbers.
        throw ProbeFailed("Unreadable ffprobe output: ${e.message}")
    }
    if (result.streams.isEmpty()) throw ProbeFailed("No streams found")
    return result
}

private fun parseStream(stream: JsonObject) = StreamInfo(
    index = requireNotNull(stream["index"]) { "stream without index" }.jsonPrimitive.int,
    type = when (stream.string("codec_type")) {
        "video" -> StreamType.VIDEO
        "audio" -> StreamType.AUDIO
        "subtitle" -> StreamType.SUBTITLE
        else -> StreamType.DATA
    },
    // ffprobe omits codec_name for streams it cannot identify.
    codec = stream.string("codec_name").orEmpty(),
    pixFmt = stream.string("pix_fmt"),
    attachedPic = stream["disposition"]?.jsonObject?.string("attached_pic") == "1",
    bitsPerSample = stream.string("bits_per_raw_sample")?.toIntOrNull()?.takeIf { it > 0 }
        ?: when (stream.string("sample_fmt")) {
            // Lossy decoders output float, so 24-bit keeps their precision too.
            "s32", "s32p", "flt", "fltp", "dbl", "dblp" -> 24
            "s16", "s16p" -> 16
            else -> null
        },
)

private fun JsonObject.string(key: String) = get(key)?.jsonPrimitive?.content
