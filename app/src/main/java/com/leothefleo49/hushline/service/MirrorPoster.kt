package com.leothefleo49.hushline.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.util.LruCache
import androidx.core.app.NotificationCompat
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.DigestRecord
import com.leothefleo49.hushline.core.LiveSummaryFormat
import com.leothefleo49.hushline.core.LogEvent
import com.leothefleo49.hushline.ui.CopyCodeActivity
import com.leothefleo49.hushline.ui.MainActivity

/** In-memory cache of original notification content PendingIntents, used when a mirror or alert is tapped. */
object ContentIntentCache {
    private val cache = LruCache<Long, PendingIntent>(40)

    fun put(eventId: Long, pendingIntent: PendingIntent?) {
        if (eventId <= 0 || pendingIntent == null) return
        runCatching { cache.put(eventId, pendingIntent) }
    }

    fun send(eventId: Long): Boolean {
        val pi = cache.get(eventId) ?: return false
        return runCatching { pi.send(); true }.getOrDefault(false)
    }
}

/** Builds and posts Hushline's own notifications: silent copies, code cards, digests, and urgent alerts. */
object MirrorPoster {
    const val ACTION_MIRROR_OPEN = "com.leothefleo49.hushline.action.MIRROR_OPEN"
    const val ACTION_MIRROR_DISMISS = "com.leothefleo49.hushline.action.MIRROR_DISMISS"
    const val ACTION_OPEN_ALERT = "com.leothefleo49.hushline.action.OPEN_ALERT"
    const val ACTION_DISMISS_ALERT = "com.leothefleo49.hushline.action.DISMISS_ALERT"
    const val ACTION_STOP_REMINDER = "com.leothefleo49.hushline.action.STOP_REMINDER"
    const val ACTION_DISMISS_DIGEST = "com.leothefleo49.hushline.action.DISMISS_DIGEST"
    const val ACTION_SUMMARY_CLEAR = "com.leothefleo49.hushline.action.SUMMARY_CLEAR"

    const val EXTRA_EVENT_ID = "event_id"
    const val EXTRA_ALERT_ID = "alert_id"
    const val EXTRA_DIGEST_ID = "digest_id"
    const val EXTRA_PKG = "pkg"
    const val EXTRA_MIRROR_ID = "mirror_id"
    const val EXTRA_DIGEST_NOTIFICATION_ID = "digest_notification_id"

    const val EXTRA_OPEN_TAB = "open_tab"
    const val EXTRA_OPEN_CHIP = "open_chip"
    const val EXTRA_OPEN_SUMMARY_RULE = "open_summary_rule"
    const val EXTRA_OPEN_SUMMARY_NAME = "open_summary_name"
    const val EXTRA_SUMMARY_RULE_ID = "summary_rule_id"
    const val EXTRA_SUMMARY_NOTIFICATION_ID = "summary_notification_id"

    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    fun mirrorIdFor(eventId: Long): Int = 500_000 + ((eventId % 400_000L).toInt())
    fun alertIdFor(eventId: Long): Int = 900_000 + ((eventId % 90_000L).toInt())
    fun otpIdFor(eventId: Long): Int = 300_000 + ((eventId % 90_000L).toInt())
    fun digestNotificationIdFor(digestId: String): Int = 400_000 + (kotlin.math.abs(digestId.hashCode()) % 90_000)
    fun summaryNotificationIdFor(ruleId: Long): Int = 600_000 + ((ruleId % 90_000L).toInt())

    private fun requestCode(eventId: Long, salt: Int): Int = ((eventId * 31L + salt) and 0x7FFFFFFFL).toInt()

    private fun canNotify(context: Context): Boolean =
        runCatching { androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)

    /**
     * Re-posts the original notification as a silent Hushline copy that opens the source app when tapped.
     * Returns the Hushline notification id, or null if notifications are disabled or posting failed.
     */
    fun postMirror(
        context: Context,
        eventId: Long,
        pkg: String,
        appLabel: String,
        originalTitle: String,
        originalBody: String,
        postedAt: Long,
        redacted: Boolean,
        redactTitle: Boolean,
        restored: Boolean,
        originalPendingIntent: PendingIntent? = null,
    ): Int? {
        if (!canNotify(context)) return null
        runCatching { NotificationChannels.ensure(context) }
        val id = mirrorIdFor(eventId)
        ContentIntentCache.put(eventId, originalPendingIntent)
        val openIntent = Intent(context, HushActionReceiver::class.java).apply {
            action = ACTION_MIRROR_OPEN
            putExtra(EXTRA_EVENT_ID, eventId)
            putExtra(EXTRA_PKG, pkg)
            putExtra(EXTRA_MIRROR_ID, id)
        }
        val dismissIntent = Intent(context, HushActionReceiver::class.java).apply {
            action = ACTION_MIRROR_DISMISS
            putExtra(EXTRA_EVENT_ID, eventId)
            putExtra(EXTRA_MIRROR_ID, id)
        }
        val openPi = PendingIntent.getBroadcast(context, requestCode(eventId, 1), openIntent, FLAGS)
        val dismissPi = PendingIntent.getBroadcast(context, requestCode(eventId, 2), dismissIntent, FLAGS)

        val shownTitle = if (redacted && redactTitle) "Hidden notification"
        else originalTitle.ifBlank { originalBody.take(60).ifBlank { "Notification" } }
        val shownBody = if (redacted) "Content hidden by Hushline. Tap to open."
        else originalBody.ifBlank { "Tap to open" }
        val prefix = when {
            redacted -> "Redacted"
            restored -> "Restored"
            else -> "Muted"
        }
        val titleText = if (appLabel.isBlank() || shownTitle.startsWith(appLabel)) shownTitle else "$appLabel · $shownTitle"
        val builder = Notification.Builder(context, NotificationChannels.MIRROR)
            .setSmallIcon(R.drawable.ic_stat_hush)
            .setContentTitle(titleText)
            .setContentText(shownBody)
            .setStyle(Notification.BigTextStyle().bigText(shownBody))
            .setSubText("Hushline · $prefix")
            .setWhen(if (postedAt > 0) postedAt else System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(openPi)
            .addAction(0, "Open", openPi)
            .addAction(0, "Dismiss", dismissPi)
            .setDeleteIntent(dismissPi)
        return try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return null
            nm.notify(id, builder.build())
            id
        } catch (_: Exception) {
            null
        }
    }

    fun postOtpCard(context: Context, eventId: Long, appLabel: String, code: String): Int? {
        if (!canNotify(context)) return null
        runCatching { NotificationChannels.ensure(context) }
        val id = otpIdFor(eventId)
        val copyIntent = Intent(context, CopyCodeActivity::class.java).apply {
            putExtra(CopyCodeActivity.EXTRA_CODE, code)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(context, requestCode(eventId, 3), copyIntent, FLAGS)
        val builder = Notification.Builder(context, NotificationChannels.OTP)
            .setSmallIcon(R.drawable.ic_stat_hush)
            .setContentTitle("Verification code · $appLabel")
            .setContentText("Code: $code — tap to copy")
            .setStyle(Notification.BigTextStyle().bigText("Verification code: $code\nTap to copy. Hushline does not store the code in its log."))
            .setSubText("Hushline · kept quiet")
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(pi)
            .addAction(0, "Copy code", pi)
        return try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return null
            nm.notify(id, builder.build())
            id
        } catch (_: Exception) {
            null
        }
    }

    fun postAlert(
        context: Context,
        eventId: Long,
        appLabel: String,
        originalTitle: String,
        originalBody: String,
        sound: String,
        reminder: Boolean,
        ruleName: String,
        isRepeat: Boolean = false,
    ): Boolean {
        if (!canNotify(context)) return false
        runCatching { NotificationChannels.ensure(context) }
        val alertId = alertIdFor(eventId)
        val channel = channelForSound(context, sound)
        val openIntent = Intent(context, HushActionReceiver::class.java).apply {
            action = ACTION_OPEN_ALERT
            putExtra(EXTRA_EVENT_ID, eventId)
            putExtra(EXTRA_ALERT_ID, alertId)
        }
        val dismissIntent = Intent(context, HushActionReceiver::class.java).apply {
            action = ACTION_DISMISS_ALERT
            putExtra(EXTRA_EVENT_ID, eventId)
            putExtra(EXTRA_ALERT_ID, alertId)
        }
        val stopIntent = Intent(context, HushActionReceiver::class.java).apply {
            action = ACTION_STOP_REMINDER
            putExtra(EXTRA_EVENT_ID, eventId)
            putExtra(EXTRA_ALERT_ID, alertId)
        }
        val openPi = PendingIntent.getBroadcast(context, requestCode(eventId, 4), openIntent, FLAGS)
        val dismissPi = PendingIntent.getBroadcast(context, requestCode(eventId, 5), dismissIntent, FLAGS)
        val stopPi = PendingIntent.getBroadcast(context, requestCode(eventId, 6), stopIntent, FLAGS)
        val heading = when {
            reminder && isRepeat -> "Reminder · $appLabel"
            reminder -> "Reminder started · $appLabel"
            else -> "Hushline alert · $appLabel"
        }
        val body = listOf(originalTitle, originalBody).filter { it.isNotBlank() }.joinToString(" — ").ifBlank { "Open Hushline for details" }
        val sub = "Hushline · ${if (reminder) "reminder" else "urgent alert"}" +
            (if (ruleName.isNotBlank()) " · ${ruleName.take(22)}" else "")
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_hush)
            .setContentTitle(heading)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setSubText(sub.take(60))
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(openPi)
            .addAction(0, "Open", openPi)
            .addAction(0, "Dismiss", dismissPi)
            .setDeleteIntent(stopPi)
        return try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return false
            // Re-post so a repeat reminder alerts again even if the previous alert is still visible.
            if (isRepeat) nm.cancel(alertId)
            nm.notify(alertId, builder.build())
            true
        } catch (_: Exception) {
            false
        }
    }

    fun postDigest(context: Context, digest: DigestRecord, events: List<LogEvent>): Int? {
        if (!canNotify(context)) return null
        if (events.isEmpty()) return null
        runCatching { NotificationChannels.ensure(context) }
        val id = digestNotificationIdFor(digest.id)
        val maxLines = 30
        val lines = events.take(maxLines).joinToString("\n") { e ->
            val title = e.title.take(70).ifBlank { e.appLabel }
            val body = e.displayBody.replace('\n', ' ').take(120)
            "• ${e.appLabel}: $title" + if (body.isNotBlank()) " — $body" else ""
        } + if (events.size > maxLines) "\n+ ${events.size - maxLines} more in Hushline" else ""
        val summary = events.takeLast(1).firstOrNull()?.let { "${it.appLabel}: ${it.title.ifBlank { it.displayBody }}" } ?: ""
        val openIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_OPEN_TAB, "log")
            putExtra(EXTRA_OPEN_CHIP, "digest")
            putExtra(EXTRA_DIGEST_ID, digest.id)
        }
        val openPi = PendingIntent.getActivity(context, digest.id.hashCode(), openIntent, FLAGS)
        val dismissIntent = Intent(context, HushActionReceiver::class.java).apply {
            action = ACTION_DISMISS_DIGEST
            putExtra(EXTRA_DIGEST_NOTIFICATION_ID, id)
            putExtra(EXTRA_DIGEST_ID, digest.id)
        }
        val dismissPi = PendingIntent.getBroadcast(context, digest.id.hashCode() xor 0x2A2A, dismissIntent, FLAGS)
        val title = "Hushline digest · ${events.size} held quiet"
        val builder = Notification.Builder(context, NotificationChannels.DIGEST)
            .setSmallIcon(R.drawable.ic_stat_hush)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(Notification.BigTextStyle().bigText(lines))
            .setSubText((digest.ruleName.ifBlank { "Compressed notifications" }).take(60))
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setNumber(events.size)
            .setContentIntent(openPi)
            .addAction(0, "View log", openPi)
            .addAction(0, "Dismiss", dismissPi)
        return try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return null
            nm.notify(id, builder.build())
            id
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Live grouped summary: one silent, ongoing notification showing how many matching notifications are
     * collected, which types they are, and the latest items. Tapping opens the filtered summary list in the app.
     */
    fun postLiveSummary(context: Context, ruleId: Long, ruleName: String, events: List<LogEvent>): Int? {
        if (!canNotify(context) || events.isEmpty()) return null
        runCatching { NotificationChannels.ensure(context) }
        val id = summaryNotificationIdFor(ruleId)
        val breakdownShort = LiveSummaryFormat.shortBreakdown(events)
        val lines = LiveSummaryFormat.lines(events)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_OPEN_TAB, "log")
            putExtra(EXTRA_OPEN_SUMMARY_RULE, ruleId)
            putExtra(EXTRA_OPEN_SUMMARY_NAME, ruleName)
        }
        val openPi = PendingIntent.getActivity(context, requestCode(ruleId, 21), openIntent, FLAGS)
        val clearIntent = Intent(context, HushActionReceiver::class.java).apply {
            action = ACTION_SUMMARY_CLEAR
            putExtra(EXTRA_SUMMARY_RULE_ID, ruleId)
            putExtra(EXTRA_SUMMARY_NOTIFICATION_ID, id)
        }
        val clearPi = PendingIntent.getBroadcast(context, requestCode(ruleId, 22), clearIntent, FLAGS)
        val title = LiveSummaryFormat.title(events.size)
        val builder = Notification.Builder(context, NotificationChannels.SUMMARY)
            .setSmallIcon(R.drawable.ic_stat_hush)
            .setContentTitle(title)
            .setContentText(breakdownShort)
            .setStyle(Notification.BigTextStyle().bigText(lines))
            .setSubText(ruleName.take(52).ifBlank { "Live summary" })
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(openPi)
            .addAction(0, "Open summary", openPi)
            .addAction(0, "Clear", clearPi)
            .setDeleteIntent(clearPi)
        return try {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return null
            nm.notify(id, builder.build())
            id
        } catch (_: Exception) {
            null
        }
    }

    fun cancel(context: Context, id: Int) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(id) }
    }

    /** Maps a rule's alertSound setting to a channel, creating a per-URI HIGH channel for custom sounds. */
    private fun channelForSound(context: Context, sound: String): String {
        if (!sound.startsWith("custom:")) {
            return when (sound) {
                "chime" -> NotificationChannels.ALERT_CHIME
                "silent" -> NotificationChannels.ALERT_SILENT
                else -> NotificationChannels.ALERT_ALARM
            }
        }
        val uriStr = sound.removePrefix("custom:").trim()
        if (uriStr.isEmpty()) return NotificationChannels.ALERT_ALARM
        val nm = context.getSystemService(NotificationManager::class.java) ?: return NotificationChannels.ALERT_ALARM
        val id = "hush_alert_custom_" + Integer.toHexString(uriStr.hashCode())
        if (nm.getNotificationChannel(id) == null) {
            val created = runCatching {
                val ch = NotificationChannel(id, "Urgent alerts · custom sound", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "High-priority Hushline alerts with a custom sound chosen in a rule."
                    setSound(
                        Uri.parse(uriStr),
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 500, 250, 500)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
                nm.createNotificationChannel(ch)
                ch
            }.getOrNull()
            if (created == null) return NotificationChannels.ALERT_ALARM
        }
        return id
    }
}
