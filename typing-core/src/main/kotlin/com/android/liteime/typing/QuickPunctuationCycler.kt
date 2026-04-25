package com.android.liteime.typing

class QuickPunctuationCycler(
    private val cycle: List<String> = listOf(".", ",", "?", "!", "'"),
    private val cycleWindowMs: Long = 900L,
) {
    data class Emission(
        val text: String,
        val replaceCount: Int,
    )

    private var lastIndex = -1
    private var lastTimestamp = 0L

    fun next(now: Long): Emission {
        val shouldCycle = now - lastTimestamp <= cycleWindowMs && lastIndex >= 0
        lastIndex = if (shouldCycle) {
            (lastIndex + 1) % cycle.size
        } else {
            0
        }
        lastTimestamp = now
        return Emission(text = cycle[lastIndex], replaceCount = if (shouldCycle) 1 else 0)
    }

    fun reset() {
        lastIndex = -1
        lastTimestamp = 0L
    }
}

