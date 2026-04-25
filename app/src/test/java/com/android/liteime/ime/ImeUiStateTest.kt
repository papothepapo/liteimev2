package com.android.liteime.ime

import com.android.liteime.stt.StreamingState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImeUiStateTest {
    @Test
    fun hidesPreviewBarWhileIdle() {
        assertFalse(ImeUiState().shouldShowPreviewBar())
    }

    @Test
    fun showsPreviewBarDuringComposition() {
        assertTrue(ImeUiState(rawSequence = "43556").shouldShowPreviewBar())
    }

    @Test
    fun showsPreviewBarWhilePanelIsOpen() {
        val state = ImeUiState(
            panelMode = PanelMode.Symbols(
                items = listOf(PanelItem(label = "@", value = "@")),
            ),
        )

        assertTrue(state.shouldShowPreviewBar())
    }

    @Test
    fun showsPreviewBarDuringDictation() {
        val state = ImeUiState(streamingState = StreamingState.Listening("hello"))

        assertTrue(state.shouldShowPreviewBar())
    }
}
