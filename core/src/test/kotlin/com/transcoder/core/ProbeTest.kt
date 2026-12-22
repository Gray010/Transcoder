package com.transcoder.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class ProbeTest {
    @Test
    fun `ts with h264, two mp2 tracks, dvb_subtitle`() {
        val result = parseProbe(
            """
            {"streams":[
              {"index":0,"codec_type":"video","codec_name":"h264","pix_fmt":"yuv420p","disposition":{"attached_pic":0}},
              {"index":1,"codec_type":"audio","codec_name":"mp2"},
              {"index":2,"codec_type":"audio","codec_name":"mp2"},
              {"index":3,"codec_type":"subtitle","codec_name":"dvb_subtitle"}
            ],"format":{"duration":"2460.500000"}}
            """,
        )
        assertEquals(2_460_500L, result.durationMs)
        assertEquals(
            listOf(
                StreamInfo(0, StreamType.VIDEO, "h264", "yuv420p"),
                StreamInfo(1, StreamType.AUDIO, "mp2"),
                StreamInfo(2, StreamType.AUDIO, "mp2"),
                StreamInfo(3, StreamType.SUBTITLE, "dvb_subtitle"),
            ),
            result.streams,
        )
    }

    @Test
    fun `cover art is flagged, attachment and codec-less data map to DATA`() {
        val streams = parseProbe(
            """
            {"streams":[
              {"index":0,"codec_type":"video","codec_name":"mjpeg","disposition":{"attached_pic":1}},
              {"index":1,"codec_type":"attachment","codec_name":"ttf"},
              {"index":2,"codec_type":"data"}
            ]}
            """,
        ).streams
        assertEquals(
            listOf(
                StreamInfo(0, StreamType.VIDEO, "mjpeg", attachedPic = true),
                StreamInfo(1, StreamType.DATA, "ttf"),
                StreamInfo(2, StreamType.DATA, ""),
            ),
            streams,
        )
    }

    @Test
    fun `missing or NA duration is null`() {
        val stream = """"streams":[{"index":0,"codec_type":"audio","codec_name":"mp3"}]"""
        assertNull(parseProbe("{$stream}").durationMs)
        assertNull(parseProbe("""{$stream,"format":{}}""").durationMs)
        assertNull(parseProbe("""{$stream,"format":{"duration":"N/A"}}""").durationMs)
    }

    @Test
    fun `no streams fails`() {
        assertThrows(ProbeFailed::class.java) { parseProbe("{}") }
        assertThrows(ProbeFailed::class.java) { parseProbe("""{"streams":[]}""") }
    }

    @Test
    fun `invalid or malformed JSON fails`() {
        for (bad in listOf("", "not json", "{\"streams\":", "[]", """{"streams":{}}""", """{"streams":[{}]}""")) {
            assertThrows(ProbeFailed::class.java, { parseProbe(bad) }, bad)
        }
    }

    @Test
    fun `bits per sample comes from bits_per_raw_sample, else sample_fmt`() {
        fun bits(fields: String) =
            parseProbe("""{"streams":[{"index":0,"codec_type":"audio"$fields}]}""").streams[0].bitsPerSample
        assertEquals(24, bits(""","bits_per_raw_sample":"24","sample_fmt":"s32""""))
        assertEquals(20, bits(""","bits_per_raw_sample":20"""))
        assertEquals(16, bits(""","bits_per_raw_sample":"0","sample_fmt":"s16p""""))
        for (fmt in listOf("s32", "s32p", "flt", "fltp", "dbl", "dblp")) assertEquals(24, bits(""","sample_fmt":"$fmt""""))
        assertEquals(16, bits(""","sample_fmt":"s16""""))
        assertNull(bits(""","sample_fmt":"u8""""))
        assertNull(bits(""))
    }
}
