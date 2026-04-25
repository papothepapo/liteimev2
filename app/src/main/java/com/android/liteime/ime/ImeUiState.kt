package com.android.liteime.ime

import com.android.liteime.stt.StreamingState
import com.android.liteime.typing.InputMode
import com.android.liteime.typing.Suggestion

data class ImeUiState(
    val inputMode: InputMode = InputMode.PREDICTIVE_EN,
    val composingText: String = "",
    val rawSequence: String = "",
    val suggestions: List<Suggestion> = emptyList(),
    val selectedSuggestionIndex: Int = 0,
    val panelMode: PanelMode = PanelMode.None,
    val streamingState: StreamingState = StreamingState.Idle,
) {
    fun shouldShowPreviewBar(): Boolean =
        rawSequence.isNotBlank() ||
            panelMode !is PanelMode.None ||
            streamingState !is StreamingState.Idle
}
