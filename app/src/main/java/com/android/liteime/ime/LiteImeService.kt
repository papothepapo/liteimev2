package com.android.liteime.ime

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.min

class LiteImeService : InputMethodService() {
    private val appContainer by lazy { (application as LiteImeApp).appContainer }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val typingEngine by lazy { T9TypingEngine(appContainer.lexiconRepository) }
    private val punctuationCycler = QuickPunctuationCycler()
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var emojiRecentRepository: EmojiRecentRepository
    private lateinit var speechTranscriber: SpeechTranscriber
    private lateinit var notificationHelper: StreamingNotificationHelper

    private lateinit var modeText: TextView
    private lateinit var streamBadgeText: TextView
    private lateinit var contentText: TextView
    private lateinit var hintText: TextView
    private var inputView: View? = null

    private var imeUiState = ImeUiState()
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
    }

    override fun onDestroy() {
        super.onDestroy()
        backspaceRepeater.stop()
        dictationController.close()
        notificationHelper.stop()
        speechTranscriber.close()
        serviceScope.cancel()
    }

    override fun onCreateInputView(): View {
        val view = LayoutInflater.from(this).inflate(R.layout.input_view, FrameLayout(this), false)
        inputView = view
        modeText = view.findViewById(R.id.modeText)
        streamBadgeText = view.findViewById(R.id.streamBadgeText)
        contentText = view.findViewById(R.id.contentText)
        hintText = view.findViewById(R.id.hintText)
        render()
        return view
    }

    override fun onStartInput(attribute: android.view.inputmethod.EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        dictationController.cancelIfNeeded()
        typingEngine.clear()
        recognizer.clear()
        backspaceRepeater.stop()
        punctuationCycler.reset()
        imeUiState = imeUiState.copy(panelMode = PanelMode.None)
        renderSnapshot(typingEngine.snapshot(editorContext()))
        syncInputViewVisibility()
    }

    override fun onStartInputView(attribute: android.view.inputmethod.EditorInfo?, restarting: Boolean) {
        super.onStartInputView(attribute, restarting)
        syncInputViewVisibility()
    }

    override fun onFinishInput() {
        dictationController.cancelIfNeeded()
        super.onFinishInput()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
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
        if (!typingEngine.hasComposition() || candidatesStart < 0 || candidatesEnd < 0) return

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
        if (shouldSkipKeyUpForImmediateDigit(keyCode) || shouldSkipKeyUpForDialerStyleKey(keyCode)) {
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
        typingEngine.clear()
        currentInputConnection?.finishComposingText()
        currentInputConnection?.commitText(literal, 1)
        renderSnapshot(typingEngine.snapshot(editorContext()))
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
        val shouldHandle = when (typingEngine.inputMode) {
            InputMode.PREDICTIVE_EN -> digit in 2..9
            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> digit in 2..9

            InputMode.NUMERIC -> digit in 0..9
        }
        if (!shouldHandle) return false

        val snapshot = typingEngine.onDigit(digit, event.eventTime, editorContext())
        punctuationCycler.reset()
        renderSnapshot(snapshot)
        return true
    }

    private fun shouldSkipKeyUpForImmediateDigit(keyCode: Int): Boolean {
        if (imeUiState.panelMode !is PanelMode.None || !hasEditableTextTarget() || prefersNativeKeyHandling()) {
            return false
        }

        val digit = keyCode.toDigitOrNull() ?: return false
        return when (typingEngine.inputMode) {
            InputMode.PREDICTIVE_EN,
            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> digit in 2..9

            InputMode.NUMERIC -> digit in 0..9
        }
    }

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

        val action = appContainer.actionDispatcher.resolveAction(trigger, activeKeymap)
        if (action == null) {
            if (trigger.gestureType == GestureType.LONG_PRESS && hasDictationReleaseBinding(trigger.keyCode)) {
                dictationController.start(
                    triggerKeyCode = trigger.keyCode,
                    canStart = !prefersNativeKeyHandling(),
                )
                return true
            }
            return handleNativeCommitTrigger(trigger) || handlePanelNavigation(trigger)
        }
        when (action) {
            ImeAction.INSERT_SPACE -> {
                commitCompositionIfPresent()
                currentInputConnection?.commitText(" ", 1)
                punctuationCycler.reset()
                renderSnapshot(typingEngine.snapshot(editorContext()))
            }

            ImeAction.INSERT_NEWLINE -> {
                commitCompositionIfPresent()
                currentInputConnection?.commitText("\n", 1)
                punctuationCycler.reset()
                renderSnapshot(typingEngine.snapshot(editorContext()))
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
                renderSnapshot(typingEngine.cycleMode(editorContext()))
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
                    renderSnapshot(typingEngine.selectNextSuggestion(editorContext()))
                } else {
                    shiftPanelSelection(1)
                }
            }

            ImeAction.PREVIOUS_CANDIDATE -> {
                if (imeUiState.panelMode is PanelMode.None) {
                    renderSnapshot(typingEngine.selectPreviousSuggestion(editorContext()))
                } else {
                    shiftPanelSelection(-1)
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
        val committed = typingEngine.commitCurrentSelection(editorContext()) ?: return false
        currentInputConnection?.commitText(committed, 1)
        renderSnapshot(typingEngine.snapshot(editorContext()))
        return true
    }

    private fun openSymbolsPanel() {
        imeUiState = imeUiState.copy(panelMode = PanelMode.Symbols(EmojiCatalog.symbols))
        render()
    }

    private fun openEmojiPanel() {
        serviceScope.launch(Dispatchers.IO) {
            val recent = emojiRecentRepository.recent(limit = 30)
            launch(Dispatchers.Main) {
                imeUiState = imeUiState.copy(panelMode = PanelMode.Emoji(EmojiCatalog.emojiPanel(recent)))
                render()
            }
        }
    }

    private fun shiftPanelSelection(delta: Int) {
        val panel = imeUiState.panelMode
        if (panel is PanelMode.None || panel.items.isEmpty()) return
        val nextIndex = (panel.selectedIndex + delta).mod(panel.items.size)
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
                emojiRecentRepository.record(item.value, System.currentTimeMillis())
            }
        }
        imeUiState = imeUiState.copy(panelMode = PanelMode.None)
        render()
    }

    private fun closePanel() {
        imeUiState = imeUiState.copy(panelMode = PanelMode.None)
        render()
    }

    private fun moveCursor(keyCode: Int) {
        finishActiveComposition()
        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun renderSnapshot(snapshot: CompositionSnapshot) {
        imeUiState = imeUiState.copy(
            inputMode = snapshot.inputMode,
            composingText = snapshot.composingText,
            rawSequence = snapshot.rawSequence,
            suggestions = snapshot.suggestions,
            selectedSuggestionIndex = snapshot.selectedIndex,
        )
        render()
    }

    private fun render() {
        syncInputViewVisibility()
        inputView?.visibility = if (shouldRenderPreviewBar()) View.VISIBLE else View.GONE
        if (!::modeText.isInitialized) return

        modeText.text = getString(R.string.mode_format, imeUiState.inputMode.label)
        renderStreamBadge()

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

        contentText.text = renderPrimaryLine()
        hintText.text = renderHintLine()
    }

    private fun renderPrimaryLine(): String {
        val transcript = when (val state = imeUiState.streamingState) {
            is StreamingState.Listening -> state.partialTranscript
            is StreamingState.Finalizing -> state.transcriptHint
            is StreamingState.FinalTranscript -> state.transcript
            else -> ""
        }.trim()
        if (transcript.isNotBlank()) {
            return transcript
        }

        return if (imeUiState.panelMode is PanelMode.None) {
            renderCandidates()
        } else {
            renderPanel()
        }
    }

    private fun renderHintLine(): String = when (val state = imeUiState.streamingState) {
        is StreamingState.Connecting -> getString(R.string.streaming_status_connecting)
        is StreamingState.Listening -> getString(R.string.streaming_hint_live)
        is StreamingState.Finalizing -> getString(R.string.streaming_status_finalizing)
        is StreamingState.FinalTranscript -> getString(R.string.streaming_status_sending)

        is StreamingState.Error -> state.message
        StreamingState.Idle -> {
            if (imeUiState.panelMode is PanelMode.None) {
                getString(R.string.panel_closed)
            } else {
                getString(R.string.overlay_hint)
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

    private fun renderCandidates(): String {
        if (imeUiState.suggestions.isEmpty()) return getString(R.string.candidates_empty)
        return renderSelectionWindow(
            items = imeUiState.suggestions.map { it.text },
            selectedIndex = imeUiState.selectedSuggestionIndex,
            maxVisibleItems = 4,
        )
    }

    private fun renderPanel(): String {
        val panel = imeUiState.panelMode
        if (panel is PanelMode.None) return getString(R.string.panel_closed)
        return renderSelectionWindow(
            items = panel.items.map { it.label },
            selectedIndex = panel.selectedIndex,
            maxVisibleItems = if (panel is PanelMode.Emoji) 6 else 8,
        )
    }

    private fun editorContext(): EditorContext =
        EditorContext(
            textBeforeCursor = currentInputConnection?.getTextBeforeCursor(64, 0)?.toString().orEmpty(),
        )

    private fun syncInputViewVisibility() {
        if (shouldShowInputViewForTarget()) {
            requestShowInputView()
        } else if (isInputViewShown) {
            requestHideSelf(0)
        }
    }

    private fun shouldRenderPreviewBar(): Boolean =
        hasPreviewableTextTarget() && imeUiState.shouldShowPreviewBar()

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
        imeUiState.panelMode !is PanelMode.None || typingEngine.hasComposition()

    private fun isPanelNavigationKey(keyCode: Int): Boolean =
        imeUiState.panelMode !is PanelMode.None &&
            (keyCode == KeyCodes.DPAD_LEFT ||
                keyCode == KeyCodes.DPAD_RIGHT ||
                keyCode == KeyCodes.BACK)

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
            KeyCodes.DPAD_LEFT -> shiftPanelSelection(-1)
            KeyCodes.DPAD_RIGHT -> shiftPanelSelection(1)
            KeyCodes.BACK -> closePanel()
            else -> return false
        }
        return true
    }

    private fun renderSelectionWindow(
        items: List<String>,
        selectedIndex: Int,
        maxVisibleItems: Int,
    ): String {
        if (items.isEmpty()) return ""
        val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)
        val visibleCount = maxVisibleItems.coerceAtLeast(1)
        val maxStart = (items.size - visibleCount).coerceAtLeast(0)
        val start = (safeIndex - visibleCount / 2).coerceIn(0, maxStart)
        val end = min(items.size, start + visibleCount)
        val body = items.subList(start, end).mapIndexed { offset, item ->
            if (start + offset == safeIndex) {
                "[$item]"
            } else {
                item
            }
        }.joinToString(" ")
        val prefix = if (start > 0) "< " else ""
        val suffix = if (end < items.size) " >" else ""
        return "${safeIndex + 1}/${items.size} $prefix$body$suffix".trim()
    }

    private fun performBackspace() {
        if (typingEngine.hasComposition()) {
            renderSnapshot(typingEngine.onBackspace(editorContext()))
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
        if (!typingEngine.hasComposition()) {
            currentInputConnection?.finishComposingText()
            return false
        }
        currentInputConnection?.finishComposingText()
        typingEngine.clear()
        punctuationCycler.reset()
        renderSnapshot(typingEngine.snapshot(editorContext()))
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
