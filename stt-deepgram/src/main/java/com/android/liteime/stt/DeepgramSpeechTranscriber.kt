package com.android.liteime.stt

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class DeepgramSpeechTranscriber(
    private val context: Context,
    private val client: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
) : SpeechTranscriber {
    constructor(context: Context) : this(
        context = context,
        client = OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build(),
        ioDispatcher = Dispatchers.IO,
    )

    override val streamingState: StateFlow<StreamingState> get() = state.asStateFlow()

    private val state = MutableStateFlow<StreamingState>(StreamingState.Idle)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private var socket: WebSocket? = null
    private var recorder: AudioRecord? = null
    private var audioJob: Job? = null
    private var recorderBufferSize: Int = 0
    private var lastFinalTranscript: String = ""
    private var lastPartialTranscript: String = ""
    private var isFinalizing: Boolean = false
    private var suppressFailureCallbacks: Boolean = false
    private var sessionClosed = CompletableDeferred<Unit>()

    override suspend fun startSession(apiKey: String, seedTerms: Set<String>) {
        val normalizedApiKey = DeepgramApiKeyParser.extractFromText(apiKey)
            ?: DeepgramApiKeyParser.normalize(apiKey)
        if (normalizedApiKey.isBlank()) {
            state.value = StreamingState.Error("Deepgram API key is missing", recoverable = true)
            return
        }
        if (!DeepgramApiKeyParser.isHeaderSafe(normalizedApiKey)) {
            state.value = StreamingState.Error("Deepgram API key format is invalid", recoverable = true)
            return
        }
        if (!hasMicrophonePermission()) {
            state.value = StreamingState.Error("Microphone permission is missing", recoverable = true)
            return
        }
        if (socket != null) return

        lastFinalTranscript = ""
        lastPartialTranscript = ""
        isFinalizing = false
        suppressFailureCallbacks = false
        sessionClosed = CompletableDeferred()
        state.value = StreamingState.Connecting()

        withContext(ioDispatcher) {
            val microphoneReady = runCatching {
                prepareAudioCapture()
            }.onFailure { failure ->
                handleStreamingError(
                    message = buildMicrophoneFailureMessage(failure),
                    closeSocket = false,
                )
            }.isSuccess
            if (!microphoneReady) {
                return@withContext
            }

            runCatching {
                val request = Request.Builder()
                    .url(buildRequestUrl(seedTerms))
                    .header("Authorization", "Token $normalizedApiKey")
                    .build()
                client.newWebSocket(request, createListener())
            }.onSuccess { createdSocket ->
                socket = createdSocket
            }.onFailure { failure ->
                handleStreamingError(
                    message = failure.message ?: "Unable to start dictation",
                    closeSocket = false,
                )
            }
        }
    }

    override fun bestAvailableTranscript(): String =
        selectBestAvailableTranscript(
            finalTranscript = lastFinalTranscript,
            partialTranscript = lastPartialTranscript,
        )

    override suspend fun stopSession() {
        withContext(ioDispatcher) {
            val activeSocket = socket
            if (activeSocket == null) {
                state.value = StreamingState.Idle
                return@withContext
            }

            if (state.value is StreamingState.Connecting) {
                stopAudioCapture()
                suppressFailureCallbacks = true
                activeSocket.cancel()
                socket = null
                isFinalizing = false
                completeSessionClosed()
                state.value = StreamingState.Idle
                return@withContext
            }

            if (isFinalizing) {
                withTimeoutOrNull(CLOSE_TIMEOUT_MS) {
                    sessionClosed.await()
                }
                return@withContext
            }

            isFinalizing = true
            stopAudioCapture()
            state.value = StreamingState.Finalizing(
                transcriptHint = lastPartialTranscript.ifBlank { lastFinalTranscript },
            )
            activeSocket.send(FINALIZE_MESSAGE)
            delay(FINALIZE_GRACE_MS)
            if (socket === activeSocket) {
                activeSocket.send(CLOSE_STREAM_MESSAGE)
            }

            val closedCleanly = withTimeoutOrNull(CLOSE_TIMEOUT_MS) {
                sessionClosed.await()
                true
            } ?: false

            if (!closedCleanly && socket === activeSocket) {
                activeSocket.close(1000, "done")
                withTimeoutOrNull(LOCAL_CLOSE_TIMEOUT_MS) {
                    sessionClosed.await()
                }
            }

            if (socket === activeSocket) {
                suppressFailureCallbacks = true
                activeSocket.cancel()
                socket = null
                completeSessionClosed()
                if (lastFinalTranscript.isBlank()) {
                    state.value = StreamingState.Idle
                }
            }
            isFinalizing = false
        }
    }

    override suspend fun cancelSession() {
        withContext(ioDispatcher) {
            stopAudioCapture()
            suppressFailureCallbacks = true
            socket?.cancel()
            socket = null
            lastFinalTranscript = ""
            lastPartialTranscript = ""
            isFinalizing = false
            completeSessionClosed()
            state.value = StreamingState.Idle
        }
    }

    override fun close() {
        stopAudioCapture()
        suppressFailureCallbacks = true
        socket?.cancel()
        socket = null
        isFinalizing = false
        completeSessionClosed()
        scope.cancel()
        state.value = StreamingState.Idle
    }

    private fun createListener(): WebSocketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            runCatching {
                startAudioStreaming(webSocket)
            }.onSuccess {
                state.value = StreamingState.Listening()
            }.onFailure { failure ->
                handleStreamingError(
                    message = buildMicrophoneFailureMessage(failure),
                    activeSocket = webSocket,
                    closeSocket = true,
                )
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val parsed = DeepgramMessageParser.parse(text) ?: return
            if (parsed.isFinal) {
                lastPartialTranscript = parsed.transcript
                lastFinalTranscript = mergeTranscript(lastFinalTranscript, parsed.transcript)
                state.value = StreamingState.FinalTranscript(lastFinalTranscript)
            } else {
                lastPartialTranscript = parsed.transcript
                state.value = if (isFinalizing) {
                    StreamingState.Finalizing(transcriptHint = parsed.transcript)
                } else {
                    StreamingState.Listening(partialTranscript = parsed.transcript)
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (suppressFailureCallbacks) {
                suppressFailureCallbacks = false
                stopAudioCapture()
                if (socket === webSocket) {
                    socket = null
                }
                isFinalizing = false
                completeSessionClosed()
                if (state.value !is StreamingState.Error && lastFinalTranscript.isBlank()) {
                    state.value = StreamingState.Idle
                }
                return
            }

            stopAudioCapture()
            if (socket === webSocket) {
                socket = null
            }
            isFinalizing = false
            completeSessionClosed()
            state.value = StreamingState.Error(
                message = buildFailureMessage(t, response),
                recoverable = true,
            )
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (suppressFailureCallbacks) {
                suppressFailureCallbacks = false
            }
            stopAudioCapture()
            if (socket === webSocket) {
                socket = null
            }
            isFinalizing = false
            completeSessionClosed()
            if (state.value !is StreamingState.Error && lastFinalTranscript.isBlank()) {
                state.value = StreamingState.Idle
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun prepareAudioCapture() {
        stopAudioCapture()
        val minBufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        require(minBufferSize > 0) { "AudioRecord buffer size unavailable" }
        recorderBufferSize = calculateRecorderBufferSize(minBufferSize)
        recorder = createStartedRecorder(recorderBufferSize)
    }

    @SuppressLint("MissingPermission")
    private fun createStartedRecorder(bufferSize: Int): AudioRecord {
        val activeRecorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
        )
        if (activeRecorder.state != AudioRecord.STATE_INITIALIZED) {
            activeRecorder.release()
            error("AudioRecord failed to initialize")
        }

        runCatching {
            activeRecorder.startRecording()
        }.onFailure { failure ->
            activeRecorder.release()
            throw failure
        }
        check(activeRecorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            "AudioRecord did not enter recording state"
        }
        return activeRecorder
    }

    private fun restartAudioCapture(): Boolean {
        val activeBufferSize = recorderBufferSize
        if (activeBufferSize <= 0) return false

        recorder?.let { activeRecorder ->
            runCatching {
                activeRecorder.stop()
            }
            runCatching {
                activeRecorder.release()
            }
        }

        return runCatching {
            recorder = createStartedRecorder(activeBufferSize)
        }.isSuccess
    }

    private fun startAudioStreaming(webSocket: WebSocket) {
        val readBufferSize = AUDIO_READ_CHUNK_BYTES.coerceAtMost(recorderBufferSize).coerceAtLeast(1)
        audioJob = scope.launch {
            val buffer = ByteArray(readBufferSize)
            var recoveredDeadObject = false
            try {
                while (isActive && socket === webSocket) {
                    val activeRecorder = recorder ?: break
                    if (activeRecorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        error("AudioRecord stopped unexpectedly")
                    }

                    val read = activeRecorder.read(buffer, 0, buffer.size)
                    when {
                        read > 0 -> {
                            recoveredDeadObject = false
                            if (!webSocket.send(buffer.toByteString(0, read))) {
                                handleStreamingError(
                                    message = "Deepgram connection closed while sending audio",
                                    activeSocket = webSocket,
                                    closeSocket = true,
                                )
                                break
                            }
                        }
                        read == AudioRecord.ERROR_DEAD_OBJECT -> {
                            if (recoveredDeadObject || !restartAudioCapture()) {
                                error("AudioRecord disconnected")
                            }
                            recoveredDeadObject = true
                        }
                        read == AudioRecord.ERROR_INVALID_OPERATION ||
                            read == AudioRecord.ERROR_BAD_VALUE
                        -> error("AudioRecord read failed ($read)")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                handleStreamingError(
                    message = buildMicrophoneFailureMessage(failure),
                    activeSocket = webSocket,
                    closeSocket = true,
                )
            }
        }
    }

    private fun stopAudioCapture() {
        audioJob?.cancel()
        audioJob = null

        recorder?.let { activeRecorder ->
            runCatching {
                activeRecorder.stop()
            }
            runCatching {
                activeRecorder.release()
            }
        }
        recorder = null
        recorderBufferSize = 0
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun handleStreamingError(
        message: String,
        activeSocket: WebSocket? = socket,
        closeSocket: Boolean,
    ) {
        stopAudioCapture()
        if (closeSocket && activeSocket != null) {
            suppressFailureCallbacks = true
            activeSocket.cancel()
        }
        if (socket === activeSocket) {
            socket = null
        }
        isFinalizing = false
        completeSessionClosed()
        state.value = StreamingState.Error(message = message, recoverable = true)
    }

    private fun completeSessionClosed() {
        if (!sessionClosed.isCompleted) {
            sessionClosed.complete(Unit)
        }
    }

    private fun buildMicrophoneFailureMessage(t: Throwable): String {
        val details = t.message?.trim().orEmpty()
        return if (details.isBlank()) {
            "Microphone capture failed"
        } else {
            "Microphone capture failed: $details"
        }
    }

    private fun buildFailureMessage(t: Throwable, response: Response?): String {
        if (response == null) {
            return t.message ?: "Streaming failed"
        }

        val status = buildString {
            append("Deepgram connection failed (")
            append(response.code)
            if (response.message.isNotBlank()) {
                append(' ')
                append(response.message)
            }
            append(')')
        }
        val details = runCatching {
            response.peekBody(ERROR_BODY_LIMIT_BYTES).string().trim()
        }.getOrDefault("")

        return if (details.isBlank()) {
            status
        } else {
            "$status: $details"
        }
    }

    companion object {
        private const val DEEPGRAM_LISTEN_URL = "wss://api.deepgram.com/v1/listen"
        private const val SAMPLE_RATE_HZ = 16_000
        private const val TARGET_RECORDER_BUFFER_BYTES = 8_192
        private const val AUDIO_READ_CHUNK_BYTES = 1_024
        private const val ENDPOINTING_MS = 150
        private const val MIN_UTTERANCE_END_MS = 1_000
        private const val MAX_KEYTERMS = 12
        private const val ERROR_BODY_LIMIT_BYTES = 2_048L
        private const val FINALIZE_GRACE_MS = 140L
        private const val CLOSE_TIMEOUT_MS = 700L
        private const val LOCAL_CLOSE_TIMEOUT_MS = 180L
        private const val FINALIZE_MESSAGE = "{\"type\":\"Finalize\"}"
        private const val CLOSE_STREAM_MESSAGE = "{\"type\":\"CloseStream\"}"

        internal fun mergeTranscript(existing: String, incoming: String): String {
            if (existing.isBlank()) return incoming
            if (incoming.isBlank()) return existing
            if (incoming.startsWith(existing)) return incoming
            if (existing.endsWith(incoming)) return existing
            return "$existing $incoming".trim()
        }

        internal fun selectBestAvailableTranscript(finalTranscript: String, partialTranscript: String): String =
            finalTranscript.trim().ifBlank { partialTranscript.trim() }

        internal fun calculateRecorderBufferSize(minBufferSize: Int): Int =
            minBufferSize.coerceAtLeast(TARGET_RECORDER_BUFFER_BYTES)

        internal fun buildRequestUrl(seedTerms: Set<String>): String {
            val queryParameters = mutableListOf(
                "encoding" to "linear16",
                "sample_rate" to SAMPLE_RATE_HZ.toString(),
                "channels" to "1",
                "interim_results" to "true",
                "smart_format" to "true",
                "punctuate" to "true",
                "vad_events" to "true",
                "endpointing" to ENDPOINTING_MS.toString(),
                "utterance_end_ms" to MIN_UTTERANCE_END_MS.toString(),
                "language" to "en-US",
                "model" to "nova-3",
            )

            seedTerms.asSequence()
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .filter { it.length in 3..32 }
                .distinct()
                .take(MAX_KEYTERMS)
                .forEach { queryParameters += "keyterm" to it }

            return buildString {
                append(DEEPGRAM_LISTEN_URL)
                append('?')
                append(
                    queryParameters.joinToString("&") { (key, value) ->
                        "${encodeQueryParameter(key)}=${encodeQueryParameter(value)}"
                    },
                )
            }
        }

        private fun encodeQueryParameter(value: String): String =
            URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
    }
}
