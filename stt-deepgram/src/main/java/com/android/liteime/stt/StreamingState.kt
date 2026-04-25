package com.android.liteime.stt

sealed interface StreamingState {
    data object Idle : StreamingState

    data class Connecting(val hint: String = "Connecting") : StreamingState

    data class Listening(
        val partialTranscript: String = "",
    ) : StreamingState

    data class Finalizing(
        val transcriptHint: String = "",
    ) : StreamingState

    data class FinalTranscript(
        val transcript: String,
    ) : StreamingState

    data class Error(
        val message: String,
        val recoverable: Boolean = true,
    ) : StreamingState
}
