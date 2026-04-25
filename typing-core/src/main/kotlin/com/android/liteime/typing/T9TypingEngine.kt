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

    override fun snapshot(context: EditorContext): CompositionSnapshot {
        val suggestions = when (inputMode) {
            InputMode.PREDICTIVE_EN -> lexiconRepository.suggestionsForSequence(
                sequence = predictiveDigits.toString(),
                context = context,
            )
            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> {
                val current = currentMultiTapText(context)
                if (current.isBlank()) emptyList() else listOf(Suggestion(current, score = 1))
            }

            InputMode.NUMERIC -> {
                val current = predictiveDigits.toString()
                if (current.isBlank()) emptyList() else listOf(Suggestion(current, score = 1))
            }
        }
        val composing = when (inputMode) {
            InputMode.PREDICTIVE_EN -> suggestions.getOrNull(selectedSuggestionIndex)?.text.orEmpty()
            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> currentMultiTapText(context)

            InputMode.NUMERIC -> predictiveDigits.toString()
        }
        val safeIndex = selectedSuggestionIndex.coerceIn(0, suggestions.lastIndex.coerceAtLeast(0))
        return CompositionSnapshot(
            inputMode = inputMode,
            composingText = composing,
            rawSequence = currentRawSequence(),
            suggestions = suggestions,
            selectedIndex = safeIndex,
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
        return snapshot(context)
    }

    override fun selectNextSuggestion(context: EditorContext): CompositionSnapshot {
        val suggestions = snapshot(context).suggestions
        if (suggestions.isNotEmpty()) {
            selectedSuggestionIndex = (selectedSuggestionIndex + 1) % suggestions.size
        }
        return snapshot(context)
    }

    override fun selectPreviousSuggestion(context: EditorContext): CompositionSnapshot {
        val suggestions = snapshot(context).suggestions
        if (suggestions.isNotEmpty()) {
            selectedSuggestionIndex = if (selectedSuggestionIndex == 0) suggestions.lastIndex else selectedSuggestionIndex - 1
        }
        return snapshot(context)
    }

    override fun commitCurrentSelection(context: EditorContext): String? {
        return when (inputMode) {
            InputMode.PREDICTIVE_EN -> {
                val snapshot = snapshot(context)
                val selected = snapshot.suggestions.getOrNull(selectedSuggestionIndex)?.text
                    ?: predictiveDigits.toString().takeIf { it.isNotBlank() }
                if (!selected.isNullOrBlank()) {
                    lexiconRepository.recordAcceptedWord(selected)
                }
                clear()
                selected
            }

            InputMode.MULTITAP_UPPER,
            InputMode.MULTITAP_LOWER,
            -> {
                val text = currentMultiTapText(context).takeIf { it.isNotBlank() }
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
