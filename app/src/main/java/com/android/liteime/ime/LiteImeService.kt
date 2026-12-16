package com.android.liteime.ime

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.android.liteime.LiteImeApp
import com.android.liteime.R
import com.android.liteime.data.EmojiRecentRepository
import com.android.liteime.data.SettingsRepository
import com.android.liteime.input.DefaultKeymaps
import com.android.liteime.input.GestureType
import com.android.liteime.input.HardwareTrigger
import com.android.liteime.input.ImeAction
import com.android.liteime.input.KeyCodes
import com.android.liteime.input.KeymapProfile
import com.android.liteime.input.PressPatternRecognizer
import com.android.liteime.stt.SpeechTranscriber
import com.android.liteime.stt.StreamingState
import com.android.liteime.typing.CompositionSnapshot
import com.android.liteime.typing.EditorContext
import com.android.liteime.typing.InputMode
import com.android.liteime.typing.QuickPunctuationCycler
import com.android.liteime.typing.T9TypingEngine
import com.android.liteime.typing.WeightedLexiconRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

class LiteImeService : InputMethodService() {
    private val appContainer by lazy { (application as LiteImeApp).appContainer }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var typingEngine: T9TypingEngine? = null
    private val punctuationCycler = QuickPunctuationCycler()
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var emojiRecentRepository: EmojiRecentRepository
    private lateinit var speechTranscriber: SpeechTranscriber
    private lateinit var notificationHelper: StreamingNotificationHelper

    private lateinit var modeText: TextView
    private lateinit var digitText: TextView
    private lateinit var counterText: TextView
    private lateinit var streamBadgeText: TextView
    private lateinit var panelTitleText: TextView
    private lateinit var contentText: TextView
    private lateinit var panelGrid: LinearLayout
    private lateinit var hintText: TextView
    private var inputView: View? = null

    private var imeUiState = ImeUiState()
    private var dictionaryLoading = true
    private var dictionaryError = false
    private var emojiPanelJob: Job? = null
    private val pendingDigits = StringBuilder()
    private var compositionContextBeforeCursor: String? = null
    private var activeKeymap: KeymapProfile = DefaultKeymaps.factoryDefault()
    private val backspaceRepeater by lazy {
        BackspaceRepeater(
            scope = serviceScope,
            performBackspace = ::performBackspace,
        )
    }
    private val dictationController by lazy {
        DictationController(
            scope = serviceScope,
            speechTranscriber = speechTranscriber,
            currentStreamingState = { imeUiState.streamingState },
            loadApiKey = { settingsRepository.getDeepgramApiKey() },
            commitTranscript = ::commitDictationTranscript,
            setStreamingIdle = ::setStreamingIdle,
        )
    }
    private val recognizer = PressPatternRecognizer(
        usesDoublePress = { keyCode ->
            activeKeymap.bindings.any {
                it.trigger.keyCode == keyCode && it.trigger.gestureType == GestureType.DOUBLE_PRESS
            }
        },
    )

    override fun onCreate() {
        super.onCreate()
        settingsRepository = appContainer.settingsRepository
        emojiRecentRepository = appContainer.emojiRecentRepository
        speechTranscriber = appContainer.createSpeechTranscriber()
        notificationHelper = StreamingNotificationHelper(this)

        serviceScope.launch {
            appContainer.keymapRepository.activeKeymapFlow().collectLatest { keymap ->
                activeKeymap = keymap
            }
        }
        serviceScope.launch {
            speechTranscriber.streamingState.collectLatest { state ->
                imeUiState = imeUiState.copy(streamingState = state)
                when (state) {
                    is StreamingState.Connecting -> {
                        notificationHelper.start(
                            this@LiteImeService,
                            getString(R.string.streaming_notification_active_title),
                            getString(R.string.streaming_status_connecting),
                        )
                    }

                    is StreamingState.Listening -> {
                        notificationHelper.update(
                            this@LiteImeService,
                            getString(R.string.streaming_notification_active_title),
                            state.partialTranscript.ifBlank { getString(R.string.streaming_hint_live) },
                        )
                    }

                    is StreamingState.Finalizing -> {
                        notificationHelper.update(
                            this@LiteImeService,
                            getString(R.string.streaming_notification_finalizing_title),
                            state.transcriptHint.ifBlank { getString(R.string.streaming_status_finalizing) },
                        )
                    }

                    is StreamingState.FinalTranscript -> {
                        notificationHelper.update(
                            this@LiteImeService,
                            getString(R.string.streaming_notification_finalizing_title),
                            state.transcript,
                        )
                    }

                    is StreamingState.Error -> {
                        notificationHelper.stop()
                    }

                    StreamingState.Idle -> {
                        notificationHelper.stop()
                    }
                }
                dictationController.onStreamingState(state)
                render()
            }
        }
        startLexiconLoad()
    }

    private fun cancelEmojiPanelLoad() {
        emojiPanelJob?.cancel()
        emojiPanelJob = null
    }

    override fun onDestroy() {
        super.onDestroy()
        cancelEmojiPanelLoad()
        backspaceRepeater.stop()
        dictationController.close()
        notificationHelper.stop()
        speechTranscriber.close()
        serviceScope.cancel()
    }

    private fun startLexiconLoad() {
        serviceScope.launch {
            val repository = try {
                appContainer.loadLexiconRepository()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Dictionary initialization failed", error)
                null
            }

            val engine = if (repository != null) {
                dictionaryError = false
                T9TypingEngine(repository)
            } else {
                dictionaryError = true
                T9TypingEngine(
                    WeightedLexiconRepository(
                        baseEntries = emptyList(),
                        seedTerms = emptySet(),
                    ),
                )
            }
            typingEngine = engine
            dictionaryLoading = false
            replayPendingDigits()
            renderSnapshot(engine.snapshot(editorContext()))
        }
    }

    private fun replayPendingDigits() {
        val engine = typingEngine ?: return
        if (pendingDigits.isEmpty()) return
        val context = editorContext()
        pendingDigits.forEach { digit ->
            engine.onDigit(digit.digitToInt(), SystemClock.uptimeMillis(), context)
        }
        pendingDigits.clear()
    }

    private companion object {
        const val TAG = "LiteImeService"
    }

    override fun onCreateInputView(): View {
        val view = LayoutInflater.from(this).inflate(R.layout.input_view, FrameLayout(this), false)
        inputView = view
        modeText = view.findViewById(R.id.modeText)
        digitText = view.findViewById(R.id.digitText)
        counterText = view.findViewById(R.id.counterText)
        streamBadgeText = view.findViewById(R.id.streamBadgeText)
        panelTitleText = view.findViewById(R.id.panelTitleText)
        contentText = view.findViewById(R.id.contentText)
        panelGrid = view.findViewById(R.id.panelGrid)
        hintText = view.findViewById(R.id.hintText)
        render()
        return view
    }

    override fun onStartInput(attribute: android.view.inputmethod.EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        cancelEmojiPanelLoad()
        dictationController.cancelIfNeeded()
        recognizer.clear()
        backspaceRepeater.stop()
        punctuationCycler.reset()
        compositionContextBeforeCursor = null
        pendingDigits.clear()
        imeUiState = imeUiState.copy(
            composingText = "",
            rawSequence = "",
            suggestions = emptyList(),
            selectedSuggestionIndex = 0,
            panelMode = PanelMode.None,
        )
        typingEngine?.clear()
        render()
        syncInputViewVisibility()
    }

    override fun onStartInputView(attribute: android.view.inputmethod.EditorInfo?, restarting: Boolean) {
        super.onStartInputView(attribute, restarting)
        syncInputViewVisibility()
    }

    override fun onFinishInput() {
        cancelEmojiPanelLoad()
        dictationController.cancelIfNeeded()
        super.onFinishInput()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        cancelEmojiPanelLoad()
        dictationController.cancelIfNeeded()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        val engine = typingEngine ?: return
        if (!engine.hasComposition() || candidatesStart < 0 || candidatesEnd <= candidatesStart) return

        val movedOutsideComposition =
            newSelStart < candidatesStart ||
                newSelStart > candidatesEnd ||
                newSelEnd < candidatesStart ||
                newSelEnd > candidatesEnd
        if (movedOutsideComposition) {
            finishActiveComposition()
        }
    }

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return shouldShowInputViewForTarget()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    private fun requestShowInputView() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            requestShowSelf(0)
        } else {
            @Suppress("DEPRECATION")
            showWindow(true)
        }
    }

    private fun shouldShowInputViewForTarget(): Boolean = hasPreviewableTextTarget()

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        dispatchPendingPresses(event.eventTime)
        maybeTrackVolumeKey(keyCode)
        if (shouldConsumePanelKey(keyCode)) {
            return true
        }
        if (handleDialerStyleKey(keyCode)) {
            return true
        }
        if (handleImmediateDigitKey(keyCode, event)) {
            return true
        }

        if (!shouldRouteThroughIme(keyCode)) {
            if (isCursorNavigationKey(keyCode)) {
                finishActiveComposition()
            }
            return super.onKeyDown(keyCode, event)
        }

        if (event.repeatCount == 0 && shouldTrackLongPress(keyCode)) {
            event.startTracking()
        }
        if (event.isLongPress) {
            handleLongPress(keyCode, event.eventTime)
        }
        return true
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        dispatchPendingPresses(event.eventTime)
        maybeTrackVolumeKey(keyCode)
        if (!shouldRouteThroughIme(keyCode)) {
            return super.onKeyLongPress(keyCode, event)
        }
        handleLongPress(keyCode, event.eventTime)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        dispatchPendingPresses(event.eventTime)
        maybeTrackVolumeKey(keyCode)
        if (shouldConsumePanelKey(keyCode) ||
            shouldSkipKeyUpForImmediateDigit(keyCode) ||
            shouldSkipKeyUpForDialerStyleKey(keyCode)
        ) {
            return true
        }

        if (!shouldRouteThroughIme(keyCode)) {
            return super.onKeyUp(keyCode, event)
        }

        recognizer.onKeyUp(keyCode, event.eventTime)?.let { trigger ->
            handleTrigger(trigger, event.eventTime)
        }
        return true
    }

    private fun dispatchPendingPresses(eventTime: Long) {
        recognizer.drainReady(eventTime).forEach { handleTrigger(it, eventTime) }
    }

    private fun handleLongPress(keyCode: Int, eventTime: Long) {
        recognizer.onKeyLongPress(keyCode)?.let { trigger ->
            handleTrigger(trigger, eventTime)
        }
    }

    private fun handleDialerStyleKey(keyCode: Int): Boolean {
        if (imeUiState.panelMode !is PanelMode.None || !isDialerStyleTarget()) return false
        val literal = keyCode.toDialpadTextOrNull() ?: return false
        typingEngine?.clear()
        currentInputConnection?.finishComposingText()
        currentInputConnection?.commitText(literal, 1)
        renderSnapshot(typingEngine?.snapshot(editorContext()))
        return true
    }

    private fun shouldSkipKeyUpForDialerStyleKey(keyCode: Int): Boolean =
        imeUiState.panelMode is PanelMode.None &&
            isDialerStyleTarget() &&
            keyCode.toDialpadTextOrNull() != null

    private fun handleImmediateDigitKey(keyCode: Int, event: KeyEvent): Boolean {
        if (imeUiState.panelMode !is PanelMode.None || !hasEditableTextTarget() || prefersNativeKeyHandling()) {
            return false
        }

        val digit = keyCode.toDigitOrNull() ?: return false
        if (event.repeatCount > 0) return true
        val engine = typingEngine
        if (engine == null) {
            if (digit !in 2..9) return false
            pendingDigits.append(digit)
            imeUiState = imeUiState.copy(
                composingText = pendingDigits.toString(),
                rawSequence = pendingDigits.toString(),
            )
            render()
            return true
        }
        val shouldHandle = when (engine.inputMode) {
            InputMode.PREDICTIVE_EN -> digit in 2..9
            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> digit in 2..9

            InputMode.NUMERIC -> digit in 0..9
        }
        if (!shouldHandle) return false

        val context = editorContext()
        if (!engine.hasComposition()) {
            compositionContextBeforeCursor = context.textBeforeCursor
        }
        val snapshot = engine.onDigit(digit, event.eventTime, context)
        punctuationCycler.reset()
        renderSnapshot(snapshot)
        return true
    }

    private fun shouldSkipKeyUpForImmediateDigit(keyCode: Int): Boolean {
        if (imeUiState.panelMode !is PanelMode.None || !hasEditableTextTarget() || prefersNativeKeyHandling()) {
            return false
        }

        val digit = keyCode.toDigitOrNull() ?: return false
        return when (typingEngine?.inputMode ?: InputMode.PREDICTIVE_EN) {
            InputMode.PREDICTIVE_EN,
            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> digit in 2..9

            InputMode.NUMERIC -> digit in 0..9
        }
    }

    private fun shouldConsumePanelKey(keyCode: Int): Boolean =
        imeUiState.panelMode !is PanelMode.None &&
            keyCode.isPanelConsumedKey() &&
            !isBoundKey(keyCode)

    private fun Int.isPanelConsumedKey(): Boolean =
        this in KeyCodes.KEY_0..KeyCodes.KEY_9 || this == KeyCodes.STAR || this == KeyCodes.POUND

    private fun handleTrigger(trigger: HardwareTrigger, eventTime: Long): Boolean {
        if (dictationController.isReleaseTrigger(trigger)) {
            dictationController.stop()
            return true
        }
        if (trigger.gestureType == GestureType.HOLD_RELEASE && backspaceRepeater.isReleaseFor(trigger.keyCode)) {
            backspaceRepeater.stop()
            return true
        }
        if (shouldStartBackspaceRepeat(trigger)) {
            startBackspaceRepeat(trigger.keyCode)
            return true
        }

        if (imeUiState.panelMode !is PanelMode.None && trigger.gestureType == GestureType.PRESS) {
            if (isNativeCommitKey(trigger.keyCode)) return handleNativeCommitTrigger(trigger)
            if (isPanelNavigationKey(trigger.keyCode)) return handlePanelNavigation(trigger)
        }

        val action = appContainer.actionDispatcher.resolveAction(trigger, activeKeymap)
        if (action == null) {
            if (trigger.gestureType == GestureType.LONG_PRESS && hasDictationReleaseBinding(trigger.keyCode)) {
                dictationController.start(
                    triggerKeyCode = trigger.keyCode,
                    canStart = !prefersNativeKeyHandling(),
                )
                return true
            }
            return handleNativeCommitTrigger(trigger) ||
                handlePanelNavigation(trigger) ||
                handleCandidateNavigation(trigger)
        }
        when (action) {
            ImeAction.INSERT_SPACE -> {
                commitCompositionIfPresent()
                currentInputConnection?.commitText(" ", 1)
                punctuationCycler.reset()
                renderSnapshot(typingEngine?.snapshot(editorContext()))
            }

            ImeAction.INSERT_NEWLINE -> {
                commitCompositionIfPresent()
                currentInputConnection?.commitText("\n", 1)
                punctuationCycler.reset()
                renderSnapshot(typingEngine?.snapshot(editorContext()))
            }

            ImeAction.QUICK_PUNCTUATION -> {
                commitCompositionIfPresent()
                val emission = punctuationCycler.next(eventTime)
                if (emission.replaceCount > 0) {
                    currentInputConnection?.deleteSurroundingText(emission.replaceCount, 0)
                }
                currentInputConnection?.commitText(emission.text, 1)
            }

            ImeAction.OPEN_SYMBOLS -> openSymbolsPanel()
            ImeAction.OPEN_EMOJI_RECENTS -> openEmojiPanel()
            ImeAction.CYCLE_MODE -> {
                commitCompositionIfPresent()
                punctuationCycler.reset()
                typingEngine?.let { renderSnapshot(it.cycleMode(editorContext())) }
            }

            ImeAction.START_DICTATION_HOLD -> {
                if (trigger.gestureType != GestureType.HOLD_RELEASE) {
                    dictationController.start(
                        triggerKeyCode = trigger.keyCode,
                        canStart = !prefersNativeKeyHandling(),
                    )
                }
            }
            ImeAction.NEXT_CANDIDATE -> {
                if (imeUiState.panelMode is PanelMode.None) {
                    typingEngine?.let { renderSnapshot(it.selectNextSuggestion(editorContext())) }
                } else {
                    shiftPanelSelection(deltaColumn = 1, deltaRow = 0)
                }
            }

            ImeAction.PREVIOUS_CANDIDATE -> {
                if (imeUiState.panelMode is PanelMode.None) {
                    typingEngine?.let { renderSnapshot(it.selectPreviousSuggestion(editorContext())) }
                } else {
                    shiftPanelSelection(deltaColumn = -1, deltaRow = 0)
                }
            }

            ImeAction.COMMIT_CANDIDATE -> {
                if (imeUiState.panelMode is PanelMode.None) {
                    commitCompositionIfPresent()
                } else {
                    commitPanelSelection()
                }
            }

            ImeAction.MOVE_CURSOR_LEFT -> moveCursor(KeyEvent.KEYCODE_DPAD_LEFT)
            ImeAction.MOVE_CURSOR_RIGHT -> moveCursor(KeyEvent.KEYCODE_DPAD_RIGHT)
            ImeAction.BACKSPACE -> {
                if (imeUiState.panelMode !is PanelMode.None) {
                    closePanel()
                } else {
                    performBackspace()
                }
            }

            ImeAction.DISMISS_OVERLAY -> {
                if (imeUiState.panelMode !is PanelMode.None) {
                    closePanel()
                } else {
                    requestHideSelf(0)
                }
            }
        }
        return true
    }

    private fun commitCompositionIfPresent(): Boolean {
        val engine = typingEngine
        if (engine == null) {
            val pending = pendingDigits.toString().takeIf { it.isNotBlank() } ?: return false
            currentInputConnection?.commitText(pending, 1)
            pendingDigits.clear()
            compositionContextBeforeCursor = null
            imeUiState = imeUiState.copy(composingText = "", rawSequence = "")
            render()
            return true
        }
        val committed = engine.commitCurrentSelection(editorContext()) ?: return false
        currentInputConnection?.commitText(committed, 1)
        compositionContextBeforeCursor = null
        renderSnapshot(engine.snapshot(editorContext()))
        return true
    }

    private fun openSymbolsPanel() {
        commitCompositionIfPresent()
        cancelEmojiPanelLoad()
        imeUiState = imeUiState.copy(panelMode = PanelMode.Symbols(EmojiCatalog.symbols))
        render()
    }

    private fun openEmojiPanel() {
        commitCompositionIfPresent()
        cancelEmojiPanelLoad()
        emojiPanelJob = serviceScope.launch {
            val recent = try {
                withContext(Dispatchers.IO) {
                    emojiRecentRepository.recent(limit = 30)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Unable to load recent emoji", error)
                emptyList()
            }
            imeUiState = imeUiState.copy(panelMode = PanelMode.Emoji(EmojiCatalog.emojiPanel(recent)))
            render()
        }
    }

    private fun shiftPanelSelection(deltaColumn: Int, deltaRow: Int) {
        val panel = imeUiState.panelMode
        if (panel is PanelMode.None || panel.items.isEmpty()) return
        val columns = 5
        val currentRow = panel.selectedIndex / columns
        val currentColumn = panel.selectedIndex % columns
        val targetRow = (currentRow + deltaRow).coerceIn(0, (panel.items.lastIndex / columns))
        val rowStart = targetRow * columns
        val rowCount = min(columns, panel.items.size - rowStart)
        val targetColumn = (currentColumn + deltaColumn).coerceIn(0, rowCount - 1)
        val nextIndex = rowStart + targetColumn
        imeUiState = imeUiState.copy(
            panelMode = when (panel) {
                is PanelMode.Symbols -> panel.copy(selectedIndex = nextIndex)
                is PanelMode.Emoji -> panel.copy(selectedIndex = nextIndex)
                PanelMode.None -> PanelMode.None
            },
        )
        render()
    }

    private fun commitPanelSelection() {
        val panel = imeUiState.panelMode
        if (panel is PanelMode.None || panel.items.isEmpty()) return
        val item = panel.items.getOrNull(panel.selectedIndex) ?: return
        commitCompositionIfPresent()
        currentInputConnection?.commitText(item.value, 1)
        if (panel is PanelMode.Emoji) {
            serviceScope.launch(Dispatchers.IO) {
                try {
                    emojiRecentRepository.record(item.value, System.currentTimeMillis())
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.e(TAG, "Unable to record recent emoji", error)
                }
            }
        }
        cancelEmojiPanelLoad()
        imeUiState = imeUiState.copy(panelMode = PanelMode.None)
        render()
    }

    private fun closePanel() {
        cancelEmojiPanelLoad()
        imeUiState = imeUiState.copy(panelMode = PanelMode.None)
        render()
    }

    private fun moveCursor(keyCode: Int) {
        finishActiveComposition()
        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun renderSnapshot(snapshot: CompositionSnapshot?) {
        if (snapshot == null) {
            render()
            return
        }
        imeUiState = imeUiState.copy(
            inputMode = snapshot.inputMode,
            composingText = snapshot.composingText,
            rawSequence = snapshot.rawSequence,
            suggestions = snapshot.suggestions,
            selectedSuggestionIndex = snapshot.selectedIndex,
        )
        if (snapshot.rawSequence.isBlank()) {
            compositionContextBeforeCursor = null
        }
        render()
    }

    private fun render() {
        syncInputViewVisibility()
        inputView?.visibility = if (hasPreviewableTextTarget()) View.VISIBLE else View.GONE
        if (!::modeText.isInitialized) return

        modeText.text = imeUiState.inputMode.label
        digitText.text = imeUiState.rawSequence
        digitText.visibility = if (imeUiState.rawSequence.isBlank()) View.GONE else View.VISIBLE
        counterText.text = renderCounter()
        counterText.visibility = if (hasCounter()) View.VISIBLE else View.GONE
        renderStreamBadge()

        val panel = imeUiState.panelMode
        panelTitleText.visibility = if (panel is PanelMode.None) View.GONE else View.VISIBLE
        if (panel is PanelMode.Symbols) panelTitleText.text = getString(R.string.panel_symbols_title)
        if (panel is PanelMode.Emoji) panelTitleText.text = getString(R.string.panel_emoji_title)

        val composing = imeUiState.composingText
        if (imeUiState.panelMode is PanelMode.None && shouldShowComposingText()) {
            if (composing.isNotBlank()) {
                currentInputConnection?.setComposingText(composing, 1)
            } else {
                currentInputConnection?.finishComposingText()
            }
        } else {
            currentInputConnection?.finishComposingText()
        }

        val transcript = streamingTranscript()
        when {
            transcript.isNotBlank() -> {
                panelGrid.visibility = View.GONE
                contentText.text = transcript
                contentText.visibility = View.VISIBLE
            }

            panel !is PanelMode.None -> {
                contentText.visibility = View.GONE
                panelGrid.visibility = View.VISIBLE
                renderPanelGrid(panel)
            }

            else -> {
                panelGrid.visibility = View.GONE
                contentText.text = renderCandidates()
                contentText.visibility = if (shouldExpandBar()) View.VISIBLE else View.GONE
            }
        }
        hintText.text = renderHintLine()
    }

    private fun streamingTranscript(): String = when (val state = imeUiState.streamingState) {
        is StreamingState.Listening -> state.partialTranscript
        is StreamingState.Finalizing -> state.transcriptHint
        is StreamingState.FinalTranscript -> state.transcript
        else -> ""
    }.trim()

    private fun renderHintLine(): String {
        if (dictionaryError) return getString(R.string.dictionary_error)
        if (dictionaryLoading) return getString(R.string.dictionary_loading)
        return when (val state = imeUiState.streamingState) {
        is StreamingState.Connecting -> getString(R.string.streaming_status_connecting)
        is StreamingState.Listening -> getString(R.string.streaming_hint_live)
        is StreamingState.Finalizing -> getString(R.string.streaming_status_finalizing)
        is StreamingState.FinalTranscript -> getString(R.string.streaming_status_sending)

        is StreamingState.Error -> state.message
        StreamingState.Idle -> {
            if (imeUiState.panelMode is PanelMode.None && imeUiState.rawSequence.isNotBlank()) {
                if (imeUiState.suggestions.isEmpty()) {
                    getString(R.string.no_match_hint)
                } else {
                    getString(R.string.candidate_hint)
                }
            } else if (imeUiState.panelMode is PanelMode.None) {
                getString(R.string.idle_hint)
            } else {
                getString(R.string.panel_hint)
            }
        }
    }
    }

    private fun renderStreamBadge() {
        when (imeUiState.streamingState) {
            is StreamingState.Connecting -> {
                streamBadgeText.visibility = View.VISIBLE
                streamBadgeText.text = getString(R.string.streaming_badge_connecting)
                streamBadgeText.setBackgroundResource(R.drawable.bg_stream_badge_pending)
                streamBadgeText.setTextColor(
                    ContextCompat.getColor(this, R.color.liteime_ime_badge_pending_text),
                )
            }

            is StreamingState.Listening -> {
                streamBadgeText.visibility = View.VISIBLE
                streamBadgeText.text = getString(R.string.streaming_badge_live)
                streamBadgeText.setBackgroundResource(R.drawable.bg_stream_badge_live)
                streamBadgeText.setTextColor(
                    ContextCompat.getColor(this, R.color.liteime_ime_badge_live_text),
                )
            }

            is StreamingState.Finalizing -> {
                streamBadgeText.visibility = View.VISIBLE
                streamBadgeText.text = getString(R.string.streaming_badge_finalizing)
                streamBadgeText.setBackgroundResource(R.drawable.bg_stream_badge_pending)
                streamBadgeText.setTextColor(
                    ContextCompat.getColor(this, R.color.liteime_ime_badge_pending_text),
                )
            }

            is StreamingState.FinalTranscript -> {
                streamBadgeText.visibility = View.VISIBLE
                streamBadgeText.text = getString(R.string.streaming_badge_ready)
                streamBadgeText.setBackgroundResource(R.drawable.bg_stream_badge_live)
                streamBadgeText.setTextColor(
                    ContextCompat.getColor(this, R.color.liteime_ime_badge_live_text),
                )
            }

            is StreamingState.Error -> {
                streamBadgeText.visibility = View.VISIBLE
                streamBadgeText.text = getString(R.string.streaming_badge_error)
                streamBadgeText.setBackgroundResource(R.drawable.bg_stream_badge_error)
                streamBadgeText.setTextColor(
                    ContextCompat.getColor(this, R.color.liteime_ime_badge_error_text),
                )
            }

            StreamingState.Idle -> {
                streamBadgeText.visibility = View.GONE
            }
        }
    }

    private fun renderCandidates(): CharSequence {
        if (imeUiState.suggestions.isEmpty()) return imeUiState.rawSequence
        val safeIndex = imeUiState.selectedSuggestionIndex.coerceIn(0, imeUiState.suggestions.lastIndex)
        val start = (safeIndex - 1).coerceIn(0, (imeUiState.suggestions.size - 3).coerceAtLeast(0))
        val end = min(imeUiState.suggestions.size, start + 3)
        val builder = SpannableStringBuilder()
        for (index in start until end) {
            if (builder.isNotEmpty()) builder.append("   ")
            val cellStart = builder.length
            builder.append(imeUiState.suggestions[index].text)
            if (index == safeIndex) applySelectedSpan(builder, cellStart, builder.length)
        }
        return builder
    }

    private fun renderPanelGrid(panel: PanelMode) {
        panelGrid.removeAllViews()
        val columns = 5
        val rowsVisible = 2
        val selectedIndex = panel.selectedIndex.coerceIn(0, panel.items.lastIndex.coerceAtLeast(0))
        val selectedRow = selectedIndex / columns
        val firstRow = (selectedRow / rowsVisible) * rowsVisible
        val totalRows = (panel.items.size + columns - 1) / columns
        val lastRow = min(totalRows, firstRow + rowsVisible)
        val selectedBackground = ContextCompat.getColor(this, R.color.liteime_ime_text)
        val selectedTextColor = ContextCompat.getColor(this, R.color.liteime_ime_bg)
        val normalTextColor = contentText.currentTextColor
        val cellPadding = resources.getDimensionPixelSize(R.dimen.liteime_ime_section_spacing)
        for (row in firstRow until lastRow) {
            val rowView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            for (column in 0 until columns) {
                val index = row * columns + column
                val item = panel.items.getOrNull(index)
                val selected = index == selectedIndex
                val cell = TextView(this).apply {
                    text = item?.label.orEmpty()
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, contentText.textSize)
                    setTextColor(if (selected) selectedTextColor else normalTextColor)
                    typeface = contentText.typeface
                    if (selected) {
                        setBackgroundColor(selectedBackground)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f,
                    )
                    setPadding(cellPadding, cellPadding, cellPadding, cellPadding)
                }
                rowView.addView(cell)
            }
            panelGrid.addView(rowView)
        }
    }

    private fun renderCounter(): String = when {
        imeUiState.panelMode !is PanelMode.None -> {
            val panel = imeUiState.panelMode
            getString(R.string.candidate_counter, panel.selectedIndex + 1, panel.items.size)
        }
        imeUiState.suggestions.isNotEmpty() -> getString(
            R.string.candidate_counter,
            imeUiState.selectedSuggestionIndex + 1,
            imeUiState.suggestions.size,
        )
        else -> ""
    }

    private fun hasCounter(): Boolean =
        imeUiState.panelMode !is PanelMode.None || imeUiState.suggestions.isNotEmpty()

    private fun shouldExpandBar(): Boolean =
        imeUiState.rawSequence.isNotBlank() ||
            imeUiState.panelMode !is PanelMode.None ||
            imeUiState.streamingState !is StreamingState.Idle ||
            dictionaryLoading ||
            dictionaryError

    private fun applySelectedSpan(builder: SpannableStringBuilder, start: Int, end: Int) {
        builder.setSpan(
            BackgroundColorSpan(ContextCompat.getColor(this, R.color.liteime_ime_text)),
            start,
            end,
            0,
        )
        builder.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(this, R.color.liteime_ime_bg)),
            start,
            end,
            0,
        )
    }

    private fun editorContext(): EditorContext {
        compositionContextBeforeCursor?.let { return EditorContext(it) }
        val before = currentInputConnection?.getTextBeforeCursor(96, 0)?.toString().orEmpty()
        val activeComposition = imeUiState.composingText
        val stripped = if (activeComposition.isNotBlank() && before.endsWith(activeComposition)) {
            before.dropLast(activeComposition.length)
        } else {
            before
        }
        return EditorContext(textBeforeCursor = stripped)
    }

    private fun syncInputViewVisibility() {
        if (shouldShowInputViewForTarget()) {
            requestShowInputView()
        } else if (isInputViewShown) {
            requestHideSelf(0)
        }
    }

    private fun maybeTrackVolumeKey(keyCode: Int) {
        if (keyCode == KeyCodes.VOLUME_UP || keyCode == KeyCodes.VOLUME_DOWN) {
            serviceScope.launch(Dispatchers.IO) {
                settingsRepository.setVolumeKeysDetected(true)
            }
        }
    }

    private fun shouldRouteThroughIme(keyCode: Int): Boolean {
        if (imeUiState.panelMode is PanelMode.None && prefersNativeKeyHandling()) {
            return false
        }
        return isBoundKey(keyCode) ||
            isPanelNavigationKey(keyCode) ||
            isCandidateNavigationKey(keyCode) ||
            (isNativeCommitKey(keyCode) && canHandleNativeCommit())
    }

    private fun isBoundKey(keyCode: Int): Boolean =
        activeKeymap.bindings.any { it.trigger.keyCode == keyCode }

    private fun shouldTrackLongPress(keyCode: Int): Boolean =
        activeKeymap.bindings.any {
            it.trigger.keyCode == keyCode &&
                (it.trigger.gestureType == GestureType.LONG_PRESS || it.trigger.gestureType == GestureType.HOLD_RELEASE)
        } || hasRepeatableBackspacePressBinding(keyCode)

    private fun hasDictationReleaseBinding(keyCode: Int): Boolean =
        activeKeymap.bindings.any {
            it.action == ImeAction.START_DICTATION_HOLD &&
                it.trigger.keyCode == keyCode &&
                it.trigger.gestureType == GestureType.HOLD_RELEASE
        }

    private fun isNativeCommitKey(keyCode: Int): Boolean =
        keyCode == KeyCodes.DPAD_CENTER || keyCode == KeyCodes.ENTER || keyCode == KeyCodes.NUMPAD_ENTER

    private fun isCursorNavigationKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            keyCode == KeyEvent.KEYCODE_DPAD_UP ||
            keyCode == KeyEvent.KEYCODE_DPAD_DOWN

    private fun canHandleNativeCommit(): Boolean =
        imeUiState.panelMode !is PanelMode.None || typingEngine?.hasComposition() == true

    private fun isPanelNavigationKey(keyCode: Int): Boolean =
        imeUiState.panelMode !is PanelMode.None &&
            (keyCode == KeyCodes.DPAD_LEFT ||
                keyCode == KeyCodes.DPAD_RIGHT ||
                keyCode == KeyCodes.DPAD_UP ||
                keyCode == KeyCodes.DPAD_DOWN ||
                keyCode == KeyCodes.BACK)

    private fun isCandidateNavigationKey(keyCode: Int): Boolean =
        imeUiState.panelMode is PanelMode.None &&
            typingEngine?.hasComposition() == true &&
            isCursorNavigationKey(keyCode)

    private fun handleNativeCommitTrigger(trigger: HardwareTrigger): Boolean {
        if (trigger.gestureType != GestureType.PRESS || !isNativeCommitKey(trigger.keyCode)) {
            return false
        }
        return if (imeUiState.panelMode !is PanelMode.None) {
            commitPanelSelection()
            true
        } else {
            commitCompositionIfPresent()
        }
    }

    private fun handlePanelNavigation(trigger: HardwareTrigger): Boolean {
        if (imeUiState.panelMode is PanelMode.None || trigger.gestureType != GestureType.PRESS) {
            return false
        }

        when (trigger.keyCode) {
            KeyCodes.DPAD_LEFT -> shiftPanelSelection(deltaColumn = -1, deltaRow = 0)
            KeyCodes.DPAD_RIGHT -> shiftPanelSelection(deltaColumn = 1, deltaRow = 0)
            KeyCodes.DPAD_UP -> shiftPanelSelection(deltaColumn = 0, deltaRow = -1)
            KeyCodes.DPAD_DOWN -> shiftPanelSelection(deltaColumn = 0, deltaRow = 1)
            KeyCodes.BACK -> closePanel()
            else -> return false
        }
        return true
    }

    private fun handleCandidateNavigation(trigger: HardwareTrigger): Boolean {
        if (imeUiState.panelMode !is PanelMode.None ||
            trigger.gestureType != GestureType.PRESS ||
            typingEngine?.hasComposition() != true
        ) return false

        val engine = typingEngine ?: return false
        return when (trigger.keyCode) {
            KeyCodes.DPAD_LEFT,
            KeyCodes.DPAD_UP,
            -> {
                renderSnapshot(engine.selectPreviousSuggestion(editorContext()))
                true
            }

            KeyCodes.DPAD_RIGHT,
            KeyCodes.DPAD_DOWN,
            -> {
                renderSnapshot(engine.selectNextSuggestion(editorContext()))
                true
            }

            else -> false
        }
    }

    private fun performBackspace() {
        val engine = typingEngine
        if (engine == null) {
            if (pendingDigits.isNotEmpty()) {
                pendingDigits.deleteCharAt(pendingDigits.lastIndex)
                if (pendingDigits.isEmpty()) {
                    currentInputConnection?.setComposingText("", 1)
                }
                imeUiState = imeUiState.copy(
                    composingText = pendingDigits.toString(),
                    rawSequence = pendingDigits.toString(),
                )
                render()
                return
            }
            currentInputConnection?.finishComposingText()
            currentInputConnection?.deleteSurroundingText(1, 0)
            return
        }
        if (engine.hasComposition()) {
            val snapshot = engine.onBackspace(editorContext())
            if (snapshot.rawSequence.isBlank()) {
                currentInputConnection?.setComposingText("", 1)
            }
            renderSnapshot(snapshot)
        } else {
            currentInputConnection?.finishComposingText()
            currentInputConnection?.deleteSurroundingText(1, 0)
        }
    }

    private fun shouldStartBackspaceRepeat(trigger: HardwareTrigger): Boolean =
        trigger.gestureType == GestureType.LONG_PRESS &&
            imeUiState.panelMode is PanelMode.None &&
            hasRepeatableBackspacePressBinding(trigger.keyCode)

    private fun hasRepeatableBackspacePressBinding(keyCode: Int): Boolean =
        activeKeymap.bindings.any {
            it.action == ImeAction.BACKSPACE &&
                it.trigger.keyCode == keyCode &&
                it.trigger.gestureType == GestureType.PRESS
        }

    private fun startBackspaceRepeat(keyCode: Int) {
        backspaceRepeater.start(keyCode)
    }

    private fun commitDictationTranscript(transcript: String) {
        commitCompositionIfPresent()
        currentInputConnection?.commitText(transcript, 1)
    }

    private fun setStreamingIdle() {
        imeUiState = imeUiState.copy(streamingState = StreamingState.Idle)
        render()
    }

    private fun finishActiveComposition(): Boolean {
        val engine = typingEngine
        if (engine == null) {
            if (pendingDigits.isNotEmpty()) {
                currentInputConnection?.finishComposingText()
                pendingDigits.clear()
                compositionContextBeforeCursor = null
                imeUiState = imeUiState.copy(composingText = "", rawSequence = "")
                render()
                return true
            }
            currentInputConnection?.finishComposingText()
            return false
        }
        if (!engine.hasComposition()) {
            currentInputConnection?.finishComposingText()
            return false
        }
        currentInputConnection?.finishComposingText()
        engine.clear()
        compositionContextBeforeCursor = null
        punctuationCycler.reset()
        renderSnapshot(engine.snapshot(editorContext()))
        return true
    }

    private fun hasEditableTextTarget(): Boolean = currentInputConnection != null && !isRawKeyTarget()

    private fun hasPreviewableTextTarget(): Boolean = hasEditableTextTarget() && !isDialerStyleTarget()

    private fun shouldShowComposingText(): Boolean = hasPreviewableTextTarget()

    private fun prefersNativeKeyHandling(): Boolean =
        currentInputConnection == null || isRawKeyTarget() || isDialerStyleTarget()

    private fun isRawKeyTarget(): Boolean {
        val editorInfo = currentInputEditorInfo ?: return true
        return editorInfo.inputType == InputType.TYPE_NULL
    }

    private fun isDialerStyleTarget(): Boolean {
        val inputType = currentInputEditorInfo?.inputType ?: return false
        return when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_PHONE,
            InputType.TYPE_CLASS_NUMBER,
            -> true

            else -> false
        }
    }

    private fun Int.toDialpadTextOrNull(): String? = when (this) {
        KeyCodes.KEY_0 -> "0"
        KeyCodes.KEY_1 -> "1"
        KeyCodes.KEY_2 -> "2"
        KeyCodes.KEY_3 -> "3"
        KeyCodes.KEY_4 -> "4"
        KeyCodes.KEY_5 -> "5"
        KeyCodes.KEY_6 -> "6"
        KeyCodes.KEY_7 -> "7"
        KeyCodes.KEY_8 -> "8"
        KeyCodes.KEY_9 -> "9"
        KeyCodes.STAR -> "*"
        KeyCodes.POUND -> "#"
        else -> null
    }

    private fun Int.toDigitOrNull(): Int? = when (this) {
        KeyCodes.KEY_0 -> 0
        KeyCodes.KEY_1 -> 1
        KeyCodes.KEY_2 -> 2
        KeyCodes.KEY_3 -> 3
        KeyCodes.KEY_4 -> 4
        KeyCodes.KEY_5 -> 5
        KeyCodes.KEY_6 -> 6
        KeyCodes.KEY_7 -> 7
        KeyCodes.KEY_8 -> 8
        KeyCodes.KEY_9 -> 9
        else -> null
    }
}
