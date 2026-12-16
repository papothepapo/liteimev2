package com.android.liteime.ui

import android.os.Bundle
import android.view.inputmethod.InputMethodManager
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import com.android.liteime.R

class DebugComposeActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_debug_compose)

        val input = findViewById<EditText>(R.id.debugEditText)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        input.showSoftInputOnFocus = false
        input.requestFocus()

        findViewById<Button>(R.id.showKeyboardButton).setOnClickListener {
            getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
        }
    }

    override fun onResume() {
        super.onResume()
        findViewById<EditText>(R.id.debugEditText).requestFocus()
    }
}


