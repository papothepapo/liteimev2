package com.android.liteime.ime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class BackspaceRepeater(
    private val scope: CoroutineScope,
    private val performBackspace: () -> Unit,
) {
    private var activeKeyCode: Int? = null
    private var repeatJob: Job? = null

    fun isReleaseFor(keyCode: Int): Boolean = activeKeyCode == keyCode

    fun start(keyCode: Int) {
        stop()
        activeKeyCode = keyCode
        performBackspace()
        repeatJob = scope.launch {
            delay(BACKSPACE_REPEAT_INITIAL_DELAY_MS)
            while (isActive && activeKeyCode == keyCode) {
                performBackspace()
                delay(BACKSPACE_REPEAT_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        activeKeyCode = null
        repeatJob?.cancel()
        repeatJob = null
    }

    companion object {
        private const val BACKSPACE_REPEAT_INITIAL_DELAY_MS = 80L
        private const val BACKSPACE_REPEAT_INTERVAL_MS = 45L
    }
}
