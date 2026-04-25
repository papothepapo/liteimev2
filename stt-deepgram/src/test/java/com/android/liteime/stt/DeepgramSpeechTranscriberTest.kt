package com.android.liteime.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class DeepgramSpeechTranscriberTest {
    @Test
    fun mergesFinalTranscriptWithoutRepeatingPrefix() {
        assertEquals(
            "hello world",
            DeepgramSpeechTranscriber.mergeTranscript("hello", "hello world"),
        )
    }

    @Test
    fun mergesFinalTranscriptByAppendingDistinctSegments() {
        assertEquals(
            "hello world",
            DeepgramSpeechTranscriber.mergeTranscript("hello", "world"),
        )
    }

    @Test
    fun prefersFinalTranscriptWhenChoosingCommitText() {
        assertEquals(
            "hello final",
            DeepgramSpeechTranscriber.selectBestAvailableTranscript(
                finalTranscript = " hello final ",
                partialTranscript = "hello partial",
            ),
        )
    }

    @Test
    fun fallsBackToPartialTranscriptWhenNoFinalExists() {
        assertEquals(
            "hello partial",
            DeepgramSpeechTranscriber.selectBestAvailableTranscript(
                finalTranscript = " ",
                partialTranscript = " hello partial ",
            ),
        )
    }

    @Test
    fun buildsRealtimeUrlWithSupportedParameters() {
        val rawUrl = DeepgramSpeechTranscriber.buildRequestUrl(
            setOf("Alpha Beta", "Gamma", "Alpha Beta", " "),
        )
        val url = parseQueryParameters(rawUrl)

        assertEquals("150", url.getValue("endpointing").single())
        assertEquals("1000", url.getValue("utterance_end_ms").single())
        assertEquals("nova-3", url.getValue("model").single())
        assertEquals(listOf("alpha beta", "gamma"), url.getValue("keyterm"))
        assertTrue(rawUrl.contains("Alpha+Beta").not())
        assertTrue(rawUrl.contains("alpha%20beta"))
    }

    @Test
    fun capsKeytermsAtSmallStartupLimit() {
        val keyterms = (1..150).map { "term$it" }.toSet()

        val url = parseQueryParameters(DeepgramSpeechTranscriber.buildRequestUrl(keyterms))

        assertEquals(12, url.getValue("keyterm").size)
        assertTrue(url.getValue("keyterm").contains("term1"))
    }

    @Test
    fun omitsBlankAndTinyKeyterms() {
        val url = parseQueryParameters(DeepgramSpeechTranscriber.buildRequestUrl(setOf("ok", "go", "wifi")))

        assertEquals(listOf("wifi"), url.getValue("keyterm"))
    }

    @Test
    fun keepsRecorderBufferCloseToAudioRecordMinimum() {
        assertEquals(8192, DeepgramSpeechTranscriber.calculateRecorderBufferSize(2048))
        assertEquals(12000, DeepgramSpeechTranscriber.calculateRecorderBufferSize(12000))
    }

    private fun parseQueryParameters(url: String): Map<String, List<String>> =
        URI(url).rawQuery.orEmpty()
            .split("&")
            .filter { it.isNotBlank() }
            .map { entry ->
                val key = entry.substringBefore("=")
                val value = entry.substringAfter("=", "")
                decode(key) to decode(value)
            }
            .groupBy(keySelector = { it.first }, valueTransform = { it.second })

    private fun decode(value: String): String =
        URLDecoder.decode(value, StandardCharsets.UTF_8)
}
