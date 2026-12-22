package com.transcoder.core

enum class Mode { VIDEO, AUDIO }

enum class OutputCollection { MOVIES, MUSIC, PICTURES }

enum class OutputFormat(val ext: String, val mime: String, val mode: Mode, val collection: OutputCollection) {
    MP4("mp4", "video/mp4", Mode.VIDEO, OutputCollection.MOVIES),
    MKV("mkv", "video/x-matroska", Mode.VIDEO, OutputCollection.MOVIES),
    MOV("mov", "video/quicktime", Mode.VIDEO, OutputCollection.MOVIES),
    WEBM("webm", "video/webm", Mode.VIDEO, OutputCollection.MOVIES),
    AVI("avi", "video/x-msvideo", Mode.VIDEO, OutputCollection.MOVIES),
    TS("ts", "video/mp2t", Mode.VIDEO, OutputCollection.MOVIES),
    FLV("flv", "video/x-flv", Mode.VIDEO, OutputCollection.MOVIES),
    THREE_GP("3gp", "video/3gpp", Mode.VIDEO, OutputCollection.MOVIES),
    GIF("gif", "image/gif", Mode.VIDEO, OutputCollection.PICTURES),
    MP3("mp3", "audio/mpeg", Mode.AUDIO, OutputCollection.MUSIC),
    M4A_AAC("m4a", "audio/mp4", Mode.AUDIO, OutputCollection.MUSIC),
    FLAC("flac", "audio/flac", Mode.AUDIO, OutputCollection.MUSIC),
    WAV("wav", "audio/x-wav", Mode.AUDIO, OutputCollection.MUSIC),
    OGG("ogg", "audio/ogg", Mode.AUDIO, OutputCollection.MUSIC),
    OPUS("opus", "audio/ogg", Mode.AUDIO, OutputCollection.MUSIC),
    M4A_ALAC("m4a", "audio/mp4", Mode.AUDIO, OutputCollection.MUSIC),
    AIFF("aiff", "audio/x-aiff", Mode.AUDIO, OutputCollection.MUSIC),
}

/** Options are named without the stream specifier; the plan builder appends `:v:N` / `:a:N`. */
internal data class Encoder(val codec: String, val options: List<Pair<String, String>> = emptyList()) {
    constructor(codec: String, vararg options: Pair<String, String>) : this(codec, options.toList())
}

/**
 * [copy] null means any identified codec; [pixFmts] null means any pixel format.
 * [hiRes] replaces [encoder] for sources above 16 bits per sample.
 */
internal data class TrackRule(
    val copy: Set<String>?,
    val encoder: Encoder,
    val pixFmts: Set<String?>? = null,
    val hiRes: Encoder? = null,
) {
    fun canCopy(s: StreamInfo) =
        s.codec.isNotEmpty() && (copy == null || s.codec in copy) && (pixFmts == null || s.pixFmt in pixFmts)
}

/** A subtitle codec in [copy] is kept as is, one in [convert] becomes [target] (checked first), the rest are dropped. */
internal data class SubtitleRule(
    val copy: Set<String>? = emptySet(),
    val convert: Set<String> = emptySet(),
    val target: String = "",
    val drop: Set<String> = emptySet(),
)

internal data class FormatRule(
    val audio: TrackRule,
    val video: TrackRule? = null,
    val subtitles: SubtitleRule = SubtitleRule(),
    val muxerArgs: List<String> = emptyList(),
)

// libx264 with yuv420p rejects odd frame sizes.
private val x264 = Encoder(
    "libx264", "crf" to "23", "preset" to "veryfast", "pix_fmt" to "yuv420p",
    "filter" to "scale=trunc(iw/2)*2:trunc(ih/2)*2",
)
private val aac = Encoder("aac", "b" to "192k")
// libopus rejects layouts such as 5.1(side).
private val opus = Encoder("libopus", "b" to "128k", "filter" to "aformat=channel_layouts=7.1|5.1|stereo|mono")
private val mp3 = Encoder("libmp3lame", "q" to "2")
private val textSubtitles = setOf("subrip", "ass", "mov_text", "webvtt")

private val mp4Family = FormatRule(
    video = TrackRule(setOf("h264"), x264, pixFmts = setOf("yuv420p", "yuvj420p", null)),
    audio = TrackRule(setOf("aac"), aac),
    subtitles = SubtitleRule(setOf("mov_text"), textSubtitles, "mov_text"),
    muxerArgs = listOf("-movflags", "+faststart"),
)

// Fast: keeps modern video as is. FFmpeg's MOV muxer refuses AV1 and VP9.
private fun TrackRule.fast(vararg codecs: String) = copy(copy = codecs.toSet(), pixFmts = null)
private val mp4Fast = mp4Family.copy(video = mp4Family.video!!.fast("h264", "hevc", "av1", "vp9"))
private val movFast = mp4Family.copy(video = mp4Family.video!!.fast("h264", "hevc"))

private fun audioOnly(codec: String, encoder: Encoder) = FormatRule(audio = TrackRule(setOf(codec), encoder))

private fun pcm(codec: String, hiResCodec: String) =
    FormatRule(audio = TrackRule(setOf(codec, hiResCodec), Encoder(codec), hiRes = Encoder(hiResCodec)))

/** Null for GIF, which is a filter graph rather than per-stream copy/encode. */
internal fun OutputFormat.rule(playAnywhere: Boolean): FormatRule? =
    when (this) {
        OutputFormat.MP4 -> if (playAnywhere) mp4Family else mp4Fast
        OutputFormat.MOV -> if (playAnywhere) mp4Family else movFast
        OutputFormat.THREE_GP -> mp4Family
        // Encoders here only apply to streams ffprobe could not identify.
        OutputFormat.MKV -> FormatRule(
            video = TrackRule(null, x264),
            audio = TrackRule(null, aac),
            // Matroska cannot hold mov_text, teletext or closed captions.
            subtitles = SubtitleRule(
                copy = null,
                convert = setOf("mov_text"),
                target = "subrip",
                drop = setOf("dvb_teletext", "eia_608"),
            ),
        )
        OutputFormat.WEBM -> FormatRule(
            video = TrackRule(
                setOf("vp8", "vp9", "av1"),
                Encoder("libvpx-vp9", "crf" to "32", "b" to "0", "row-mt" to "1"),
            ),
            audio = TrackRule(setOf("opus", "vorbis"), opus),
            subtitles = SubtitleRule(setOf("webvtt"), textSubtitles, "webvtt"),
        )
        OutputFormat.AVI -> FormatRule(
            video = TrackRule(setOf("mpeg4", "h264", "mjpeg"), Encoder("mpeg4", "q" to "3")),
            audio = TrackRule(setOf("mp3", "ac3"), mp3),
        )
        OutputFormat.FLV -> FormatRule(
            video = TrackRule(setOf("h264"), x264),
            audio = TrackRule(setOf("aac", "mp3"), aac),
        )
        OutputFormat.TS -> FormatRule(
            video = TrackRule(setOf("h264", "hevc", "mpeg2video"), x264),
            audio = TrackRule(setOf("aac", "mp3", "mp2", "ac3"), aac),
            subtitles = SubtitleRule(setOf("dvb_subtitle", "dvb_teletext")),
        )
        OutputFormat.GIF -> null
        OutputFormat.MP3 -> audioOnly("mp3", mp3)
        OutputFormat.M4A_AAC -> audioOnly("aac", aac)
        OutputFormat.FLAC -> audioOnly("flac", Encoder("flac"))
        OutputFormat.WAV -> pcm("pcm_s16le", "pcm_s24le")
        OutputFormat.OGG -> audioOnly("vorbis", Encoder("libvorbis", "q" to "6"))
        OutputFormat.OPUS -> audioOnly("opus", opus)
        OutputFormat.M4A_ALAC -> audioOnly("alac", Encoder("alac"))
        OutputFormat.AIFF -> pcm("pcm_s16be", "pcm_s24be")
    }
