package com.android.liteime.typing

class T9TypingEngine(
    private val lexiconRepository: LexiconRepository,
    private val multiTapTimeoutMs: Long = 1_000L,
) : TypingEngine {
    override var inputMode: InputMode = InputMode.PREDICTIVE_EN
        private set

    private val predictiveDigits = StringBuilder()
    private val committedMultiTap = StringBuilder()
    private var activeMultiTapDigit: Int? = null
    private var activeMultiTapIndex: Int = 0
    private var activeMultiTapTimestamp: Long = 0L
    private var selectedSuggestionIndex: Int = 0
    private var compositionContext: EditorContext? = null

    override fun snapshot(context: EditorContext): CompositionSnapshot {
        return buildSnapshot(
            context = context,
            suggestions = suggestionsFor(context),
        )
    }

    override fun cycleMode(context: EditorContext): CompositionSnapshot {
        commitCurrentSelection(context)
        clear()
        inputMode = inputMode.next()
        selectedSuggestionIndex = 0
        return snapshot(context)
    }

    override fun onDigit(digit: Int, eventTime: Long, context: EditorContext): CompositionSnapshot {
        if (canStartCompositionWith(digit)) {
            captureCompositionContext(context)
        }
        when (inputMode) {
            InputMode.PREDICTIVE_EN -> {
                if (digit in 2..9) {
                    predictiveDigits.append(digit)
                    selectedSuggestionIndex = 0
                }
            }
            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> handleMultiTap(digit, eventTime)

            InputMode.NUMERIC -> {
                if (digit in 0..9) {
                    predictiveDigits.append(digit)
                }
            }
        }
        return snapshot(context)
    }

    private fun suggestionsFor(context: EditorContext): List<Suggestion> = when (inputMode) {
        InputMode.PREDICTIVE_EN -> lexiconRepository.suggestionsForSequence(
            sequence = predictiveDigits.toString(),
            context = effectiveContext(context),
        )

        InputMode.MULTITAP_UPPER,
        InputMode.MULTITAP_LOWER,
        -> {
            val current = currentMultiTapText(effectiveContext(context))
            if (current.isBlank()) emptyList() else listOf(Suggestion(current, score = 1))
        }

        InputMode.NUMERIC -> {
            val current = predictiveDigits.toString()
            if (current.isBlank()) emptyList() else listOf(Suggestion(current, score = 1))
        }
    }

    private fun buildSnapshot(
        context: EditorContext,
        suggestions: List<Suggestion>,
    ): CompositionSnapshot {
        val safeIndex = selectedSuggestionIndex.coerceIn(0, suggestions.lastIndex.coerceAtLeast(0))
        val composing = when (inputMode) {
            InputMode.PREDICTIVE_EN -> suggestions.getOrNull(safeIndex)?.text
                ?: predictiveDigits.toString()

            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> currentMultiTapText(effectiveContext(context))

            InputMode.NUMERIC -> predictiveDigits.toString()
        }
        return CompositionSnapshot(
            inputMode = inputMode,
            composingText = composing,
            rawSequence = currentRawSequence(),
            suggestions = suggestions,
            selectedIndex = safeIndex,
        )
    }

    private fun canStartCompositionWith(digit: Int): Boolean = when (inputMode) {
        InputMode.PREDICTIVE_EN,
        InputMode.MULTITAP_UPPER,
        InputMode.MULTITAP_LOWER,
        -> digit in 2..9

        InputMode.NUMERIC -> digit in 0..9
    }

    private fun captureCompositionContext(context: EditorContext) {
        if (!hasComposition()) {
            compositionContext = context
        }
    }

    private fun effectiveContext(context: EditorContext): EditorContext = compositionContext ?: context

    override fun onBackspace(context: EditorContext): CompositionSnapshot {
        when (inputMode) {
            InputMode.PREDICTIVE_EN,
            InputMode.NUMERIC,
            -> if (predictiveDigits.isNotEmpty()) {
                predictiveDigits.deleteCharAt(predictiveDigits.lastIndex)
                selectedSuggestionIndex = 0
            }

            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> {
                if (activeMultiTapDigit != null) {
                    activeMultiTapDigit = null
                } else if (committedMultiTap.isNotEmpty()) {
                    committedMultiTap.deleteCharAt(committedMultiTap.lastIndex)
                }
            }
        }
        if (!hasComposition()) compositionContext = null
        return snapshot(context)
    }

    override fun selectNextSuggestion(context: EditorContext): CompositionSnapshot {
        val suggestions = suggestionsFor(context)
        if (suggestions.isNotEmpty()) {
            selectedSuggestionIndex = (selectedSuggestionIndex + 1) % suggestions.size
        }
        return buildSnapshot(context, suggestions)
    }

    override fun selectPreviousSuggestion(context: EditorContext): CompositionSnapshot {
        val suggestions = suggestionsFor(context)
        if (suggestions.isNotEmpty()) {
            selectedSuggestionIndex = if (selectedSuggestionIndex == 0) suggestions.lastIndex else selectedSuggestionIndex - 1
        }
        return buildSnapshot(context, suggestions)
    }

    override fun commitCurrentSelection(context: EditorContext): String? {
        return when (inputMode) {
            InputMode.PREDICTIVE_EN -> {
                val suggestions = suggestionsFor(context)
                val safeIndex = selectedSuggestionIndex.coerceIn(0, suggestions.lastIndex.coerceAtLeast(0))
                val selected = suggestions.getOrNull(safeIndex)?.text
                val fallback = predictiveDigits.toString().takeIf { it.isNotBlank() }
                if (!selected.isNullOrBlank()) {
                    lexiconRepository.recordAcceptedWord(selected)
                }
                clear()
                selected ?: fallback
            }

            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> {
                val text = currentMultiTapText(effectiveContext(context)).takeIf { it.isNotBlank() }
                if (!text.isNullOrBlank()) {
                    lexiconRepository.recordAcceptedWord(text)
                }
                clear()
                text
            }

            InputMode.NUMERIC -> {
                val value = predictiveDigits.toString().takeIf { it.isNotBlank() }
                clear()
                value
            }
        }
    }

    override fun hasComposition(): Boolean = currentRawSequence().isNotBlank()

    override fun clear() {
        predictiveDigits.clear()
        committedMultiTap.clear()
        activeMultiTapDigit = null
        activeMultiTapIndex = 0
        activeMultiTapTimestamp = 0L
        selectedSuggestionIndex = 0
        compositionContext = null
    }

    private fun currentRawSequence(): String = when (inputMode) {
        InputMode.PREDICTIVE_EN,
        InputMode.NUMERIC,
        -> predictiveDigits.toString()

        InputMode.MULTITAP_UPPER,
        InputMode.MULTITAP_LOWER,
        -> currentMultiTapText(EditorContext())
    }

    private fun handleMultiTap(digit: Int, eventTime: Long) {
        val letters = T9Keypad.digitToLetters[digit] ?: return
        val canCycle = activeMultiTapDigit == digit && eventTime - activeMultiTapTimestamp <= multiTapTimeoutMs
        if (canCycle) {
            activeMultiTapIndex = (activeMultiTapIndex + 1) % letters.length
        } else {
            flushMultiTapSelection()
            activeMultiTapDigit = digit
            activeMultiTapIndex = 0
        }
        activeMultiTapTimestamp = eventTime
    }

    private fun flushMultiTapSelection() {
        val selection = activeMultiTapSelection() ?: return
        committedMultiTap.append(selection)
        activeMultiTapDigit = null
        activeMultiTapIndex = 0
        activeMultiTapTimestamp = 0L
    }

    private fun currentMultiTapText(context: EditorContext): String {
        val active = activeMultiTapSelection().orEmpty()
        val base = committedMultiTap.toString() + active
        return when (inputMode) {
            InputMode.MULTITAP_UPPER -> base.uppercase()
            InputMode.MULTITAP_LOWER -> base.lowercase()
            InputMode.PREDICTIVE_EN -> {
                if (context.textBeforeCursor.isBlank()) base.replaceFirstChar { it.titlecase() } else base
            }

            InputMode.NUMERIC -> base
        }
    }

    private fun activeMultiTapSelection(): String? {
        val digit = activeMultiTapDigit ?: return null
        val letters = T9Keypad.digitToLetters[digit] ?: return null
        val char = letters[activeMultiTapIndex]
        return char.toString()
    }
}

