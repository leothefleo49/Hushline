package com.leothefleo49.hushline.service

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import com.leothefleo49.hushline.ChangeBus
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.core.DeviceContext
import com.leothefleo49.hushline.core.DigestRecord
import com.leothefleo49.hushline.core.LogEvent
import com.leothefleo49.hushline.core.NetworkCondition
import com.leothefleo49.hushline.core.Outcomes
import com.leothefleo49.hushline.core.ReminderRecord
import com.leothefleo49.hushline.core.Rule
import com.leothefleo49.hushline.core.RuleEngine
import java.util.UUID

object DeviceContextProvider {
    fun read(context: Context, now: Long): DeviceContext {
        val power = context.getSystemService(PowerManager::class.java)
        val screenOn = runCatching { power?.isInteractive ?: true }.getOrDefault(true)
        val battery = context.getSystemService(BatteryManager::class.java)
        val charging = runCatching { battery?.isCharging ?: false }.getOrDefault(false)
        val headphones = runCatching {
            val am = context.getSystemService(AudioManager::class.java) ?: return@runCatching false
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            outputs.any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
            }
        }.getOrDefault(false)
        val network = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val active = cm?.activeNetwork ?: return@runCatching NetworkCondition.OFFLINE
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching NetworkCondition.OTHER
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkCondition.WIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkCondition.CELLULAR
                else -> NetworkCondition.OTHER
            }
        }.getOrDefault(NetworkCondition.OTHER)
        return DeviceContext(now, screenOn, charging, headphones, network)
    }
}

object AlarmScheduler {
    const val ACTION_FLUSH_DIGESTS = "com.leothefleo49.hushline.action.FLUSH_DIGESTS"
    const val ACTION_REMINDER_TICK = "com.leothefleo49.hushline.action.REMINDER_TICK"
    private const val REQ_DIGEST = 9101
    private const val REQ_REMINDER = 9102
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    private const val RETRY_DELAY_MS = 15 * 60_000L

    private fun alarmIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(context, requestCode, intent, FLAGS)
    }

    fun canScheduleExact(context: Context): Boolean {
        val am = context.getSystemService(AlarmManager::class.java) ?: return false
        return android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
    }

    private fun setAlarm(context: Context, triggerAt: Long, action: String, requestCode: Int) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val at = maxOf(triggerAt, System.currentTimeMillis() + 1_000L)
        val pi = alarmIntent(context, action, requestCode)
        val exact = canScheduleExact(context)
        runCatching {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }.onFailure {
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
        }
    }

    private fun cancelAlarm(context: Context, action: String, requestCode: Int) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(alarmIntent(context, action, requestCode)) }
    }

    fun scheduleNextDigest(context: Context, now: Long = System.currentTimeMillis()) {
        val app = HushApp.get(context)
        val pending = app.db.getPendingDigests()
        if (pending.isEmpty()) {
            cancelAlarm(context, ACTION_FLUSH_DIGESTS, REQ_DIGEST)
            return
        }
        val next = pending.minOf { it.releaseAt }
        val trigger = if (next <= now) now + RETRY_DELAY_MS else next
        setAlarm(context, trigger, ACTION_FLUSH_DIGESTS, REQ_DIGEST)
    }

    fun scheduleNextReminder(context: Context, now: Long = System.currentTimeMillis()) {
        val app = HushApp.get(context)
        val active = app.db.getActiveReminders()
        if (active.isEmpty()) {
            cancelAlarm(context, ACTION_REMINDER_TICK, REQ_REMINDER)
            return
        }
        val next = active.minOf { it.nextAt }
        val trigger = if (next <= now) now + 30_000L else next
        setAlarm(context, trigger, ACTION_REMINDER_TICK, REQ_REMINDER)
    }

    fun rescheduleAll(context: Context) {
        runCatching { scheduleNextDigest(context) }
        runCatching { scheduleNextReminder(context) }
    }
}

object DigestManager {
    /**
     * Finds an open digest for this rule or creates one, returning (digestId, releaseAt).
     * Must be called on the IO executor (or from a background thread).
     */
    fun enqueue(app: HushApp, ruleId: Long?, ruleName: String, rule: Rule?, now: Long): Pair<String, Long> {
        val existing = app.db.getPendingDigests().firstOrNull { it.ruleId == ruleId && it.releaseAt > now - 60_000L }
        if (existing != null && existing.releaseAt > now) {
            // Join the existing batch. If the new notification would arrive after the current release,
            // the digest releases on the original schedule and this item is included in that release.
            return existing.id to existing.releaseAt
        }
        val id = "dig-" + UUID.randomUUID().toString().replace("-", "").take(10)
        val releaseAt = if (rule != null) RuleEngine.digestReleaseAt(rule, now) else now + 60 * 60_000L
        app.db.insertDigest(
            DigestRecord(
                id = id,
                ruleId = ruleId,
                ruleName = ruleName.ifBlank { "Compressed notifications" },
                createdAt = now,
                releaseAt = releaseAt,
                status = "PENDING",
                releasedAt = 0L,
            )
        )
        return id to releaseAt
    }

    /**
     * Releases due digests (or a specific one). Returns the number released.
     * Caller must be on a background thread.
     */
    fun flushDue(app: HushApp, now: Long = System.currentTimeMillis(), onlyId: String? = null, releaseAll: Boolean = false): Int {
        val list: List<DigestRecord> = when {
            onlyId != null -> listOfNotNull(app.db.getDigest(onlyId))
            releaseAll -> app.db.getPendingDigests()
            else -> app.db.getDueDigests(now)
        }
        var released = 0
        for (d in list) {
            if (d.status != "PENDING") continue
            val events = app.db.getEventsForBatch(d.id).filter { it.outcome == Outcomes.HELD }
            if (events.isEmpty()) {
                app.db.updateDigestStatus(d.id, "RELEASED", now)
                continue
            }
            val posted = MirrorPoster.postDigest(app, d, events)
            if (posted == null) {
                // Notifications are disabled or posting failed. Keep the digest pending and retry later.
                continue
            }
            app.db.markDigestReleased(d.id, now)
            app.db.updateDigestStatus(d.id, "RELEASED", now)
            released++
        }
        runCatching { AlarmScheduler.scheduleNextDigest(app, now) }
        if (released > 0) ChangeBus.notifyChanged()
        return released
    }
}

object ReminderManager {
    /** Posts the first urgent alert and schedules repeats. Returns true if the alert was posted. */
    fun start(
        app: HushApp,
        eventId: Long,
        key: String,
        pkg: String,
        appLabel: String,
        title: String,
        body: String,
        sound: String,
        ruleName: String,
        intervalMinutes: Int,
        now: Long,
    ): Boolean {
        val posted = MirrorPoster.postAlert(
            context = app, eventId = eventId, appLabel = appLabel, originalTitle = title,
            originalBody = body, sound = sound, reminder = true, ruleName = ruleName, isRepeat = false,
        )
        if (!posted) return false
        val record = ReminderRecord(
            eventId = eventId,
            notificationKey = key,
            pkg = pkg,
            alertId = MirrorPoster.alertIdFor(eventId),
            title = title,
            text = body,
            intervalMinutes = intervalMinutes.coerceIn(1, 1440),
            nextAt = now + intervalMinutes.coerceIn(1, 1440) * 60_000L,
            active = true,
            sound = sound,
            ruleName = ruleName,
        )
        app.db.upsertReminder(record)
        runCatching { AlarmScheduler.scheduleNextReminder(app) }
        return true
    }

    /** Re-alerts all due reminders. Caller must be on a background thread. */
    fun fireDue(app: HushApp, now: Long = System.currentTimeMillis()): Int {
        val due = app.db.getDueReminders(now)
        var fired = 0
        for (r in due) {
            val posted = MirrorPoster.postAlert(
                context = app, eventId = r.eventId, appLabel = app.appInfo.label(r.pkg),
                originalTitle = r.title, originalBody = r.text, sound = r.sound,
                reminder = true, ruleName = r.ruleName, isRepeat = true,
            )
            val next = if (posted) now + r.intervalMinutes.coerceIn(1, 1440) * 60_000L else now + 15 * 60_000L
            app.db.updateReminderNext(r.eventId, next)
            if (posted) fired++
        }
        runCatching { AlarmScheduler.scheduleNextReminder(app, now) }
        return fired
    }

    fun stop(app: HushApp, eventId: Long, cancelAlert: Boolean = true, markEventStopped: Boolean = true) {
        val reminder = app.db.getReminder(eventId)
        app.db.stopReminder(eventId)
        if (cancelAlert) {
            MirrorPoster.cancel(app, reminder?.alertId ?: MirrorPoster.alertIdFor(eventId))
        }
        if (markEventStopped) {
            val event = app.db.getEvent(eventId)
            if (event != null && event.outcome == Outcomes.ACTIVE) {
                app.db.updateEvent(eventId, android.content.ContentValues().apply { put("outcome", Outcomes.STOPPED) })
            }
        }
        runCatching { AlarmScheduler.scheduleNextReminder(app) }
        ChangeBus.notifyChanged()
    }

    fun stopByKey(app: HushApp, key: String, cancelAlert: Boolean = true) {
        val r = app.db.findReminderByKey(key) ?: return
        stop(app, r.eventId, cancelAlert = cancelAlert, markEventStopped = true)
    }
}
