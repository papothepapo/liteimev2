package com.android.liteime.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.android.liteime.LiteImeApp
import com.android.liteime.R
import com.android.liteime.ime.LiteImeService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private val appContainer by lazy { (application as LiteImeApp).appContainer }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var versionTapCount = 0

    private lateinit var advancedButton: Button
    private lateinit var imeEnabledStatusView: TextView
    private lateinit var imeSelectedStatusView: TextView
    private lateinit var advancedUnlockStatusView: TextView
    private lateinit var permissionStatusView: TextView
    private lateinit var versionView: TextView

    private val micPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionStatusView.text = if (granted) {
            getString(R.string.permission_microphone_granted)
        } else {
            getString(R.string.permission_microphone_denied)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        advancedButton = findViewById(R.id.advancedButton)
        imeEnabledStatusView = findViewById(R.id.imeEnabledStatus)
        imeSelectedStatusView = findViewById(R.id.imeSelectedStatus)
        advancedUnlockStatusView = findViewById(R.id.advancedUnlockStatus)
        permissionStatusView = findViewById(R.id.permissionStatus)
        versionView = findViewById(R.id.versionView)

        findViewById<Button>(R.id.openImeSettingsButton).setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        findViewById<Button>(R.id.showImePickerButton).setOnClickListener {
            getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
        }
        findViewById<Button>(R.id.keybindingButton).setOnClickListener {
            startActivity(Intent(this, KeybindingEditorActivity::class.java))
        }
        findViewById<Button>(R.id.debugButton).setOnClickListener {
            startActivity(Intent(this, DebugComposeActivity::class.java))
        }
        findViewById<Button>(R.id.requestMicButton).setOnClickListener {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
        advancedButton.setOnClickListener {
            startActivity(Intent(this, AdvancedSettingsActivity::class.java))
        }
        versionView.setOnClickListener {
            versionTapCount += 1
            if (versionTapCount >= 7) {
                scope.launch {
                    appContainer.settingsRepository.setAdvancedUnlocked(true)
                    bindAdvancedVisibility()
                }
            }
        }

        syncMicrophonePermissionStatus()
        syncInputMethodStatus()
        scope.launch {
            bindAdvancedVisibility()
        }
    }

    override fun onResume() {
        super.onResume()
        syncMicrophonePermissionStatus()
        syncInputMethodStatus()
        scope.launch { bindAdvancedVisibility() }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private suspend fun bindAdvancedVisibility() {
        val unlocked = appContainer.settingsRepository.isAdvancedUnlocked()
        advancedButton.isEnabled = unlocked
        advancedButton.alpha = if (unlocked) 1f else 0.4f
        advancedUnlockStatusView.text = getString(
            if (unlocked) R.string.main_deepgram_unlocked else R.string.main_deepgram_locked,
        )
    }

    private fun syncMicrophonePermissionStatus() {
        permissionStatusView.text = if (hasMicrophonePermission()) {
            getString(R.string.permission_microphone_granted)
        } else {
            getString(R.string.permission_status_default)
        }
    }

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun syncInputMethodStatus() {
        val component = ComponentName(this, LiteImeService::class.java)
        val identifiers = setOf(
            component.flattenToString(),
            component.flattenToShortString(),
        )
        val enabledMethods = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_INPUT_METHODS,
        ).orEmpty().split(':').filter { it.isNotBlank() }
        val enabled = enabledMethods.any { it in identifiers }
        val selectedId = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
        )
        val selected = selectedId != null && selectedId in identifiers
        imeEnabledStatusView.text = getString(
            if (enabled) R.string.main_ime_enabled else R.string.main_ime_disabled,
        )
        imeSelectedStatusView.text = getString(
            if (selected) R.string.main_ime_selected else R.string.main_ime_not_selected,
        )
    }
}

