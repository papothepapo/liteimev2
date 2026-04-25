package com.android.liteime.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepgramApiKeyParserTest {
    @Test
    fun extractsRawKeyFromSingleLineFile() {
        assertEquals(
            "dg_test_1234567890",
            DeepgramApiKeyParser.extractFromText("dg_test_1234567890"),
        )
    }

    @Test
    fun extractsKeyFromEnvFile() {
        assertEquals(
            "dg_test_1234567890",
            DeepgramApiKeyParser.extractFromText("""export DEEPGRAM_API_KEY="dg_test_1234567890""""),
        )
    }

    @Test
    fun extractsKeyFromJsonFile() {
        assertEquals(
            "dg_test_1234567890",
            DeepgramApiKeyParser.extractFromText(
                """
                {
                  "deepgram_api_key": "dg_test_1234567890"
                }
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun normalizesAuthorizationValue() {
        assertEquals(
            "dg_test_1234567890",
            DeepgramApiKeyParser.normalize("Authorization: Token dg_test_1234567890"),
        )
    }

    @Test
    fun rejectsStructuredTextWithoutAKey() {
        assertNull(
            DeepgramApiKeyParser.extractFromText(
                """
                {
                  "name": "liteime"
                }
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun detectsUnsafeHeaderValues() {
        assertTrue(!DeepgramApiKeyParser.isHeaderSafe("dg_test_1234\n567890"))
    }
}
