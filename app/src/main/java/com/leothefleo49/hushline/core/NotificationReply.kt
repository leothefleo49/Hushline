package com.leothefleo49.hushline.core

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** A direct-reply action parsed from a source notification. Only lives in memory for the current post. */
class ReplyTarget(
    val actionTitle: String,
    val pendingIntent: PendingIntent,
    val remoteInputs: Array<RemoteInput>,
)

/**
 * Sends quick replies through the source app's own RemoteInput action — no SMS permission, no
 * background activity, and no guessing about recipients. If a notification has no free-form
 * direct-reply action, the action reports failure instead of doing anything risky.
 */
object NotificationReply {

    fun findTarget(notification: Notification): ReplyTarget? {
        val actions = notification.actions ?: return null
        val candidates = mutableListOf<ReplyTarget>()
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val pi = action.actionIntent ?: continue
            val usable = inputs.filter { it.resultKey != null && it.allowFreeFormInput }
            if (usable.isEmpty()) continue
            candidates += ReplyTarget(action.title?.toString().orEmpty(), pi, usable.toTypedArray())
        }
        return candidates.firstOrNull { it.actionTitle.contains("reply", ignoreCase = true) } ?: candidates.firstOrNull()
    }

    fun send(context: Context, target: ReplyTarget, text: String): Result<Unit> = runCatching {
        val results = Bundle()
        for (input in target.remoteInputs) {
            results.putCharSequence(input.resultKey, text)
        }
        val fillIn = Intent()
        RemoteInput.addResultsToIntent(target.remoteInputs, fillIn, results)
        target.pendingIntent.send(context, 0, fillIn)
    }
}
