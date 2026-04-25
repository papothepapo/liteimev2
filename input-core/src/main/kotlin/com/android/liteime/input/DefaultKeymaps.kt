package com.android.liteime.input

object DefaultKeymaps {
    fun factoryDefault(): KeymapProfile =
        KeymapProfile(
            name = "Device default",
            bindings = listOf(
                KeyBinding(ImeAction.QUICK_PUNCTUATION, HardwareTrigger(KeyCodes.KEY_1, GestureType.PRESS)),
                KeyBinding(ImeAction.INSERT_SPACE, HardwareTrigger(KeyCodes.KEY_0, GestureType.PRESS)),
                KeyBinding(ImeAction.INSERT_NEWLINE, HardwareTrigger(KeyCodes.KEY_0, GestureType.LONG_PRESS)),
                KeyBinding(ImeAction.OPEN_SYMBOLS, HardwareTrigger(KeyCodes.STAR, GestureType.PRESS)),
                KeyBinding(ImeAction.OPEN_EMOJI_RECENTS, HardwareTrigger(KeyCodes.STAR, GestureType.LONG_PRESS)),
                KeyBinding(ImeAction.CYCLE_MODE, HardwareTrigger(KeyCodes.POUND, GestureType.PRESS)),
                KeyBinding(ImeAction.START_DICTATION_HOLD, HardwareTrigger(KeyCodes.POUND, GestureType.LONG_PRESS)),
                KeyBinding(ImeAction.BACKSPACE, HardwareTrigger(KeyCodes.DEL, GestureType.PRESS)),
            ),
        )
}
