package com.android.liteime.input

class PressPatternRecognizer(
    private val doublePressWindowMs: Long = 280L,
    private val usesDoublePress: (Int) -> Boolean = { false },
) {
    private data class PendingPress(val keyCode: Int, val dueTime: Long)

    private val longPressKeys = mutableSetOf<Int>()
    private val pendingPresses = mutableMapOf<Int, PendingPress>()

    fun drainReady(now: Long): List<HardwareTrigger> {
        if (pendingPresses.isEmpty()) return emptyList()

        val ready = ArrayList<PendingPress>(pendingPresses.size)
        val iterator = pendingPresses.values.iterator()
        while (iterator.hasNext()) {
            val pendingPress = iterator.next()
            if (now >= pendingPress.dueTime) {
                ready += pendingPress
                iterator.remove()
            }
        }
        if (ready.isEmpty()) return emptyList()
        if (ready.size > 1) {
            ready.sortBy { it.dueTime }
        }
        return ready.map { pendingPress ->
            HardwareTrigger(pendingPress.keyCode, GestureType.PRESS)
        }
    }

    fun onKeyLongPress(keyCode: Int): HardwareTrigger? {
        pendingPresses.remove(keyCode)
        if (!longPressKeys.add(keyCode)) {
            return null
        }
        return HardwareTrigger(keyCode, GestureType.LONG_PRESS)
    }

    fun onKeyUp(keyCode: Int, eventTime: Long): HardwareTrigger? {
        if (longPressKeys.remove(keyCode)) {
            return HardwareTrigger(keyCode, GestureType.HOLD_RELEASE)
        }

        if (!usesDoublePress(keyCode)) {
            pendingPresses.remove(keyCode)
            return HardwareTrigger(keyCode, GestureType.PRESS)
        }

        val pending = pendingPresses[keyCode]
        return if (pending != null && eventTime <= pending.dueTime) {
            pendingPresses.remove(keyCode)
            HardwareTrigger(keyCode, GestureType.DOUBLE_PRESS)
        } else {
            pendingPresses[keyCode] = PendingPress(keyCode = keyCode, dueTime = eventTime + doublePressWindowMs)
            null
        }
    }

    fun clear() {
        longPressKeys.clear()
        pendingPresses.clear()
    }
}
