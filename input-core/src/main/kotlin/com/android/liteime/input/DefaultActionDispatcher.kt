package com.android.liteime.input

class DefaultActionDispatcher : ActionDispatcher {
    private var indexedKeymap: KeymapProfile? = null
    private var actionByTrigger: Map<HardwareTrigger, ImeAction> = emptyMap()
    private var bindingByTrigger: Map<HardwareTrigger, KeyBinding> = emptyMap()

    override fun resolveAction(trigger: HardwareTrigger, keymap: KeymapProfile): ImeAction? {
        ensureIndex(keymap)
        return actionByTrigger[trigger]
    }

    override fun detectConflict(binding: KeyBinding, keymap: KeymapProfile): KeyBinding? {
        ensureIndex(keymap)
        val existing = bindingByTrigger[binding.trigger] ?: return null
        return existing.takeIf { it.action != binding.action }
    }

    override fun upsertBinding(binding: KeyBinding, keymap: KeymapProfile): KeymapProfile {
        val updated = keymap.bindings
            .filterNot { it.action == binding.action || it.trigger == binding.trigger }
            .plus(binding)
            .sortedBy { it.action.name }
        indexedKeymap = null
        actionByTrigger = emptyMap()
        bindingByTrigger = emptyMap()
        return keymap.copy(bindings = updated)
    }

    private fun ensureIndex(keymap: KeymapProfile) {
        if (indexedKeymap === keymap) return

        val nextActionByTrigger = HashMap<HardwareTrigger, ImeAction>(keymap.bindings.size)
        val nextBindingByTrigger = HashMap<HardwareTrigger, KeyBinding>(keymap.bindings.size)
        keymap.bindings.forEach { binding ->
            nextActionByTrigger[binding.trigger] = binding.action
            nextBindingByTrigger[binding.trigger] = binding
        }
        actionByTrigger = nextActionByTrigger
        bindingByTrigger = nextBindingByTrigger
        indexedKeymap = keymap
    }
}
