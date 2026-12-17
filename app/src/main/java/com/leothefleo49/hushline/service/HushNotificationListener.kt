package com.leothefleo49.hushline.service

import android.app.NotificationChannel
import android.app.PendingIntent
import android.content.ContentValues
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.leothefleo49.hushline.ChangeBus
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.core.ActionType
import com.leothefleo49.hushline.core.AlertProfile
import com.leothefleo49.hushline.core.AutopilotLevels
import com.leothefleo49.hushline.core.CooldownTracker
import com.leothefleo49.hushline.core.Decisions
import com.leothefleo49.hushline.core.DeviceContext
import com.leothefleo49.hushline.core.LogEvent
import com.leothefleo49.hushline.core.MirrorMode
import com.leothefleo49.hushline.core.NotificationAnalysis
import com.leothefleo49.hushline.core.NotificationParser
import com.leothefleo49.hushline.core.NotificationReply
import com.leothefleo49.hushline.core.NotificationSnapshot
import com.leothefleo49.hushline.core.Outcomes
import com.leothefleo49.hushline.core.PlannedAction
import com.leothefleo49.hushline.core.ReplyTarget
import com.leothefleo49.hushline.core.Rule
import com.leothefleo49.hushline.core.RuleEngine
import com.leothefleo49.hushline.core.TimingPolicy
import com.leothefleo49.hushline.core.TimingVerdict
import com.leothefleo49.hushline.core.UserActions
import com.leothefleo49.hushline.core.VipGate
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

/**
 * The heart of Hushline.
 *
 * Latency design: parsing, routing, copying for context, neural scoring, rule matching and the cancel/snooze
 * binder call all happen synchronously in onNotificationPosted. Database writes, mirrors and notifications are
 * queued on a single IO thread immediately afterwards so the cancel call is never blocked by disk I/O.
 */
class HushNotificationListener : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())
    private val app: HushApp get() = HushApp.get(applicationContext)
    private val channelCache = ConcurrentHashMap<String, Pair<Long, List<NotificationChannel>>>()
    private val activeEvents = HashMap<String, ActiveEvent>() // touched only on app.io
    private val outstandingSnoozes = ConcurrentHashMap<String, Long>()

    @Volatile
    private var cooldownTracker: CooldownTracker? = null

    private data class ActiveEvent(
        val eventId: Long,
        val decision: String,
        val postTime: Long,
        val pkg: String,
        val hour: Int,
        val suppressExpected: Boolean,
        val retrySnoozeMs: Long = 0L,
    )

    override fun onCreate() {
        super.onCreate()
        cooldownTracker = CooldownTracker(app.prefs.loadCooldowns().toMutableMap()) { key, at ->
            app.prefs.saveCooldown(key, at)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        val a = app
        cooldownTracker = CooldownTracker(a.prefs.loadCooldowns().toMutableMap()) { key, at ->
            a.prefs.saveCooldown(key, at)
        }
        a.io.execute {
            runCatching { a.ruleStore.refresh() }
            runCatching { com.leothefleo49.hushline.data.DataSafety.autoBackupIfDue(a) }
            runCatching { a.runRetentionIfDue() }
            runCatching {
                outstandingSnoozes.clear()
                outstandingSnoozes.putAll(a.db.getOutstandingSnoozes())
            }
            runCatching { AlarmScheduler.rescheduleAll(a) }
            runCatching { DigestManager.flushDue(a) }
            runCatching { ReminderManager.fireDue(a) }
            runCatching { LiveSummaryManager.refreshAll(a) }
        }
        ChangeBus.notifyChanged()
    }

    override fun onListenerDisconnected() {
        connected = false
        ChangeBus.notifyChanged()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        connected = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        val callbackStart = System.currentTimeMillis()
        val t0 = System.nanoTime()
        val a = app
        if (sbn.packageName == packageName) return
        val snapshot: NotificationSnapshot = try {
            NotificationParser.parse(sbn, a.appInfo.label(sbn.packageName))
        } catch (_: Exception) {
            return
        }
        if (snapshot.isGroupSummary) return

        // The ranking map carries the effective channel (including user importance/sound overrides),
        // which is more accurate than raw notification flags. Fall back to the listener channel query.
        val effectiveChannel: NotificationChannel? = try {
            val ranking = Ranking()
            val fromRanking = if (rankingMap != null && rankingMap.getRanking(sbn.key, ranking)) ranking.channel else null
            fromRanking ?: channelsFor(sbn)?.firstOrNull { it.id == sbn.notification.channelId }
        } catch (_: Exception) {
            null
        }
        val profile: AlertProfile = try {
            NotificationParser.alertProfile(sbn.notification, effectiveChannel)
        } catch (_: Exception) {
            NotificationParser.alertProfile(sbn.notification, null as NotificationChannel?)
        }

        val screenOn = runCatching {
            getSystemService(PowerManager::class.java)?.isInteractive ?: true
        }.getOrDefault(true)
        val hour = Calendar.getInstance().apply { timeInMillis = callbackStart }.get(Calendar.HOUR_OF_DAY)
        val deviceCtx: DeviceContext = DeviceContextProvider.read(this, callbackStart)
        val analysis: NotificationAnalysis = a.engine.analyze(snapshot, screenOn, hour, callbackStart)

        val key = sbn.key
        val snoozeUntil = outstandingSnoozes[key]
        val resurfaced = snoozeUntil != null && snoozeUntil <= callbackStart + 10_000L
        if (resurfaced) outstandingSnoozes.remove(key)

        val tracker = cooldownTracker ?: CooldownTracker(a.prefs.loadCooldowns().toMutableMap()) { k, at ->
            a.prefs.saveCooldown(k, at)
        }.also { cooldownTracker = it }
        val rules = a.ruleStore.rules
        val pausedUntil = a.prefs.pauseUntil
        val paused = pausedUntil > callbackStart
        val vipMatch = if (a.prefs.vipEnabled) VipGate.match(snapshot, a.prefs.vipTerms()) else null
        val resumedDetail = "Snoozed notification returned at ${com.leothefleo49.hushline.core.Format.clock(callbackStart)}"
        var planned: PlannedAction
        if (paused) {
            planned = if (resurfaced) {
                PlannedAction.Allow(Decisions.RESUMED, resumedDetail)
            } else {
                PlannedAction.Allow(Decisions.ALLOWED, "Hushline paused until ${com.leothefleo49.hushline.core.Format.clock(pausedUntil)} — rules skipped")
            }
        } else {
            val evalRules = if (resurfaced) rules.filter { it.action.type != ActionType.SNOOZE } else rules
            planned = RuleEngine.evaluate(snapshot, analysis, evalRules, deviceCtx, callbackStart, tracker)
            if (planned is PlannedAction.Allow && planned.decision == Decisions.ALLOWED) {
                if (resurfaced) {
                    planned = PlannedAction.Allow(Decisions.RESUMED, resumedDetail)
                } else if (vipMatch == null) {
                    val auto = RuleEngine.evaluateAutopilot(
                        snapshot, analysis, a.prefs.autopilotEnabled,
                        AutopilotLevels.threshold(a.prefs.autopilotLevel), screenOn,
                    )
                    if (auto != null) planned = auto
                } else {
                    planned = PlannedAction.Allow(Decisions.ALLOWED, "VIP pass · matched “$vipMatch”")
                }
            }
            val current = planned
            if (vipMatch != null) {
                when (current) {
                    is PlannedAction.Suppress -> planned = PlannedAction.Allow(
                        decision = Decisions.BREAKTHROUGH,
                        detail = "VIP breakthrough · matched “$vipMatch” · rule \"${current.ruleName}\" stepped aside",
                        ruleId = current.ruleId,
                        ruleName = current.ruleName,
                    )
                    is PlannedAction.Summary -> if (!current.keepOriginals) planned = PlannedAction.Allow(
                        decision = Decisions.BREAKTHROUGH,
                        detail = "VIP breakthrough · matched “$vipMatch” · rule \"${current.ruleName}\" stepped aside",
                        ruleId = current.ruleId,
                        ruleName = current.ruleName,
                    )
                    else -> Unit
                }
            }
        }

        // Cooldown windows begin immediately, even before the IO thread persists the event.
        if (planned is PlannedAction.Allow && planned.cooldownKey.isNotEmpty()) {
            tracker.mark(planned.cooldownKey, callbackStart)
        }

        val matchedRule: Rule? = (planned as? PlannedAction.Suppress)?.ruleId
            ?.let { id -> rules.firstOrNull { it.id == id } }
            ?: (planned as? PlannedAction.Alert)?.ruleId?.let { id -> rules.firstOrNull { it.id == id } }
            ?: (planned as? PlannedAction.ExtractOtp)?.ruleId?.let { id -> rules.firstOrNull { it.id == id } }
            ?: (planned as? PlannedAction.Reply)?.ruleId?.let { id -> rules.firstOrNull { it.id == id } }
            ?: (planned as? PlannedAction.Summary)?.ruleId?.let { id -> rules.firstOrNull { it.id == id } }
            ?: (planned as? PlannedAction.Allow)?.ruleId?.let { id -> rules.firstOrNull { it.id == id } }

        // Compose the initial decision/outcome.
        var decision: String
        var ruleId: Long? = null
        var ruleName = ""
        var initialOutcome: String
        var detail = ""
        var mirrorMode = MirrorMode.NONE
        var snoozeMinutes = 0
        var digestMinutes = 0
        var alertSound = "alarm"
        var alertRemind = false
        var alertInterval = 0
        var replyText = ""
        var summaryRuleId: Long? = null
        var summaryRuleName = ""
        var summaryKeepOriginals = false
        when (val p = planned) {
            is PlannedAction.Allow -> {
                decision = p.decision
                ruleId = p.ruleId
                ruleName = p.ruleName
                initialOutcome = Outcomes.VISIBLE
                detail = p.detail
            }
            is PlannedAction.Suppress -> {
                decision = p.decision
                ruleId = p.ruleId
                ruleName = p.ruleName
                initialOutcome = when (p.decision) {
                    Decisions.SNOOZED -> Outcomes.SCHEDULED
                    Decisions.COMPRESSED -> Outcomes.HELD
                    else -> Outcomes.REQUESTED
                }
                detail = p.detail
                mirrorMode = p.mirror
                snoozeMinutes = p.snoozeMinutes
                digestMinutes = p.digestMinutes
            }
            is PlannedAction.Alert -> {
                decision = if (p.remind) Decisions.REMINDING else Decisions.ALERTED
                ruleId = p.ruleId
                ruleName = p.ruleName
                initialOutcome = if (p.remind) Outcomes.ACTIVE else Outcomes.VISIBLE
                detail = p.detail
                alertSound = p.sound
                alertRemind = p.remind
                alertInterval = p.intervalMinutes
            }
            is PlannedAction.ExtractOtp -> {
                decision = Decisions.OTP_EXTRACTED
                ruleId = p.ruleId
                ruleName = p.ruleName
                initialOutcome = if (analysis.otpCode != null) Outcomes.EXTRACTED else Outcomes.NO_CODE
                detail = if (analysis.otpCode != null) "Code extracted into a silent tap-to-copy card" else "Rule matched, but no verification code was found"
            }
            is PlannedAction.Reply -> {
                decision = Decisions.REPLIED
                ruleId = p.ruleId
                ruleName = p.ruleName
                initialOutcome = Outcomes.REQUESTED
                detail = "Sending quick reply: “${p.text.take(120)}”"
                replyText = p.text
            }
            is PlannedAction.Summary -> {
                decision = Decisions.LIVE_SUMMARY
                ruleId = p.ruleId
                ruleName = p.ruleName
                initialOutcome = Outcomes.GROUPED
                detail = p.detail
                summaryRuleId = p.ruleId
                summaryRuleName = p.ruleName
                summaryKeepOriginals = p.keepOriginals
            }
        }

        // ---- Latency-critical path: issue cancel / snooze immediately. ----
        var cancelLatencyMs = 0L
        var postLagMs = 0L
        var verdict: TimingVerdict = TimingVerdict.NOT_APPLICABLE
        val summaryPlan = planned as? PlannedAction.Summary
        val isSuppression = planned is PlannedAction.Suppress || (summaryPlan != null && !summaryPlan.keepOriginals)
        val issnooze = isSuppression && decision == Decisions.SNOOZED
        if (isSuppression) {
            val issuedBeforeMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(0L)
            try {
                if (issnooze) {
                    snoozeNotification(sbn.key, snoozeMinutes.coerceIn(1, 10080) * 60_000L)
                } else {
                    cancelNotification(sbn.key)
                }
            } catch (_: Exception) {
                // If the binder call itself failed the verification step will log it as failed.
            }
            cancelLatencyMs = issuedBeforeMs
            postLagMs = TimingPolicy.safeLag(callbackStart - sbn.postTime)
            verdict = TimingPolicy.verdict(profile.anyAlert, postLagMs, cancelLatencyMs, null)
            if (issnooze) {
                outstandingSnoozes[key] = callbackStart + snoozeMinutes.coerceIn(1, 10080) * 60_000L
            }
        }

        val baseEvent = LogEvent(
            postedAt = sbn.postTime,
            loggedAt = callbackStart,
            pkg = snapshot.pkg,
            appLabel = snapshot.appLabel,
            key = key,
            notificationId = snapshot.notificationId,
            tag = snapshot.tag.orEmpty(),
            title = snapshot.title,
            text = snapshot.body,
            bigText = snapshot.bigText.orEmpty(),
            conversationTitle = snapshot.conversationTitle.orEmpty(),
            sender = snapshot.sender,
            senders = snapshot.senders.joinToString(", "),
            categoryDeclared = snapshot.categoryDeclared,
            typeInferred = analysis.type.name,
            typeConfidence = analysis.typeConfidence,
            isGroupChat = snapshot.isGroupChat,
            isGroupSummary = snapshot.isGroupSummary,
            isOngoing = snapshot.isOngoing,
            isClearable = sbn.isClearable,
            channelId = profile.channelId.ifBlank { snapshot.channelId },
            channelName = profile.channelName,
            channelImportance = profile.channelImportance,
            alertSound = profile.sound,
            alertVibrate = profile.vibration,
            alertPopup = profile.popup,
            alertFullscreen = profile.fullScreen,
            alertRequested = profile.anyAlert,
            neuralUrgent = analysis.scores.urgent,
            neuralImportant = analysis.scores.important,
            neuralPromo = analysis.scores.promo,
            neuralHuman = analysis.scores.human,
            neuralTransactional = analysis.scores.transactional,
            engagementScore = analysis.engagement,
            decision = decision,
            ruleId = ruleId,
            ruleName = ruleName,
            outcome = initialOutcome,
            suppressionConfirmed = null,
            cancelLatencyMs = cancelLatencyMs,
            postLagMs = postLagMs,
            timingVerdict = verdict.name,
            snoozeUntil = if (issnooze) callbackStart + snoozeMinutes.coerceIn(1, 10080) * 60_000L else 0L,
            batchId = "",
            mirrorId = 0,
            removedAt = 0L,
            removalReason = -1,
            userAction = UserActions.NONE,
            feedback = com.leothefleo49.hushline.core.Feedback.NONE,
            detail = detail,
            restored = false,
        )

        val contentIntent: PendingIntent? = sbn.notification.contentIntent
        val replyTarget: ReplyTarget? = if (planned is PlannedAction.Reply) {
            runCatching { NotificationReply.findTarget(sbn.notification) }.getOrNull()
        } else null
        val capturedReplyText = replyText
        val capturedSnapshot = snapshot
        val capturedAnalysis = analysis
        val capturedProfile = profile
        val capturedPlanned = planned
        val capturedRule = matchedRule
        val capturedResurfaced = resurfaced
        val capturedDecision = decision
        val capturedRuleId = ruleId
        val capturedRuleName = ruleName
        val capturedMirror = mirrorMode
        val capturedSnoozeMin = snoozeMinutes
        val capturedDigestMin = digestMinutes
        val capturedSound = alertSound
        val capturedRemind = alertRemind
        val capturedInterval = alertInterval
        val capturedVerdict = verdict

        a.io.execute {
            runCatching {
                processPosted(
                    app = a,
                    snapshot = capturedSnapshot,
                    analysis = capturedAnalysis,
                    planned = capturedPlanned,
                    rule = capturedRule,
                    baseEvent = baseEvent,
                    profile = capturedProfile,
                    contentIntent = contentIntent,
                    hour = hour,
                    decision = capturedDecision,
                    ruleId = capturedRuleId,
                    ruleName = capturedRuleName,
                    mirrorMode = capturedMirror,
                    snoozeMinutes = capturedSnoozeMin,
                    digestMinutes = capturedDigestMin,
                    alertSound = capturedSound,
                    alertRemind = capturedRemind,
                    alertInterval = capturedInterval,
                    initialVerdict = capturedVerdict,
                    resurfacedKey = if (capturedResurfaced) key else null,
                    resurfacedAt = callbackStart,
                    replyTarget = replyTarget,
                    replyText = capturedReplyText,
                    summaryRuleId = summaryRuleId,
                    summaryRuleName = summaryRuleName,
                    summaryKeepOriginals = summaryKeepOriginals,
                )
            }
            ChangeBus.notifyChanged()
        }
    }

    private fun processPosted(
        app: HushApp,
        snapshot: NotificationSnapshot,
        analysis: NotificationAnalysis,
        planned: PlannedAction,
        rule: Rule?,
        baseEvent: LogEvent,
        profile: AlertProfile,
        contentIntent: PendingIntent?,
        hour: Int,
        decision: String,
        ruleId: Long?,
        ruleName: String,
        mirrorMode: MirrorMode,
        snoozeMinutes: Int,
        digestMinutes: Int,
        alertSound: String,
        alertRemind: Boolean,
        alertInterval: Int,
        initialVerdict: TimingVerdict,
        resurfacedKey: String?,
        resurfacedAt: Long,
        replyTarget: ReplyTarget?,
        replyText: String,
        summaryRuleId: Long?,
        summaryRuleName: String,
        summaryKeepOriginals: Boolean,
    ) {
        runCatching { app.prefs.recordInference(analysis.inferenceNanos) }
        if (resurfacedKey != null) {
            runCatching { app.db.consumeResurfacedSnooze(resurfacedKey, resurfacedAt) }
        }
        // Habit statistics: count notifications that actually become visible to the user.
        val visible = when (decision) {
            Decisions.ALLOWED, Decisions.BREAKTHROUGH, Decisions.RESUMED, Decisions.COOLDOWN_STARTED,
            Decisions.MUTED, Decisions.REDACTED, Decisions.AUTOPILOT -> true
            Decisions.COOLDOWN_HELD -> mirrorMode == MirrorMode.SILENT
            Decisions.LIVE_SUMMARY -> summaryKeepOriginals
            else -> false
        }
        if (visible) runCatching { app.habits.recordShown(snapshot.pkg, hour) }

        var event = baseEvent
        if (planned is PlannedAction.Suppress && decision == Decisions.COMPRESSED) {
            val (batchId, _) = runCatching {
                DigestManager.enqueue(app, ruleId, ruleName, rule, baseEvent.loggedAt)
            }.getOrElse { "" to 0L }
            if (batchId.isNotEmpty()) event = event.copy(batchId = batchId)
        }

        val eventId = app.db.insertEvent(event)
        if (eventId <= 0) return
        ContentIntentCache.put(eventId, contentIntent)
        val suppressExpected = planned is PlannedAction.Suppress ||
            (planned is PlannedAction.Summary && !summaryKeepOriginals)
        activeEvents[snapshot.key] = ActiveEvent(
            eventId = eventId,
            decision = decision,
            postTime = snapshot.postTime,
            pkg = snapshot.pkg,
            hour = hour,
            suppressExpected = suppressExpected,
            retrySnoozeMs = if (decision == Decisions.SNOOZED) snoozeMinutes.coerceIn(1, 10080) * 60_000L else 0L,
        )
        ruleId?.let { rid -> runCatching { app.ruleStore.incrementTrigger(rid, baseEvent.loggedAt) } }

        when (planned) {
            is PlannedAction.Suppress -> {
                if (decision == Decisions.COMPRESSED) {
                    runCatching { AlarmScheduler.scheduleNextDigest(app, baseEvent.loggedAt) }
                }
                if (mirrorMode == MirrorMode.SILENT || mirrorMode == MirrorMode.REDACT) {
                    val mirrorId = MirrorPoster.postMirror(
                        context = app,
                        eventId = eventId,
                        pkg = snapshot.pkg,
                        appLabel = snapshot.appLabel,
                        originalTitle = snapshot.title,
                        originalBody = snapshot.body,
                        postedAt = snapshot.postTime,
                        redacted = mirrorMode == MirrorMode.REDACT,
                        redactTitle = rule?.action?.redactTitle == true,
                        restored = false,
                        originalPendingIntent = contentIntent,
                    )
                    if (mirrorId != null) {
                        app.db.updateEvent(eventId, ContentValues().apply { put("mirror_id", mirrorId) })
                    } else if (mirrorMode == MirrorMode.SILENT || mirrorMode == MirrorMode.REDACT) {
                        appendDetail(app, eventId, "Silent copy not posted (notifications disabled or blocked)")
                    }
                }
                scheduleVerification(snapshot.key, snapshot.postTime, eventId, initialVerdict, 220L)
            }
            is PlannedAction.Alert -> {
                if (alertRemind) {
                    val ok = ReminderManager.start(
                        app, eventId, snapshot.key, snapshot.pkg, snapshot.appLabel,
                        snapshot.title, snapshot.body, alertSound, ruleName, alertInterval, baseEvent.loggedAt,
                    )
                    if (!ok) {
                        app.db.updateEvent(eventId, ContentValues().apply {
                            put("outcome", Outcomes.FAILED)
                            put("detail", "Could not post the reminder (notifications disabled or blocked)")
                        })
                    }
                } else {
                    val ok = MirrorPoster.postAlert(
                        app, eventId, snapshot.appLabel, snapshot.title, snapshot.body,
                        alertSound, reminder = false, ruleName = ruleName,
                    )
                    if (!ok) {
                        app.db.updateEvent(eventId, ContentValues().apply {
                            put("outcome", Outcomes.FAILED)
                            put("detail", "Could not post the custom alert (notifications disabled or blocked)")
                        })
                    }
                }
            }
            is PlannedAction.ExtractOtp -> {
                val code = analysis.otpCode
                if (code != null) {
                    val cardId = MirrorPoster.postOtpCard(app, eventId, snapshot.appLabel, code)
                    if (cardId != null) {
                        app.db.updateEvent(eventId, ContentValues().apply {
                            put("mirror_id", cardId)
                            put("detail", "Code extracted into a silent tap-to-copy card (code is not stored in the log)")
                        })
                    } else {
                        app.db.updateEvent(eventId, ContentValues().apply {
                            put("outcome", Outcomes.FAILED)
                            put("detail", "Code was found but the silent card could not be posted (notifications disabled or blocked)")
                        })
                    }
                }
            }
            is PlannedAction.Summary -> {
                val rid = summaryRuleId
                if (rid == null) {
                    app.db.updateEvent(eventId, ContentValues().apply {
                        put("outcome", Outcomes.FAILED)
                        put("detail", "Live summary rule has no valid id")
                    })
                } else {
                    val posted = LiveSummaryManager.add(app, eventId, rid, summaryRuleName, baseEvent.loggedAt)
                    if (posted == null) {
                        appendDetail(app, eventId, "Saved in summary list, but summary notification could not be posted (notifications disabled or blocked)")
                    }
                }
                if (!summaryKeepOriginals) {
                    scheduleVerification(snapshot.key, snapshot.postTime, eventId, initialVerdict, 220L)
                }
            }
            is PlannedAction.Reply -> {
                val target = replyTarget
                if (target == null) {
                    app.db.updateEvent(eventId, ContentValues().apply {
                        put("outcome", Outcomes.FAILED)
                        put("detail", "No direct-reply action found on this notification (nothing was sent)")
                    })
                } else {
                    val sent = NotificationReply.send(app, target, replyText)
                    if (sent.isSuccess) {
                        app.db.updateEvent(eventId, ContentValues().apply {
                            put("outcome", Outcomes.SENT)
                            put("detail", "Quick reply sent via “${target.actionTitle.ifBlank { "Reply" }}”: “${replyText.take(160)}”")
                        })
                    } else {
                        app.db.updateEvent(eventId, ContentValues().apply {
                            put("outcome", Outcomes.FAILED)
                            put("detail", "Direct reply failed: ${sent.exceptionOrNull()?.message ?: "unknown error"}")
                        })
                    }
                }
            }
            is PlannedAction.Allow -> Unit
        }
    }

    /** Checks that a cancelled notification actually left the shade; retries once, then records the outcome. */
    private fun scheduleVerification(key: String, postTime: Long, eventId: Long, baseVerdict: TimingVerdict, delayMs: Long, retried: Boolean = false) {
        handler.postDelayed({
            val a = app
            a.io.execute {
                runCatching {
                    val ev = a.db.getEvent(eventId) ?: return@execute
                    if (ev.suppressionConfirmed != null) return@execute
                    val still = isStillActive(key, postTime)
                    if (!still) {
                        confirmEvent(a, eventId, baseVerdict, confirmed = true, keepHeldWhenConfirmed = true)
                    } else if (!retried) {
                        val active = activeEvents[key]
                        try {
                            val retrySnooze = active?.retrySnoozeMs ?: ev.snoozeUntil.takeIf { it > 0 }?.let { (it - ev.loggedAt).coerceAtLeast(60_000L) } ?: 0L
                            if (retrySnooze > 0 && ev.decision == Decisions.SNOOZED) {
                                snoozeNotification(key, retrySnooze)
                            } else {
                                cancelNotification(key)
                            }
                        } catch (_: Exception) {
                        }
                        scheduleVerification(key, postTime, eventId, baseVerdict, 320L, retried = true)
                    } else {
                        confirmEvent(a, eventId, baseVerdict, confirmed = false)
                    }
                }
                ChangeBus.notifyChanged()
            }
        }, delayMs)
    }

    private fun isStillActive(key: String, postTime: Long): Boolean {
        return try {
            val active = activeNotifications ?: return false
            active.any { it.key == key && it.postTime == postTime }
        } catch (_: Exception) {
            false
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        if (sbn.packageName == packageName) return
        val key = sbn.key
        val postTime = sbn.postTime
        val removedAt = System.currentTimeMillis()
        val a = app
        a.io.execute {
            runCatching { handleRemoved(a, key, postTime, reason, removedAt) }
            ChangeBus.notifyChanged()
        }
    }

    private fun handleRemoved(app: HushApp, key: String, postTime: Long, reason: Int, removedAt: Long) {
        val active = activeEvents[key] ?: return
        if (active.postTime != postTime) return
        activeEvents.remove(key)
        val ev = app.db.getEvent(active.eventId) ?: return

        if (active.suppressExpected) {
            if (ev.suppressionConfirmed == null) {
                confirmEvent(app, active.eventId, ev.verdict, confirmed = true, keepHeldWhenConfirmed = true)
            }
            app.db.updateEvent(active.eventId, ContentValues().apply {
                put("removed_at", removedAt)
                put("removal_reason", reason)
            })
            return
        }

        // Allowed / alerted / extracted notifications: learn from what the user did next.
        val observedAction = when (reason) {
            REASON_CLICK -> UserActions.OPENED
            REASON_USER_STOPPED -> UserActions.DISMISSED
            else -> UserActions.REMOVED
        }
        // Opening from a Hushline alert or mirror is already recorded; never downgrade that later.
        val userAction = if (ev.userAction == UserActions.OPENED) UserActions.OPENED else observedAction
        app.db.updateEvent(active.eventId, ContentValues().apply {
            put("removed_at", removedAt)
            put("removal_reason", reason)
            put("user_action", userAction)
        })
        when (userAction) {
            UserActions.OPENED -> {
                if (ev.userAction != UserActions.OPENED) {
                    runCatching { app.habits.recordEngaged(active.pkg, active.hour) }
                    if (app.prefs.personalizationEnabled) runCatching { app.engine.updateRankerFromEvent(ev, engaged = true) }
                }
                runCatching { ReminderManager.stopByKey(app, key) }
            }
            UserActions.DISMISSED -> {
                if (ev.userAction == UserActions.NONE) {
                    runCatching { app.habits.recordIgnored(active.pkg, active.hour) }
                    if (app.prefs.personalizationEnabled) runCatching { app.engine.updateRankerFromEvent(ev, engaged = false) }
                }
                runCatching { ReminderManager.stopByKey(app, key) }
            }
            else -> Unit
        }
    }

    private fun confirmEvent(app: HushApp, eventId: Long, baseVerdict: TimingVerdict, confirmed: Boolean, keepHeldWhenConfirmed: Boolean = false) {
        val ev = app.db.getEvent(eventId) ?: return
        if (ev.suppressionConfirmed != null) return
        val finalVerdict = if (confirmed) TimingPolicy.reevaluateWithConfirmation(baseVerdict, true) else TimingVerdict.NOT_CONFIRMED
        val outcome = when {
            ev.decision == Decisions.COMPRESSED && confirmed && keepHeldWhenConfirmed -> Outcomes.HELD
            ev.decision == Decisions.LIVE_SUMMARY && confirmed && keepHeldWhenConfirmed -> Outcomes.GROUPED
            confirmed -> Outcomes.CONFIRMED
            else -> Outcomes.FAILED
        }
        val cv = ContentValues().apply {
            put("suppression_confirmed", if (confirmed) 1 else 0)
            put("outcome", outcome)
            put("timing_verdict", finalVerdict.name)
        }
        app.db.updateEvent(eventId, cv)
        if (!confirmed) appendDetail(app, eventId, "Android still reports this notification as active after a retry")
    }

    private fun appendDetail(app: HushApp, eventId: Long, note: String) {
        val ev = app.db.getEvent(eventId) ?: return
        val combined = if (ev.detail.isBlank()) note else "${ev.detail} · $note"
        app.db.updateEvent(eventId, ContentValues().apply { put("detail", combined) })
    }

    private fun channelsFor(sbn: StatusBarNotification): List<NotificationChannel>? {
        val cacheKey = "${sbn.userId}|${sbn.packageName}"
        val now = System.currentTimeMillis()
        channelCache[cacheKey]?.let { (at, list) -> if (now - at < 10 * 60_000L) return list }
        return try {
            val list = getNotificationChannels(sbn.packageName, sbn.user) ?: emptyList()
            channelCache[cacheKey] = now to list
            list
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        @Volatile
        var connected: Boolean = false
            private set
    }
}
