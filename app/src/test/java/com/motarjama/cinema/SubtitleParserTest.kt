package com.motarjama.cinema

import com.motarjama.cinema.browser.SubtitleParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleParserTest {

    @Test
    fun parsesVttCuesAccurately() {
        val vtt = """
            WEBVTT

            00:00:01.000 --> 00:00:03.500
            <i>Hello</i> world!

            00:00:04.000 --> 00:00:06.250
            Line one
            Line two
        """.trimIndent()

        val cues = SubtitleParser.parseAuto(vtt)
        assertEquals(2, cues.size)
        assertEquals(1000L, cues[0].startMs)
        assertEquals(3500L, cues[0].endMs)
        assertEquals("Hello world!", cues[0].text)
        assertEquals("Line one\nLine two", cues[1].text)
    }

    @Test
    fun parsesSrtCuesAccurately() {
        val srt = """
            1
            00:01:02,100 --> 00:01:05,400
            Welcome back.
        """.trimIndent()

        val cues = SubtitleParser.parseAuto(srt)
        assertEquals(1, cues.size)
        assertEquals(62_100L, cues[0].startMs)
        assertEquals(65_400L, cues[0].endMs)
        assertEquals("Welcome back.", cues[0].text)
    }

    @Test
    fun parsesYouTubeJson3() {
        val json = """
            {
              "events": [
                {
                  "tStartMs": 1500,
                  "dDurationMs": 2000,
                  "segs": [{"utf8": "Hello "}, {"utf8": "there"}]
                }
              ]
            }
        """.trimIndent()

        val cues = SubtitleParser.parseAuto(json)
        assertEquals(1, cues.size)
        assertEquals(1500L, cues[0].startMs)
        assertEquals(3500L, cues[0].endMs)
        assertEquals("Hello there", cues[0].text)
    }

    @Test
    fun parsesGeminiTimedJsonWithOffset() {
        val raw = """
            ```json
            [{"start": 0.5, "end": 2.5, "text": "مرحباً بكم"}]
            ```
        """.trimIndent()

        val cues = SubtitleParser.parseGeminiTimedJson(raw, offsetMs = 45_000L)
        assertEquals(1, cues.size)
        assertEquals(45_500L, cues[0].startMs)
        assertEquals(47_500L, cues[0].endMs)
        assertEquals("مرحباً بكم", cues[0].text)
    }

    @Test
    fun formatsTimeMsProperly() {
        assertEquals("00:00", SubtitleParser.formatTimeMs(0L))
        assertEquals("01:05", SubtitleParser.formatTimeMs(65_000L))
        assertEquals("1:02:03", SubtitleParser.formatTimeMs(3_723_000L))
        assertTrue(SubtitleParser.parseAuto("").isEmpty())
    }
}
