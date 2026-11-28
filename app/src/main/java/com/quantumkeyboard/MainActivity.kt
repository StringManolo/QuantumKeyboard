package com.quantumkeyboard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** Setup screen only: enable the keyboard, pick it, try it. */
class MainActivity : AppCompatActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.activity_main)

    findViewById<Button>(R.id.btn_enable).setOnClickListener {
      startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
    }
    findViewById<Button>(R.id.btn_pick).setOnClickListener {
      val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
      imm.showInputMethodPicker()
    }
    findViewById<Button>(R.id.btn_clear).setOnClickListener {
      WordStore.get(this).clear()
      Toast.makeText(this, R.string.history_cleared, Toast.LENGTH_SHORT).show()
    }
  }
}
