package com.leothefleo49.hushline.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.provider.Settings

object NotificationChannels {
    const val MIRROR = "hush_mirror"
    const val SUMMARY = "hush_live_summary"
    const val UPDATES = "hush_updates"
    const val DIGEST = "hush_digest"
    const val OTP = "hush_otp"
    const val ALERT_ALARM = "hush_alert_alarm"
    const val ALERT_CHIME = "hush_alert_chime"
    const val ALERT_SILENT = "hush_alert_silent"

    fun ensure(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        val mirror = NotificationChannel(MIRROR, "Silent copies", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Muted, redacted, and restored notifications kept quietly in your shade."
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        val otp = NotificationChannel(OTP, "Verification code cards", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Silent tap-to-copy cards for extracted verification codes."
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        val summary = NotificationChannel(SUMMARY, "Live summaries", NotificationManager.IMPORTANCE_LOW).apply {
            description = "One live, silent grouped card collecting matching notifications with counts and types."
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        val updates = NotificationChannel(UPDATES, "App updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "One notification when a new Hushline build from GitHub has been downloaded and verified."
            setSound(null, null)
            enableVibration(false)
            setShowBadge(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        val digest = NotificationChannel(DIGEST, "Digests", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Batched summaries released when a compress-and-batch rule finishes."
            setShowBadge(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        val alertAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: Settings.System.DEFAULT_ALARM_ALERT_URI
        val alarm = NotificationChannel(ALERT_ALARM, "Urgent alerts · alarm sound", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "High-priority Hushline alerts and reminders with an alarm tone."
            setSound(alarmSound, alertAttrs)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 500, 250, 500)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        val chime = NotificationChannel(ALERT_CHIME, "Urgent alerts · chime", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "High-priority Hushline alerts and reminders with a notification chime."
            setSound(Settings.System.DEFAULT_NOTIFICATION_URI, AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 150, 250)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        val silent = NotificationChannel(ALERT_SILENT, "Urgent alerts · popup only", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "High-priority Hushline alerts that pop up silently."
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannels(listOf(mirror, summary, updates, otp, digest, alarm, chime, silent))
    }
}
