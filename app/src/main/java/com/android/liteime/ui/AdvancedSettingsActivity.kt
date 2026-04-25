package com.android.liteime.ui

import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.android.liteime.LiteImeApp
import com.android.liteime.R
import com.android.liteime.stt.DeepgramApiKeyParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AdvancedSettingsActivity : AppCompatActivity() {
    private val appContainer by lazy { (application as LiteImeApp).appContainer }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var apiKeyInput: EditText
    private lateinit var statusView: TextView

    private val importApiKeyLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        scope.launch {
            val importedKey = withContext(Dispatchers.IO) {
                runCatching { readApiKeyFromFile(uri) }.getOrNull()
            }
            if (importedKey.isNullOrBlank()) {
                statusView.text = getString(R.string.advanced_import_failed)
                return@launch
            }
            appContainer.settingsRepository.saveDeepgramApiKey(importedKey)
            apiKeyInput.setText(importedKey)
            apiKeyInput.setSelection(importedKey.length)
            statusView.text = getString(R.string.advanced_imported)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_advanced_settings)

        apiKeyInput = findViewById(R.id.apiKeyInput)
        statusView = findViewById(R.id.advancedStatus)

        scope.launch {
            apiKeyInput.setText(appContainer.settingsRepository.getDeepgramApiKey())
        }

        findViewById<Button>(R.id.saveApiKeyButton).setOnClickListener {
            scope.launch {
                appContainer.settingsRepository.saveDeepgramApiKey(apiKeyInput.text.toString())
                statusView.text = getString(R.string.advanced_saved)
            }
        }

        findViewById<Button>(R.id.importApiKeyButton).setOnClickListener {
            importApiKeyLauncher.launch(arrayOf("text/plain", "text/*"))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    private fun readApiKeyFromFile(uri: Uri): String? =
        contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            DeepgramApiKeyParser.extractFromText(reader.readText())
        }
}
