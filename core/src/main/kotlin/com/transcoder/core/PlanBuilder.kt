package com.transcoder.core

/**
 * [args] excludes the binary name; [prePasses] run before it, in order.
 * [dropped] lists only the subtitles left out of a video output.
 */
data class ConversionPlan(
    val args: List<String>,
    val dropped: List<StreamInfo>,
    val reencodes: Boolean,
    val prePasses: List<List<String>> = emptyList(),
)

class NoVideoStream : Exception()

class NoAudioStream : Exception()

/** [playAnywhere] makes MP4 and MOV re-encode video that older devices may not play. */
fun buildPlan(
    input: String,
    output: String,
    probe: ProbeResult,
    format: OutputFormat,
    playAnywhere: Boolean = false,
): ConversionPlan {
    // Cover art is stored as a video stream but is not video.
    val videos = probe.streams.filter { it.type == StreamType.VIDEO && !it.attachedPic }
    val audios = probe.streams.filter { it.type == StreamType.AUDIO }
    val subtitles = probe.streams.filter { it.type == StreamType.SUBTITLE }
    if (format.mode == Mode.VIDEO && videos.isEmpty()) throw NoVideoStream()
    if (format.mode == Mode.AUDIO && audios.isEmpty()) throw NoAudioStream()

    val rule = format.rule(playAnywhere)
        ?: return gifPlan(input, output, probe.streams.filter { it.type == StreamType.VIDEO }.indexOf(videos[0]), subtitles)

    val maps = mutableListOf<String>()
    val codecs = mutableListOf<String>()
    val dropped = mutableListOf<StreamInfo>()
    var reencodes = false

    fun add(stream: StreamInfo, type: String, n: Int, encoder: Encoder?) {
        maps += listOf("-map", "0:${stream.index}")
        codecs += listOf("-c:$type:$n", encoder?.codec ?: "copy")
        encoder?.options?.forEach { (name, value) -> codecs += listOf("-$name:$type:$n", value) }
        if (encoder != null) reencodes = true
        // Apple players open copied HEVC only under this tag.
        val apple = format == OutputFormat.MP4 || format == OutputFormat.MOV
        if (apple && encoder == null && stream.codec == "hevc") codecs += listOf("-tag:$type:$n", "hvc1")
    }

    fun addTracks(streams: List<StreamInfo>, type: String, track: TrackRule) =
        streams.forEachIndexed { n, s ->
            val encoder = track.hiRes?.takeIf { (s.bitsPerSample ?: 0) > 16 } ?: track.encoder
            add(s, type, n, encoder.takeUnless { track.canCopy(s) })
        }

    if (format.mode == Mode.VIDEO) {
        addTracks(videos, "v", rule.video!!)
        // FLV holds a single audio track.
        addTracks(if (format == OutputFormat.FLV) audios.take(1) else audios, "a", rule.audio)
        var n = 0
        for (s in subtitles) {
            val subs = rule.subtitles
            when {
                s.codec in subs.drop -> dropped += s
                s.codec in subs.convert && s.codec != subs.target -> add(s, "s", n++, Encoder(subs.target))
                s.codec.isNotEmpty() && (subs.copy == null || s.codec in subs.copy) -> add(s, "s", n++, null)
                else -> dropped += s
            }
        }
    } else {
        codecs += "-vn"
        addTracks(audios.take(1), "a", rule.audio)
    }

    val args = listOf("-y", "-i", input) + maps + codecs + rule.muxerArgs + output
    return ConversionPlan(args, dropped, reencodes)
}

/** Whether "play anywhere" changes anything for this file and format. */
fun hasSpeedChoice(probe: ProbeResult, format: OutputFormat): Boolean = runCatching {
    fun args(playAnywhere: Boolean) = buildPlan("in", "out", probe, format, playAnywhere).args
    args(false) != args(true)
}.getOrDefault(false)

/**
 * Two passes, because doing both in one graph buffers every frame in memory.
 * [videoNumber] is the chosen stream's position among all video streams, cover art included.
 */
private fun gifPlan(input: String, output: String, videoNumber: Int, subtitles: List<StreamInfo>): ConversionPlan {
    val palette = "$output.palette.png"
    val scale = "fps=12,scale=480:-1:flags=lanczos"
    val prePass = listOf(
        "-y", "-i", input, "-map", "0:v:$videoNumber", "-vf", "$scale,palettegen",
        "-frames:v", "1", "-update", "1", palette,
    )
    val filter = "[0:v:$videoNumber]$scale[x];[x][1:v]paletteuse"
    val args = listOf("-y", "-i", input, "-i", palette, "-filter_complex", filter, "-an", output)
    return ConversionPlan(args, subtitles, true, listOf(prePass))
}
