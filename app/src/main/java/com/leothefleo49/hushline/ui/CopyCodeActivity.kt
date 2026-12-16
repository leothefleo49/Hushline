package com.leothefleo49.hushline.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Toast

/** Invisible activity launched from the silent code card: copies the code while Hushline has window focus. */
class CopyCodeActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val code = intent.getStringExtra(EXTRA_CODE)
        if (!code.isNullOrBlank()) {
            runCatching {
                val cm = getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("Verification code", code))
            }
            Toast.makeText(this, "Code $code copied", Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    companion object {
        const val EXTRA_CODE = "code"
    }
}
