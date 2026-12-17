package com.leothefleo49.hushline.fixture

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Test-only direct-reply target: records the reply text sent through RemoteInput. */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val results = RemoteInput.getResultsFromIntent(intent)
        val text = results?.getCharSequence(KEY_REPLY_TEXT)?.toString().orEmpty()
        val id = intent.getIntExtra("notif_id", -1)
        Log.i(TAG, "REPLY_RECEIVED id=$id text=$text")
        context.getSharedPreferences("fixture", Context.MODE_PRIVATE).edit()
            .putString("last_reply", text)
            .putLong("last_reply_at", System.currentTimeMillis())
            .apply()
    }

    companion object {
        const val TAG = "HushFixture"
        const val KEY_REPLY_TEXT = "fixture_reply_text"
    }
}
