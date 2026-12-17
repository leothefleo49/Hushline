package com.leothefleo49.hushline.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import com.leothefleo49.hushline.ChangeBus
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.core.Outcomes
import com.leothefleo49.hushline.core.UserActions
import com.leothefleo49.hushline.ui.MainActivity

class HushActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = HushApp.get(context)
        val action = intent.action ?: return
        val eventId = intent.getLongExtra(MirrorPoster.EXTRA_EVENT_ID, 0L)
        val mirrorId = intent.getIntExtra(MirrorPoster.EXTRA_MIRROR_ID, if (eventId > 0) MirrorPoster.mirrorIdFor(eventId) else 0)
        val alertId = intent.getIntExtra(MirrorPoster.EXTRA_ALERT_ID, if (eventId > 0) MirrorPoster.alertIdFor(eventId) else 0)

        when (action) {
            MirrorPoster.ACTION_MIRROR_DISMISS -> {
                MirrorPoster.cancel(context, mirrorId)
                val pending = goAsync()
                app.io.execute {
                    runCatching { recordMirrorOutcome(app, eventId, opened = false) }
                    pending.finish()
                }
            }
            MirrorPoster.ACTION_MIRROR_OPEN -> {
                MirrorPoster.cancel(context, mirrorId)
                openSource(context, app, eventId, intent.getStringExtra(MirrorPoster.EXTRA_PKG))
                val pending = goAsync()
                app.io.execute {
                    runCatching { recordMirrorOutcome(app, eventId, opened = true) }
                    ChangeBus.notifyChanged()
                    pending.finish()
                }
            }
            MirrorPoster.ACTION_OPEN_ALERT -> {
                MirrorPoster.cancel(context, alertId)
                openSource(context, app, eventId, null)
                val pending = goAsync()
                app.io.execute {
                    runCatching {
                        ReminderManager.stop(app, eventId, cancelAlert = false, markEventStopped = false)
                        val event = app.db.getEvent(eventId)
                        if (event != null) {
                            recordOpen(app, event)
                            ChangeBus.notifyChanged()
                        }
                    }
                    pending.finish()
                }
            }
            MirrorPoster.ACTION_DISMISS_ALERT -> {
                MirrorPoster.cancel(context, alertId)
                val pending = goAsync()
                app.io.execute {
                    runCatching { ReminderManager.stop(app, eventId, cancelAlert = false, markEventStopped = true) }
                    pending.finish()
                }
            }
            MirrorPoster.ACTION_STOP_REMINDER -> {
                val pending = goAsync()
                app.io.execute {
                    runCatching { ReminderManager.stop(app, eventId, cancelAlert = false, markEventStopped = true) }
                    pending.finish()
                }
            }
            MirrorPoster.ACTION_DISMISS_DIGEST -> {
                val nid = intent.getIntExtra(MirrorPoster.EXTRA_DIGEST_NOTIFICATION_ID, 0)
                if (nid != 0) MirrorPoster.cancel(context, nid)
            }
            MirrorPoster.ACTION_SUMMARY_CLEAR -> {
                val ruleId = intent.getLongExtra(MirrorPoster.EXTRA_SUMMARY_RULE_ID, 0L)
                val nid = intent.getIntExtra(MirrorPoster.EXTRA_SUMMARY_NOTIFICATION_ID, 0)
                if (nid != 0) MirrorPoster.cancel(context, nid)
                if (ruleId > 0L) {
                    val pending = goAsync()
                    app.io.execute {
                        runCatching { LiveSummaryManager.clear(app, ruleId) }
                        pending.finish()
                    }
                }
            }
        }
    }

    private fun openSource(context: Context, app: HushApp, eventId: Long, pkgHint: String?) {
        // Prefer the original app's own content PendingIntent while it is cached in memory.
        if (eventId > 0 && ContentIntentCache.send(eventId)) return
        val event = if (eventId > 0) runCatching { app.db.getEvent(eventId) }.getOrNull() else null
        val pkg = event?.pkg ?: pkgHint
        val launch = pkg?.let { app.appInfo.launchIntent(it) }
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(launch) }
        } else {
            val fallback = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("open_event", eventId)
            }
            runCatching { context.startActivity(fallback) }
        }
    }

    private fun recordMirrorOutcome(app: HushApp, eventId: Long, opened: Boolean) {
        val event = app.db.getEvent(eventId) ?: return
        if (event.userAction == UserActions.OPENED) return
        if (!opened && event.userAction == UserActions.DISMISSED) return
        val now = System.currentTimeMillis()
        if (opened) {
            app.db.updateEvent(eventId, ContentValues().apply {
                put("user_action", UserActions.OPENED)
                put("removed_at", now)
            })
            app.habits.recordEngaged(event.pkg, hourOf(event.postedAt))
            if (app.prefs.personalizationEnabled) app.engine.updateRankerFromEvent(event, engaged = true)
        } else {
            app.db.updateEvent(eventId, ContentValues().apply {
                put("user_action", UserActions.DISMISSED)
                put("removed_at", now)
            })
            app.habits.recordIgnored(event.pkg, hourOf(event.postedAt))
            if (app.prefs.personalizationEnabled) app.engine.updateRankerFromEvent(event, engaged = false)
        }
    }

    private fun recordOpen(app: HushApp, event: com.leothefleo49.hushline.core.LogEvent) {
        if (event.userAction == UserActions.OPENED) return
        app.db.updateEvent(event.id, ContentValues().apply {
            put("user_action", UserActions.OPENED)
            put("removed_at", System.currentTimeMillis())
        })
        app.habits.recordEngaged(event.pkg, hourOf(event.postedAt))
        if (app.prefs.personalizationEnabled) app.engine.updateRankerFromEvent(event, engaged = true)
    }

    private fun hourOf(ts: Long): Int =
        java.util.Calendar.getInstance().apply { timeInMillis = if (ts > 0) ts else System.currentTimeMillis() }
            .get(java.util.Calendar.HOUR_OF_DAY)
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = HushApp.get(context)
        val pending = goAsync()
        val action = intent.action
        app.io.execute {
            runCatching {
                if (action == AlarmScheduler.ACTION_REMINDER_TICK) {
                    ReminderManager.fireDue(app)
                } else {
                    DigestManager.flushDue(app)
                }
            }
            pending.finish()
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = HushApp.get(context)
        val pending = goAsync()
        app.io.execute {
            runCatching { UpdateScheduler.sync(app) }
            runCatching { com.leothefleo49.hushline.data.DataSafety.autoBackupIfDue(app) }
            runCatching { AlarmScheduler.rescheduleAll(app) }
            runCatching { DigestManager.flushDue(app) }
            runCatching { LiveSummaryManager.refreshAll(app) }
            runCatching { UpdateManager.checkInBackground(app, manual = false) }
            pending.finish()
        }
    }
}
