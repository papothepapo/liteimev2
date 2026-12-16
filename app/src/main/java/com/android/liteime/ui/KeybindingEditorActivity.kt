package com.android.liteime.ui

import android.os.Bundle
import android.view.KeyEvent
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.android.liteime.LiteImeApp
import com.android.liteime.R
import com.android.liteime.input.GestureType
import com.android.liteime.input.HardwareTrigger
import com.android.liteime.input.ImeAction
import com.android.liteime.input.KeyBinding
import com.android.liteime.input.KeymapProfile
import com.android.liteime.input.SupportedKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class KeybindingEditorActivity : AppCompatActivity() {
    private val appContainer by lazy { (application as LiteImeApp).appContainer }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var adapter: KeyBindingAdapter
    private lateinit var statusText: TextView
    private var activeKeymap: KeymapProfile? = null
    private var pendingAction: ImeAction? = null
    private var pendingGesture: GestureType? = null
    private var remappableKeys: Set<Int> = emptySet()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_keybinding_editor)

        statusText = findViewById(R.id.keybindingStatus)
        adapter = KeyBindingAdapter { action ->
            showGestureChooser(action)
        }

        findViewById<RecyclerView>(R.id.keybindingList).apply {
            layoutManager = LinearLayoutManager(this@KeybindingEditorActivity)
            adapter = this@KeybindingEditorActivity.adapter
            requestFocus()
        }

        findViewById<android.widget.Button>(R.id.restoreDefaultsButton).setOnClickListener {
            restoreDefaults()
        }

        scope.launch {
            val volumeKeysDetected = appContainer.settingsRepository.areVolumeKeysDetected()
            remappableKeys = SupportedKeys.remappableKeys(volumeKeysDetected).toSet()
            val keymap = appContainer.keymapRepository.getActiveKeymap()
            activeKeymap = keymap
            adapter.submit(keymap)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (pendingAction != null && pendingGesture != null) {
            return when (event.action) {
                KeyEvent.ACTION_DOWN -> true
                KeyEvent.ACTION_UP -> handlePendingBindingKey(event.keyCode)
                else -> true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun showGestureChooser(action: ImeAction) {
        val values = arrayOf(
            GestureType.PRESS,
            GestureType.LONG_PRESS,
            GestureType.DOUBLE_PRESS,
            GestureType.HOLD_RELEASE,
        )
        val labels = values.map { KeyBindingLabels.gestureLabel(this, it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.binding_choose_gesture, KeyBindingLabels.actionLabel(this, action)))
            .setItems(labels) { _, which ->
                pendingAction = action
                pendingGesture = values[which]
                statusText.text = getString(
                    R.string.binding_waiting_for_key,
                    KeyBindingLabels.actionLabel(this, action),
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun maybeSaveBinding(binding: KeyBinding) {
        val keymap = activeKeymap ?: return
        val conflict = appContainer.actionDispatcher.detectConflict(binding, keymap)
        if (conflict != null) {
            AlertDialog.Builder(this)
                .setTitle(R.string.binding_conflict_title)
                .setMessage(
                    getString(
                        R.string.binding_conflict_message,
                        KeyBindingLabels.actionLabel(this, conflict.action),
                    ),
                )
                .setPositiveButton(R.string.binding_replace) { _, _ ->
                    saveBinding(binding)
                }
                .setNegativeButton(android.R.string.cancel) { _, _ ->
                    clearPendingBinding()
                }
                .show()
        } else {
            saveBinding(binding)
        }
    }

    private fun handlePendingBindingKey(keyCode: Int): Boolean {
        if (keyCode !in remappableKeys) {
            statusText.text = getString(R.string.binding_key_not_supported)
            clearPendingBinding()
            return true
        }

        val action = pendingAction ?: return true
        val gesture = pendingGesture ?: return true
        val binding = KeyBinding(action = action, trigger = HardwareTrigger(keyCode, gesture))
        maybeSaveBinding(binding)
        return true
    }

    private fun saveBinding(binding: KeyBinding) {
        val keymap = activeKeymap ?: return
        val updated = appContainer.actionDispatcher.upsertBinding(binding, keymap)
        activeKeymap = updated
        scope.launch {
            appContainer.keymapRepository.saveActiveKeymap(updated)
            adapter.submit(updated)
            statusText.text = getString(R.string.binding_saved)
            clearPendingBinding()
        }
    }

    private fun clearPendingBinding() {
        pendingAction = null
        pendingGesture = null
    }

    private fun restoreDefaults() {
        scope.launch {
            val defaults = appContainer.keymapRepository.getFactoryKeymap()
            appContainer.keymapRepository.saveActiveKeymap(defaults)
            activeKeymap = defaults
            adapter.submit(defaults)
            statusText.text = getString(R.string.binding_restored_defaults)
            clearPendingBinding()
        }
    }
}

