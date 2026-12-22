package com.transcoder.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlanBuilderTest {
    private fun video(i: Int, codec: String = "h264", pixFmt: String? = "yuv420p", pic: Boolean = false) =
        StreamInfo(i, StreamType.VIDEO, codec, pixFmt, pic)
    private fun audio(i: Int, codec: String = "aac") = StreamInfo(i, StreamType.AUDIO, codec)
    private fun sub(i: Int, codec: String) = StreamInfo(i, StreamType.SUBTITLE, codec)
    private fun plan(format: OutputFormat, vararg streams: StreamInfo, playAnywhere: Boolean = false) =
        buildPlan("in", "out", ProbeResult(1000, streams.toList()), format, playAnywhere)

    private fun ConversionPlan.has(expected: String) =
        assertTrue(" $expected " in " ${args.joinToString(" ")} ", "missing '$expected' in $args")

    private fun ConversionPlan.exactly(expected: String) = assertEquals(expected, args.joinToString(" "))

    @Test fun tsToMp4() {
        val dvb = sub(3, "dvb_subtitle")
        val p = plan(OutputFormat.MP4, video(0), audio(1, "mp2"), audio(2, "mp2"), dvb)
        p.exactly(
            "-y -i in -map 0:0 -map 0:1 -map 0:2 -c:v:0 copy -c:a:0 aac -b:a:0 192k " +
                "-c:a:1 aac -b:a:1 192k -movflags +faststart out",
        )
        assertEquals(listOf(dvb), p.dropped)
        assertTrue(p.reencodes)
    }

    @Test fun h264AacToMp4IsPureCopy() {
        val p = plan(OutputFormat.MP4, video(0), audio(1))
        p.has("-c:v:0 copy -c:a:0 copy")
        assertFalse(p.reencodes)
    }

    @Test fun tenBitIsReencodedToPlayAnywhere() {
        plan(OutputFormat.MP4, video(0, pixFmt = "yuv420p10le"), playAnywhere = true)
            .has("-c:v:0 libx264 -crf:v:0 23 -preset:v:0 veryfast -pix_fmt:v:0 yuv420p")
    }

    @Test fun hevcIsReencodedToPlayAnywhere() {
        plan(OutputFormat.MP4, video(0, "hevc"), playAnywhere = true).has("-c:v:0 libx264")
    }

    @Test fun mkvCopiesEverything() {
        val p = plan(OutputFormat.MKV, video(0, "hevc", "yuv420p10le"), audio(1, "dts"), sub(2, "hdmv_pgs_subtitle"))
        p.exactly("-y -i in -map 0:0 -map 0:1 -map 0:2 -c:v:0 copy -c:a:0 copy -c:s:0 copy out")
        assertEquals(emptyList<StreamInfo>(), p.dropped)
        assertFalse(p.reencodes)
    }

    @Test fun movTextToMkvBecomesSubrip() {
        val p = plan(OutputFormat.MKV, video(0), sub(1, "mov_text"), sub(2, "ass"))
        p.has("-c:s:0 subrip -c:s:1 copy")
        assertTrue(p.reencodes)
    }

    @Test fun mp3IsReencodedToAacInMp4Family() {
        for (f in listOf(OutputFormat.MP4, OutputFormat.MOV, OutputFormat.THREE_GP)) {
            plan(f, video(0), audio(1, "mp3")).has("-c:a:0 aac -b:a:0 192k")
        }
    }

    @Test fun x264EncodesForceEvenDimensions() {
        for (f in listOf(OutputFormat.MP4, OutputFormat.FLV, OutputFormat.TS)) {
            plan(f, video(0, "vp9"), playAnywhere = true).has("-filter:v:0 scale=trunc(iw/2)*2:trunc(ih/2)*2")
        }
    }

    @Test fun opusEncodesNormaliseChannelLayout() {
        val filter = "-filter:a:0 aformat=channel_layouts=7.1|5.1|stereo|mono"
        plan(OutputFormat.OPUS, audio(0, "ac3")).has(filter)
        plan(OutputFormat.WEBM, video(0), audio(1, "ac3")).has(filter)
    }

    @Test fun mkvDropsSubtitlesItCannotHold() {
        val teletext = sub(1, "dvb_teletext")
        val captions = sub(2, "eia_608")
        val p = plan(OutputFormat.MKV, video(0), teletext, captions, sub(3, "dvb_subtitle"))
        p.exactly("-y -i in -map 0:0 -map 0:3 -c:v:0 copy -c:s:0 copy out")
        assertEquals(listOf(teletext, captions), p.dropped)
    }

    @Test fun tsKeepsDvbSubtitles() {
        plan(OutputFormat.TS, video(0), sub(1, "dvb_subtitle")).has("-map 0:1 -c:v:0 copy -c:s:0 copy")
    }

    @Test fun webmConvertsSubripToWebvtt() {
        plan(OutputFormat.WEBM, video(0, "vp9"), sub(1, "subrip")).has("-c:s:0 webvtt")
    }

    @Test fun unknownCodecIsNeverCopied() {
        val s = sub(2, "")
        val p = plan(OutputFormat.MKV, video(0, ""), audio(1, ""), s)
        p.has("-c:v:0 libx264")
        p.has("-c:a:0 aac")
        assertEquals(listOf(s), p.dropped)
    }

    @Test fun missingStreamsThrow() {
        assertThrows(NoVideoStream::class.java) { plan(OutputFormat.MP4, audio(0, "mp3")) }
        assertThrows(NoVideoStream::class.java) { plan(OutputFormat.MP4, audio(0, "mp3"), video(1, "mjpeg", pic = true)) }
        assertThrows(NoAudioStream::class.java) { plan(OutputFormat.MP3, video(0)) }
    }

    @Test fun videoToMp3TakesFirstAudioOnly() {
        val p = plan(OutputFormat.MP3, video(0), audio(1), audio(2), sub(3, "subrip"))
        p.exactly("-y -i in -map 0:1 -vn -c:a:0 libmp3lame -q:a:0 2 out")
        assertEquals(emptyList<StreamInfo>(), p.dropped)
    }

    @Test fun flacToFlacCopies() {
        val p = plan(OutputFormat.FLAC, audio(0, "flac"))
        p.has("-c:a:0 copy")
        assertFalse(p.reencodes)
    }

    @Test fun gif() {
        val s = sub(3, "subrip")
        val p = plan(OutputFormat.GIF, video(0, "mjpeg", pic = true), video(1), audio(2), s)
        assertEquals(
            listOf("-y -i in -map 0:v:1 -vf fps=12,scale=480:-1:flags=lanczos,palettegen -frames:v 1 -update 1 out.palette.png"),
            p.prePasses.map { it.joinToString(" ") },
        )
        p.exactly(
            "-y -i in -i out.palette.png -filter_complex [0:v:1]fps=12,scale=480:-1:flags=lanczos[x];" +
                "[x][1:v]paletteuse -an out",
        )
        assertTrue(p.reencodes)
        assertEquals(listOf(s), p.dropped)
    }

    @Test fun subripToMp4BecomesMovText() {
        val p = plan(OutputFormat.MP4, video(0), sub(1, "subrip"))
        p.has("-c:s:0 mov_text")
        assertTrue(p.reencodes)
    }

    @Test fun movTextStaysCopiedInMp4() {
        assertFalse(plan(OutputFormat.MP4, video(0), sub(1, "mov_text")).reencodes)
    }

    @Test fun perTrackOptionsForWebmAndAvi() {
        plan(OutputFormat.WEBM, video(0), audio(1, "opus"), audio(2))
            .has("-c:v:0 libvpx-vp9 -crf:v:0 32 -b:v:0 0 -row-mt:v:0 1 -c:a:0 copy -c:a:1 libopus -b:a:1 128k")
        plan(OutputFormat.AVI, video(0, "hevc"), audio(1)).has("-c:v:0 mpeg4 -q:v:0 3 -c:a:0 libmp3lame -q:a:0 2")
    }

    @Test fun hiResAudioKeeps24BitInWavAndAiff() {
        for ((format, codec) in listOf(OutputFormat.WAV to "pcm_s24le", OutputFormat.AIFF to "pcm_s24be")) {
            plan(format, audio(0, "flac").copy(bitsPerSample = 24)).has("-c:a:0 $codec")
            plan(format, audio(0, codec).copy(bitsPerSample = 24)).has("-c:a:0 copy")
        }
        plan(OutputFormat.WAV, audio(0, "flac").copy(bitsPerSample = 16)).has("-c:a:0 pcm_s16le")
        plan(OutputFormat.AIFF, audio(0, "flac")).has("-c:a:0 pcm_s16be")
    }

    @Test fun flvTakesFirstAudioOnly() {
        plan(OutputFormat.FLV, video(0), audio(1), audio(2)).exactly("-y -i in -map 0:0 -map 0:1 -c:v:0 copy -c:a:0 copy out")
    }

    @Test fun av1ToMp4IsCopiedByDefault() {
        val p = plan(OutputFormat.MP4, video(0, "av1"), audio(1, "mp2"))
        p.has("-c:v:0 copy -c:a:0 aac")
        plan(OutputFormat.MP4, video(0, "av1"), playAnywhere = true).has("-c:v:0 libx264")
    }

    @Test fun copiedHevcIsTaggedForApplePlayers() {
        for (f in listOf(OutputFormat.MP4, OutputFormat.MOV)) {
            plan(f, video(0), video(1, "hevc")).has("-c:v:0 copy -c:v:1 copy -tag:v:1 hvc1")
        }
        plan(OutputFormat.MP4, video(0, "hevc")).has("-c:v:0 copy -tag:v:0 hvc1")
        assertFalse("-tag:v:0" in plan(OutputFormat.MKV, video(0, "hevc")).args)
    }

    @Test fun tenBitH264IsCopiedByDefault() {
        plan(OutputFormat.MP4, video(0, pixFmt = "yuv420p10le")).has("-c:v:0 copy")
    }

    // FFmpeg's MOV muxer refuses AV1 and VP9, so copying them would fail.
    @Test fun movNeverCopiesAv1OrVp9() {
        for (codec in listOf("av1", "vp9")) plan(OutputFormat.MOV, video(0, codec)).has("-c:v:0 libx264")
    }

    @Test fun threeGpStaysStrict() {
        for (playAnywhere in listOf(false, true)) {
            for (codec in listOf("av1", "hevc")) {
                plan(OutputFormat.THREE_GP, video(0, codec), playAnywhere = playAnywhere).has("-c:v:0 libx264")
            }
        }
    }

    @Test fun speedChoiceOnlyWhereThePlansDiffer() {
        fun choice(format: OutputFormat, codec: String) =
            hasSpeedChoice(ProbeResult(1000, listOf(video(0, codec), audio(1))), format)
        for (codec in listOf("av1", "hevc", "vp9")) assertTrue(choice(OutputFormat.MP4, codec), codec)
        assertTrue(choice(OutputFormat.MOV, "hevc"))
        assertFalse(choice(OutputFormat.MOV, "av1"))
        assertFalse(choice(OutputFormat.MP4, "h264"))
        assertFalse(choice(OutputFormat.MKV, "av1"))
        for (f in OutputFormat.entries.filter { it.mode == Mode.AUDIO }) assertFalse(choice(f, "av1"), f.name)
        // No video to convert: buildPlan throws.
        assertFalse(hasSpeedChoice(ProbeResult(1000, listOf(audio(0))), OutputFormat.MP4))
    }
}
