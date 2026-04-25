package com.android.liteime.stt

import org.json.JSONObject

object DeepgramMessageParser {
    data class ParsedTranscript(
        val transcript: String,
        val isFinal: Boolean,
    )

    fun parse(message: String): ParsedTranscript? =
        runCatching {
            val json = JSONObject(message)
            val channel = json.optJSONObject("channel") ?: return null
            val alternatives = channel.optJSONArray("alternatives") ?: return null
            if (alternatives.length() == 0) return null

            val transcript = alternatives.optJSONObject(0)?.optString("transcript").orEmpty().trim()
            if (transcript.isBlank()) return null

            ParsedTranscript(
                transcript = transcript,
                isFinal = json.optBoolean("is_final") || json.optBoolean("speech_final"),
            )
        }.getOrNull()
}
