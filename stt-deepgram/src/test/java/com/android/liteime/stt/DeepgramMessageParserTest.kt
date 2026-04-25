package com.android.liteime.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepgramMessageParserTest {
    @Test
    fun parsesPartialTranscript() {
        val parsed = DeepgramMessageParser.parse(
            """
            {"channel":{"alternatives":[{"transcript":"hello world"}]},"is_final":false}
            """.trimIndent(),
        )

        requireNotNull(parsed)
        assertEquals("hello world", parsed.transcript)
        assertFalse(parsed.isFinal)
    }

    @Test
    fun parsesFinalTranscript() {
        val parsed = DeepgramMessageParser.parse(
            """
            {"channel":{"alternatives":[{"transcript":"hello world"}]},"speech_final":true}
            """.trimIndent(),
        )

        requireNotNull(parsed)
        assertTrue(parsed.isFinal)
    }

    @Test
    fun returnsNullForMalformedPayload() {
        assertNull(DeepgramMessageParser.parse("not-json"))
    }
}
