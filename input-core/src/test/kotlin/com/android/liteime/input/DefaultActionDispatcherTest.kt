package com.android.liteime.input

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DefaultActionDispatcherTest {
    private val dispatcher = DefaultActionDispatcher()

    @Test
    fun resolvesBoundAction() {
        val profile = DefaultKeymaps.factoryDefault()

        val resolved = dispatcher.resolveAction(
            trigger = HardwareTrigger(KeyCodes.POUND, GestureType.PRESS),
            keymap = profile,
        )

        assertEquals(ImeAction.CYCLE_MODE, resolved)
    }

    @Test
    fun detectsTriggerConflict() {
        val profile = DefaultKeymaps.factoryDefault()
        val conflict = dispatcher.detectConflict(
            binding = KeyBinding(
                action = ImeAction.OPEN_SYMBOLS,
                trigger = HardwareTrigger(KeyCodes.POUND, GestureType.PRESS),
            ),
            keymap = profile,
        )

        assertNotNull(conflict)
        assertEquals(ImeAction.CYCLE_MODE, conflict.action)
    }

    @Test
    fun upsertReplacesExistingBinding() {
        val profile = DefaultKeymaps.factoryDefault()
        val updated = dispatcher.upsertBinding(
            binding = KeyBinding(
                action = ImeAction.CYCLE_MODE,
                trigger = HardwareTrigger(KeyCodes.SOFT_LEFT, GestureType.PRESS),
            ),
            keymap = profile,
        )

        assertEquals(
            ImeAction.CYCLE_MODE,
            dispatcher.resolveAction(HardwareTrigger(KeyCodes.SOFT_LEFT, GestureType.PRESS), updated),
        )
        assertNull(dispatcher.resolveAction(HardwareTrigger(KeyCodes.POUND, GestureType.PRESS), updated))
    }

    @Test
    fun leavesNavigationKeysDeviceNativeByDefault() {
        val profile = DefaultKeymaps.factoryDefault()

        assertNull(dispatcher.resolveAction(HardwareTrigger(KeyCodes.BACK, GestureType.PRESS), profile))
        assertNull(dispatcher.resolveAction(HardwareTrigger(KeyCodes.DPAD_LEFT, GestureType.PRESS), profile))
        assertNull(dispatcher.resolveAction(HardwareTrigger(KeyCodes.DPAD_RIGHT, GestureType.PRESS), profile))
        assertNull(dispatcher.resolveAction(HardwareTrigger(KeyCodes.DPAD_CENTER, GestureType.PRESS), profile))
    }
}
