package com.android.liteime.input

interface ActionDispatcher {
    fun resolveAction(trigger: HardwareTrigger, keymap: KeymapProfile): ImeAction?

    fun detectConflict(binding: KeyBinding, keymap: KeymapProfile): KeyBinding?

    fun upsertBinding(binding: KeyBinding, keymap: KeymapProfile): KeymapProfile
}

