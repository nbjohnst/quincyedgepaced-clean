package com.example.quincyedgepaced.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.quincyedgepaced.MainActivity

/**
 * Minimal placeholder SetupActivity.
 * You can later add sign-in, permission education, etc.
 */
class SetupActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No UI for now; just forward to MainActivity.
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
