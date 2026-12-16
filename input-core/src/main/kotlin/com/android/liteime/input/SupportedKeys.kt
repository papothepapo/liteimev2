package com.android.liteime.input

object SupportedKeys {
    fun remappableKeys(@Suppress("UNUSED_PARAMETER") volumeKeysDetected: Boolean): List<Int> {
        return listOf(
            KeyCodes.KEY_0,
            KeyCodes.KEY_1,
            KeyCodes.STAR,
            KeyCodes.POUND,
            KeyCodes.DEL,
            KeyCodes.CALL,
            KeyCodes.SOFT_LEFT,
            KeyCodes.SOFT_RIGHT,
            KeyCodes.BACK,
            KeyCodes.DPAD_UP,
            KeyCodes.DPAD_DOWN,
            KeyCodes.DPAD_LEFT,
            KeyCodes.DPAD_RIGHT,
            KeyCodes.DPAD_CENTER,
            KeyCodes.VOLUME_UP,
            KeyCodes.VOLUME_DOWN,
            KeyCodes.ENTER,
            KeyCodes.NUMPAD_ENTER,
        )
    }
}
