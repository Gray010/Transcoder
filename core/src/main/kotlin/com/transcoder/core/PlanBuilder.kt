package com.transcoder.core

/** [args] excludes the binary name. [dropped] lists only the subtitles left out of a video output. */
data class ConversionPlan(val args: List<String>, val dropped: List<StreamInfo>, val reencodes: Boolean)

class NoVideoStream : Exception()

class NoAudioStream : Exception()

fun buildPlan(input: String, output: String, probe: ProbeResult, format: OutputFormat): ConversionPlan {
    // Cover art is stored as a video stream but is not video.
    val videos = probe.streams.filter { it.type == StreamType.VIDEO && !it.attachedPic }
    val audios = probe.streams.filter { it.type == StreamType.AUDIO }
    val subtitles = probe.streams.filter { it.type == StreamType.SUBTITLE }
    if (format.mode == Mode.VIDEO && videos.isEmpty()) throw NoVideoStream()
    if (format.mode == Mode.AUDIO && audios.isEmpty()) throw NoAudioStream()

    val rule = format.rule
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
    }

    fun addTracks(streams: List<StreamInfo>, type: String, track: TrackRule) =
        streams.forEachIndexed { n, s -> add(s, type, n, track.encoder.takeUnless { track.canCopy(s) }) }

    if (format.mode == Mode.VIDEO) {
        addTracks(videos, "v", rule.video!!)
        addTracks(audios, "a", rule.audio)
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

/** [videoNumber] is the chosen stream's position among all video streams, cover art included. */
private fun gifPlan(input: String, output: String, videoNumber: Int, subtitles: List<StreamInfo>): ConversionPlan {
    val filter = "[0:v:$videoNumber]fps=12,scale=480:-1:flags=lanczos,split[a][b];[a]palettegen[p];[b][p]paletteuse"
    return ConversionPlan(listOf("-y", "-i", input, "-filter_complex", filter, "-an", output), subtitles, true)
}
