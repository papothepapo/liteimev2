package com.android.liteime.ime

import com.android.liteime.input.GestureType
import com.android.liteime.input.HardwareTrigger
import com.android.liteime.stt.SpeechTranscriber
import com.android.liteime.stt.StreamingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DictationController(
    private val scope: CoroutineScope,
    private val speechTranscriber: SpeechTranscriber,
    private val currentStreamingState: () -> StreamingState,
    private val loadApiKey: suspend () -> String,
    private val commitTranscript: (String) -> Unit,
    private val setStreamingIdle: () -> Unit,
) {
    private sealed interface Session {
        data object Idle : Session
        data class Starting(val triggerKeyCode: Int, val requestId: Long) : Session
        data class Listening(val triggerKeyCode: Int, val requestId: Long) : Session
        data class WaitingForFinal(val requestId: Long) : Session
    }

    private var session: Session = Session.Idle
    private var requestId: Long = 0
    private var shouldCommitFinalTranscript = false
    private var commitFallbackJob: Job? = null

    fun isReleaseTrigger(trigger: HardwareTrigger): Boolean {
        val triggerKeyCode = when (val active = session) {
            is Session.Starting -> active.triggerKeyCode
            is Session.Listening -> active.triggerKeyCode
            Session.Idle,
            is Session.WaitingForFinal,
            -> return false
        }
        return trigger.gestureType == GestureType.HOLD_RELEASE && trigger.keyCode == triggerKeyCode
    }

    fun start(triggerKeyCode: Int, canStart: Boolean) {
        if (!canStart || session !is Session.Idle) return

        requestId += 1
        val activeRequestId = requestId
        session = Session.Starting(triggerKeyCode, activeRequestId)
        shouldCommitFinalTranscript = false
        commitFallbackJob?.cancel()
        commitFallbackJob = null

        scope.launch {
            val apiKey = withContext(Dispatchers.IO) {
                loadApiKey()
            }
            if (session != Session.Starting(triggerKeyCode, activeRequestId)) {
                return@launch
            }
            session = Session.Listening(triggerKeyCode, activeRequestId)
            speechTranscriber.startSession(
                apiKey = apiKey,
                seedTerms = emptySet(),
            )
        }
    }

    fun stop() {
        val active = session
        if (active !is Session.Starting && active !is Session.Listening) return

        requestId += 1
        val activeRequestId = requestId
        session = Session.WaitingForFinal(activeRequestId)
        shouldCommitFinalTranscript = true
        commitFallbackJob?.cancel()
        commitFallbackJob = scope.launch {
            delay(DICTATION_COMMIT_GRACE_MS)
            commitPendingTranscript()
            if (shouldCommitFinalTranscript) {
                delay(DICTATION_COMMIT_HARD_TIMEOUT_MS - DICTATION_COMMIT_GRACE_MS)
                commitPendingTranscript(force = true)
            }
        }
        scope.launch {
            speechTranscriber.stopSession()
            commitPendingTranscript(force = true)
        }
    }

    fun onStreamingState(state: StreamingState) {
        if (state is StreamingState.Error || state is StreamingState.Idle) {
            if (session is Session.Starting || session is Session.Listening) {
                session = Session.Idle
            }
        }
        if (shouldCommitFinalTranscript && session is Session.WaitingForFinal && state.isTerminal()) {
            commitPendingTranscript()
        }
    }

    fun cancelIfNeeded() {
        val shouldCancel =
            session !is Session.Idle ||
                currentStreamingState() !is StreamingState.Idle ||
                speechTranscriber.bestAvailableTranscript().isNotBlank()
        clearPendingCommit()
        session = Session.Idle
        if (!shouldCancel) return

        setStreamingIdle()
        scope.launch {
            speechTranscriber.cancelSession()
        }
    }

    fun close() {
        clearPendingCommit()
        session = Session.Idle
    }

    private fun commitPendingTranscript(force: Boolean = false) {
        if (!shouldCommitFinalTranscript) return
        val transcript = speechTranscriber.bestAvailableTranscript()
        if (transcript.isBlank() && !force && !currentStreamingState().isTerminal()) {
            return
        }

        clearPendingCommit()
        session = Session.Idle
        if (transcript.isBlank()) {
            setStreamingIdle()
            return
        }
        commitTranscript(transcript)
        setStreamingIdle()
    }

    private fun clearPendingCommit() {
        shouldCommitFinalTranscript = false
        commitFallbackJob?.cancel()
        commitFallbackJob = null
    }

    private fun StreamingState.isTerminal(): Boolean =
        this is StreamingState.FinalTranscript ||
            this is StreamingState.Error ||
            this is StreamingState.Idle

    companion object {
        private const val DICTATION_COMMIT_GRACE_MS = 350L
        private const val DICTATION_COMMIT_HARD_TIMEOUT_MS = 1_500L
    }
}
