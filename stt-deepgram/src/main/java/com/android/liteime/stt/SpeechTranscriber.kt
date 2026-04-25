package com.android.liteime.stt

import kotlinx.coroutines.flow.StateFlow

interface SpeechTranscriber {
    val streamingState: StateFlow<StreamingState>

    suspend fun startSession(apiKey: String, seedTerms: Set<String>)

    suspend fun stopSession()

    suspend fun cancelSession()

    fun bestAvailableTranscript(): String

    fun close()
}
