package com.leothefleo49.hushline.service

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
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
    private data class Extended(
        val at: Long,
        val wifiSsid: String,
        val latitude: Double?,
        val longitude: Double?,
    )

    @Volatile
    private var extendedCache: Extended? = null

    private fun hasLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Reads current Wi-Fi name, connected audio-device names, and last location (if permitted). */
    @Suppress("DEPRECATION")
    fun readExtendedNow(context: Context, now: Long = System.currentTimeMillis()): DeviceContext {
        val power = context.getSystemService(PowerManager::class.java)
        val screenOn = runCatching { power?.isInteractive ?: true }.getOrDefault(true)
        val charging = runCatching { context.getSystemService(BatteryManager::class.java)?.isCharging ?: false }.getOrDefault(false)
        var headphones = false
        val audioNames = mutableListOf<String>()
        runCatching {
            val am = context.getSystemService(AudioManager::class.java) ?: return@runCatching
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            for (device in outputs) {
                val headset = device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                if (headset) headphones = true
                if (device.type in setOf(
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
                        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                        AudioDeviceInfo.TYPE_USB_HEADSET
                    )
                ) {
                    val prod = device.productName?.toString()?.trim().orEmpty()
                    if (prod.isNotBlank() && prod !in audioNames) audioNames += prod
                }
            }
        }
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

        var ssid = ""
        var lat: Double? = null
        var lon: Double? = null
        if (hasLocationPermission(context)) {
            ssid = runCatching {
                val cm = context.getSystemService(ConnectivityManager::class.java)
                val wm = context.applicationContext.getSystemService(WifiManager::class.java)
                val rawTransport = if (Build.VERSION.SDK_INT >= 29) {
                    (cm?.getNetworkCapabilities(cm.activeNetwork)?.transportInfo as? WifiInfo)?.ssid
                } else null
                val rawLegacy = runCatching { wm?.connectionInfo?.ssid }.getOrNull()
                val raw = listOf(rawTransport, rawLegacy)
                    .firstOrNull { !it.isNullOrBlank() && !it.contains("<unknown", ignoreCase = true) }
                if (raw.isNullOrBlank()) "" else raw.trim('"')
            }.getOrDefault("")
            runCatching {
                val lm = context.getSystemService(LocationManager::class.java)
                var best: android.location.Location? = null
                if (lm != null) {
                    for (p in lm.getProviders(true)) {
                        val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
                        if (best == null || loc.time > best.time) best = loc
                    }
                }
                if (best != null && best.latitude in -90.0..90.0 && best.longitude in -180.0..180.0) {
                    lat = best.latitude
                    lon = best.longitude
                }
            }
        }
        val ext = Extended(now, ssid, lat, lon)
        extendedCache = ext
        return DeviceContext(
            now = now, screenOn = screenOn, charging = charging, headphones = headphones, network = network,
            wifiSsid = ssid, audioDeviceName = audioNames.joinToString(" | "),
            latitude = lat, longitude = lon,
        )
    }

    /**
     * Fast snapshot for the listener. Extended signals (Wi-Fi name + location) are cached for 20 s so the
     * latency-critical cancel path never pays for a location/Wi-Fi lookup on every notification.
     */
    fun read(context: Context, now: Long): DeviceContext {
        val power = context.getSystemService(PowerManager::class.java)
        val screenOn = runCatching { power?.isInteractive ?: true }.getOrDefault(true)
        val charging = runCatching { context.getSystemService(BatteryManager::class.java)?.isCharging ?: false }.getOrDefault(false)
        var headphones = false
        val audioNames = mutableListOf<String>()
        runCatching {
            val am = context.getSystemService(AudioManager::class.java) ?: return@runCatching
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            for (device in outputs) {
                val headset = device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                if (headset) headphones = true
                if (device.type in setOf(
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
                        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                        AudioDeviceInfo.TYPE_USB_HEADSET
                    )
                ) {
                    val prod = device.productName?.toString()?.trim().orEmpty()
                    if (prod.isNotBlank() && prod !in audioNames) audioNames += prod
                }
            }
        }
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
        val cached = extendedCache
        val ext = if (cached != null && now - cached.at in 0..20_000L) cached else {
            if (hasLocationPermission(context)) {
                runCatching { readExtendedNow(context, now) }.getOrNull()?.let {
                    Extended(now, it.wifiSsid, it.latitude, it.longitude)
                } ?: Extended(now, "", null, null)
            } else Extended(now, "", null, null)
        }
        return DeviceContext(
            now = now, screenOn = screenOn, charging = charging, headphones = headphones, network = network,
            wifiSsid = ext.wifiSsid, audioDeviceName = audioNames.joinToString(" | "),
            latitude = ext.latitude, longitude = ext.longitude,
        )
    }
}

object LiveSummaryManager {
    /** Rebuilds (or cancels, when empty) the live grouped notification for a rule. Caller on a background thread. */
    fun refresh(app: HushApp, ruleId: Long, ruleName: String = ""): Int? {
        val events = runCatching { app.db.getActiveSummaryEvents(ruleId) }.getOrDefault(emptyList())
        if (events.isEmpty()) {
            MirrorPoster.cancel(app, MirrorPoster.summaryNotificationIdFor(ruleId))
            return null
        }
        val name = ruleName.ifBlank { app.db.getSummaryRuleName(ruleId) }
        return MirrorPoster.postLiveSummary(app, ruleId, name.ifBlank { "Live summary" }, events)
    }

    /** Called from listener-connect, boot, and app resume so active summaries survive process death/reboot. */
    fun refreshAll(app: HushApp) {
        for (rid in runCatching { app.db.getActiveSummaryRuleIds() }.getOrDefault(emptyList())) {
            runCatching { refresh(app, rid) }
        }
    }

    fun add(app: HushApp, eventId: Long, ruleId: Long, ruleName: String, now: Long): Int? {
        app.db.addSummaryItem(eventId, ruleId, ruleName, now)
        return refresh(app, ruleId, ruleName)
    }

    fun clear(app: HushApp, ruleId: Long) {
        app.db.clearSummaryItems(ruleId, System.currentTimeMillis())
        MirrorPoster.cancel(app, MirrorPoster.summaryNotificationIdFor(ruleId))
        ChangeBus.notifyChanged()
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
        val trigger = when {
            app.prefs.isPaused(now) -> maxOf(next, app.prefs.pauseUntil + 1_000L)
            next <= now -> now + RETRY_DELAY_MS
            else -> next
        }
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
        val trigger = when {
            app.prefs.isPaused(now) -> maxOf(next, app.prefs.pauseUntil + 1_000L)
            next <= now -> now + 30_000L
            else -> next
        }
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
        // While paused, scheduled digests wait and are rescheduled for pause end (unless explicitly released).
        if (onlyId == null && app.prefs.isPaused(now)) {
            runCatching { AlarmScheduler.scheduleNextDigest(app, now) }
            return 0
        }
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
        if (app.prefs.isPaused(now)) {
            val resumeAt = app.prefs.pauseUntil + 5_000L
            for (r in app.db.getDueReminders(now)) app.db.updateReminderNext(r.eventId, resumeAt)
            runCatching { AlarmScheduler.scheduleNextReminder(app, now) }
            return 0
        }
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
