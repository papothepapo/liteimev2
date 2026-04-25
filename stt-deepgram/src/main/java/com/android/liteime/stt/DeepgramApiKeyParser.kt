package com.android.liteime.stt

object DeepgramApiKeyParser {
    private val authorizationPattern = Regex(
        pattern = """^(?:authorization\s*:\s*)?(?:token|bearer)\s+(.+)$""",
        option = RegexOption.IGNORE_CASE,
    )
    private val assignmentPattern = Regex(
        pattern = """^(?:export\s+)?(?:deepgram[_-]?api[_-]?key|api[_-]?key|token)\s*[:=]\s*(.+)$""",
        option = RegexOption.IGNORE_CASE,
    )
    private val jsonFieldPattern = Regex(
        pattern = """["'](?:deepgram[_-]?api[_-]?key|api[_-]?key|token)["']\s*:\s*["']([^"'\\\r\n]+)["']""",
        option = RegexOption.IGNORE_CASE,
    )

    fun extractFromText(text: String): String? {
        val cleaned = text.replace("\uFEFF", "").trim()
        if (cleaned.isBlank()) return null

        jsonFieldPattern.find(cleaned)
            ?.groupValues
            ?.getOrNull(1)
            ?.let(::normalize)
            ?.takeIf(::isPlausibleApiKey)
            ?.let { return it }

        cleaned.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .forEach { line ->
                assignmentPattern.matchEntire(line)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.let(::normalize)
                    ?.takeIf(::isPlausibleApiKey)
                    ?.let { return it }
            }

        cleaned.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map(::normalize)
            .firstOrNull(::isPlausibleApiKey)
            ?.let { return it }

        return normalize(cleaned).takeIf(::isPlausibleApiKey)
    }

    fun normalize(raw: String): String {
        var value = raw.replace("\uFEFF", "").trim()
        if (value.isBlank()) return ""

        authorizationPattern.matchEntire(value)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { value = it.trim() }

        while (true) {
            val updated = value
                .trim()
                .trim('"', '\'')
                .trim()
                .trimEnd(',', ';')
            if (updated == value) {
                return updated
            }
            value = updated
        }
    }

    fun isHeaderSafe(value: String): Boolean =
        value.isNotBlank() &&
            value.none { it.isISOControl() || it == '\r' || it == '\n' }

    private fun isPlausibleApiKey(value: String): Boolean =
        isHeaderSafe(value) &&
            value.length >= 8 &&
            value.none(Char::isWhitespace) &&
            value.none { it in setOf('{', '}', '[', ']', '"', '\'', ',', ';', ':') } &&
            value.any(Char::isLetterOrDigit)
}
