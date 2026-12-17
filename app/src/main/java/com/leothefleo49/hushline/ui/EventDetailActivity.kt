package com.leothefleo49.hushline.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.leothefleo49.hushline.ChangeBus
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.ActionType
import com.leothefleo49.hushline.core.ConditionSet
import com.leothefleo49.hushline.core.Decisions
import com.leothefleo49.hushline.core.Feedback
import com.leothefleo49.hushline.core.Format
import com.leothefleo49.hushline.core.LogEvent
import com.leothefleo49.hushline.core.NotificationType
import com.leothefleo49.hushline.core.Outcomes
import com.leothefleo49.hushline.core.Rule
import com.leothefleo49.hushline.core.RuleAction
import com.leothefleo49.hushline.core.TimingVerdict
import com.leothefleo49.hushline.core.Tri
import com.leothefleo49.hushline.core.UserActions
import com.leothefleo49.hushline.service.MirrorPoster

class EventDetailActivity : BaseActivity() {

    private var eventId: Long = 0L
    private var event: LogEvent? = null
    private val listener: () -> Unit = { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_event_detail)
        applyEdgeToEdge(findViewById(R.id.root))
        eventId = intent.getLongExtra(EXTRA_EVENT_ID, 0L)
        findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        if (eventId <= 0L) {
            finish()
            return
        }
        findViewById<View>(R.id.btn_fb_important).setOnClickListener { sendFeedback(Feedback.IMPORTANT) }
        findViewById<View>(R.id.btn_fb_not_important).setOnClickListener { sendFeedback(Feedback.NOT_IMPORTANT) }
        findViewById<View>(R.id.btn_restore).setOnClickListener { restore() }
        findViewById<View>(R.id.btn_make_rule).setOnClickListener { makeRule() }
    }

    override fun onResume() {
        super.onResume()
        ChangeBus.add(listener)
        load()
    }

    override fun onPause() {
        ChangeBus.remove(listener)
        super.onPause()
    }

    private fun load() {
        val app = HushApp.get(this)
        app.io.execute {
            val e = runCatching { app.db.getEvent(eventId) }.getOrNull()
            app.mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (e == null) {
                    Toast.makeText(this, "This log entry no longer exists", Toast.LENGTH_SHORT).show()
                    finish()
                    return@post
                }
                event = e
                bind(e)
            }
        }
    }

    private fun bind(e: LogEvent) {
        val app = HushApp.get(this)
        val icon = findViewById<ImageView>(R.id.iv_detail_icon)
        val d = app.appInfo.icon(e.pkg)
        if (d != null) {
            icon.imageTintList = null
            icon.setImageDrawable(d)
        } else {
            icon.setImageResource(R.drawable.ic_hush_logo)
            icon.imageTintList = ColorStateList.valueOf(themedColor(androidx.appcompat.R.attr.colorPrimary))
        }
        findViewById<TextView>(R.id.tv_detail_app).text = e.appLabel.ifBlank { e.pkg }
        val ts = if (e.postedAt > 0) e.postedAt else e.loggedAt
        findViewById<TextView>(R.id.tv_detail_time).text = "${Format.absoluteTime(ts)} · ${Format.relative(ts)}"

        val dec = findViewById<TextView>(R.id.tv_detail_decision)
        val (dbg, dfg) = EventChipLogic.decisionColors(this, e.decision)
        Chips.style(dec, Decisions.label(e.decision), dbg, dfg)

        findViewById<TextView>(R.id.tv_detail_title).text = e.title.ifBlank { "(no title)" }
        findViewById<TextView>(R.id.tv_detail_body).text = e.displayBody.ifBlank { e.bigText }.ifBlank { "(no text content)" }
        findViewById<TextView>(R.id.tv_detail_tags).text = buildString {
            append("Type: ${e.type.label} · ${Format.score(e.typeConfidence)} confidence")
            if (e.isGroupChat) append(" · Group chat")
            if (e.conversationTitle.isNotBlank()) append(" · Chat: ${e.conversationTitle}")
            append("\nChannel: ${e.channelName.ifBlank { e.channelId.ifBlank { "unknown" } }}")
            if (e.isGroupSummary) append(" · Group summary")
            if (e.isOngoing) append(" · Ongoing")
            if (!e.isClearable) append(" · Not clearable")
        }
        findViewById<TextView>(R.id.tv_detail_outcome).text = buildString {
            append("Outcome: ${Outcomes.label(e.outcome, e.decision)}")
            if (e.ruleName.isNotBlank()) append(" · Rule: ${e.ruleName}")
        }
        val note = findViewById<TextView>(R.id.tv_detail_note)
        if (e.detail.isNotBlank()) {
            note.visibility = View.VISIBLE
            note.text = e.detail
        } else {
            note.visibility = View.GONE
        }

        // Timing & alert audit
        val badge = findViewById<TextView>(R.id.tv_detail_timing_badge)
        if (e.decision == Decisions.REPLIED) {
            when (e.outcome) {
                Outcomes.SENT -> Chips.style(badge, "Reply sent", color(R.color.status_ok_bg), color(R.color.status_ok))
                Outcomes.FAILED -> Chips.style(badge, "Reply failed", color(R.color.status_bad_bg), color(R.color.status_bad))
                else -> Chips.style(badge, "Sending reply…", color(R.color.status_neutral_bg), color(R.color.status_neutral))
            }
        } else if (e.outcome == Outcomes.FAILED) {
            Chips.style(badge, "Suppression failed", color(R.color.status_bad_bg), color(R.color.status_bad))
        } else if (e.outcome == Outcomes.REQUESTED && e.suppressed) {
            Chips.style(badge, "Removal pending", color(R.color.status_neutral_bg), color(R.color.status_neutral))
        } else if (!e.suppressed) {
            Chips.style(badge, "No suppression", color(R.color.status_neutral_bg), color(R.color.status_neutral))
        } else {
            val v = e.verdict
            val bg: Int
            val fg: Int
            when (v.severity) {
                0 -> { bg = R.color.status_ok_bg; fg = R.color.status_ok }
                1 -> { bg = R.color.status_warn_bg; fg = R.color.status_warn }
                else -> { bg = R.color.status_bad_bg; fg = R.color.status_bad }
            }
            Chips.style(badge, if (v == TimingVerdict.NOT_APPLICABLE) Outcomes.label(e.outcome, e.decision) else v.label, color(bg), color(fg))
        }

        val alertLine = buildString {
            if (e.alertRequested) {
                append("Alert requested by the app: ${e.alertSummary}")
                if (e.channelImportance >= 0) append(" · channel importance ${e.channelImportance}")
            } else {
                append("No alert was requested by the app: its channel was already silent (no sound, vibration, or popup).")
            }
        }
        findViewById<TextView>(R.id.tv_detail_alert).text = alertLine
        val timingDetail = when {
            e.decision == Decisions.REPLIED -> "Replies are sent through the source notification's own direct-reply action. No alert suppression was attempted; the original notification is left in your shade."
            !e.suppressed -> "No alert suppression was attempted for this decision."
            e.outcome == Outcomes.FAILED -> "Hushline could not confirm removal after retrying. The notification may still be in your shade and the alert may have played."
            else -> e.verdict.detail + (if (e.alertRequested) " Verdict uses Hushline's 300 ms fast-interrupt and 900 ms risk budgets over callback lag + cancel latency." else "")
        }
        findViewById<TextView>(R.id.tv_detail_timing_detail).text = timingDetail

        val latency = buildString {
            if (e.suppressed) {
                append("callback lag     : ${e.postLagMs} ms after post\n")
                append("action issued    : ${e.cancelLatencyMs} ms after callback\n")
                append("confirm state    : ${when (e.suppressionConfirmed) { 1 -> "confirmed removed"; 0 -> "not confirmed"; else -> "awaiting confirmation" }}\n")
            }
            append("removal reason   : ${removalReasonLabel(e.removalReason)}")
        }
        findViewById<TextView>(R.id.tv_detail_latency).text = latency

        val userLine = buildString {
            if (e.userAction != UserActions.NONE) {
                append("Your follow-up: ${UserActions.label(e.userAction)}")
                if (e.removedAt > 0) append(" · ${Format.absoluteTime(e.removedAt)}")
            } else {
                append("Your follow-up: none yet")
                if (e.removedAt > 0) append("\nRemoved from shade: ${Format.absoluteTime(e.removedAt)}")
            }
            if (e.snoozeUntil > 0) append("\nSnooze window: ${Format.clock(e.loggedAt)} → ${Format.absoluteTime(e.snoozeUntil)}")
            if (e.batchId.isNotBlank()) append("\nDigest batch: ${e.batchId}")
            if (e.restored) append("\nRestored as a silent Hushline card")
        }
        val userView = findViewById<TextView>(R.id.tv_detail_user_action)
        userView.text = userLine
        userView.visibility = View.VISIBLE

        // Neural analysis
        bindBar(R.id.progress_urgent, R.id.tv_score_urgent, e.neuralUrgent)
        bindBar(R.id.progress_important, R.id.tv_score_important, e.neuralImportant)
        bindBar(R.id.progress_promo, R.id.tv_score_promo, e.neuralPromo)
        bindBar(R.id.progress_human, R.id.tv_score_human, e.neuralHuman)
        bindBar(R.id.progress_transactional, R.id.tv_score_transactional, e.neuralTransactional)
        findViewById<TextView>(R.id.tv_engagement).text =
            "Personal engagement prediction: ${Format.score(e.engagementScore)} — how likely you are to open or act on this, learned from your habits and context."
        findViewById<TextView>(R.id.tv_rule_info).text = buildString {
            append("Rule: ")
            append(
                when {
                    e.ruleName.isNotBlank() -> e.ruleName
                    e.decision == Decisions.AUTOPILOT -> "Autopilot (no explicit rule)"
                    else -> "none — allowed by default"
                }
            )
            e.ruleId?.let { append(" (#$it") }
            if (e.ruleId != null) append(")")
            append(" · feedback: ${feedbackLabel(e.feedback)}")
        }

        // Feedback
        findViewById<TextView>(R.id.tv_feedback_state).text = when (e.feedback) {
            Feedback.IMPORTANT -> "Marked important. This signal nudges your personal ranker toward notifications like this."
            Feedback.NOT_IMPORTANT -> "Marked not important. This signal nudges your personal ranker away from notifications like this."
            else -> "No feedback yet" + if (!app.prefs.personalizationEnabled) " · personalization is currently frozen in Settings" else ""
        }
        val fbImportant = findViewById<MaterialButton>(R.id.btn_fb_important)
        val fbNot = findViewById<MaterialButton>(R.id.btn_fb_not_important)
        fbImportant.isEnabled = e.feedback != Feedback.IMPORTANT
        fbNot.isEnabled = e.feedback != Feedback.NOT_IMPORTANT

        // Metadata
        findViewById<TextView>(R.id.tv_detail_meta).text = buildString {
            appendLine("package         : ${e.pkg}")
            appendLine("notification id : ${e.notificationId}${if (e.tag.isNotBlank()) " · tag ${e.tag}" else ""}")
            appendLine("key             : ${e.key}")
            appendLine("channel         : ${e.channelId} (${e.channelImportance})")
            appendLine("declared cat.   : ${e.categoryDeclared.ifBlank { "—" }}")
            appendLine("sender          : ${e.sender.ifBlank { "—" }}")
            if (e.senders.isNotBlank()) appendLine("senders         : ${e.senders}")
            appendLine("group chat      : ${e.isGroupChat} · summary ${e.isGroupSummary}")
            appendLine("posted / logged : ${e.postedAt} / ${e.loggedAt}")
            append("removal reason  : ${e.removalReason}")
        }

        // Restore
        val restoreBtn = findViewById<MaterialButton>(R.id.btn_restore)
        val canRestore = e.suppressed && e.decision != Decisions.SNOOZED && e.outcome != Outcomes.REQUESTED
        restoreBtn.visibility = if (canRestore) View.VISIBLE else View.GONE
        if (canRestore) {
            restoreBtn.isEnabled = !e.restored
            restoreBtn.text = if (e.restored) "Restored as silent card" else "Restore as silent card"
        }

        // Disable restore for snoozed
        if (!canRestore) restoreBtn.visibility = View.GONE
    }

    private fun bindBar(progressId: Int, textId: Int, value: Float) {
        val pct = Math.round(value.coerceIn(0f, 1f) * 100)
        findViewById<LinearProgressIndicator>(progressId).setProgressCompat(pct, false)
        findViewById<TextView>(textId).text = "$pct%"
    }

    private fun sendFeedback(kind: String) {
        val e = event ?: return
        val app = HushApp.get(this)
        app.io.execute {
            app.db.updateEvent(e.id, ContentValues().apply { put("feedback", kind) })
            if (app.prefs.personalizationEnabled) {
                runCatching { app.engine.updateRankerFromEvent(e, engaged = kind == Feedback.IMPORTANT) }
            }
            ChangeBus.notifyChanged()
            app.mainHandler.post {
                if (!isAddedSafe()) return@post
                Toast.makeText(
                    this,
                    if (app.prefs.personalizationEnabled) "Feedback saved — personal model updated" else "Feedback saved (personalization is frozen)",
                    Toast.LENGTH_SHORT
                ).show()
                load()
            }
        }
    }

    private fun isAddedSafe(): Boolean = !isFinishing && !isDestroyed

    private fun restore() {
        val e = event ?: return
        val id = MirrorPoster.postMirror(
            context = this,
            eventId = e.id,
            pkg = e.pkg,
            appLabel = e.appLabel,
            originalTitle = e.title,
            originalBody = e.displayBody.ifBlank { e.bigText },
            postedAt = if (e.postedAt > 0) e.postedAt else e.loggedAt,
            redacted = false,
            redactTitle = false,
            restored = true,
        )
        if (id == null) {
            Toast.makeText(this, "Couldn't post the silent card. Allow Hushline notifications in Settings first.", Toast.LENGTH_LONG).show()
            return
        }
        HushApp.get(this).db.updateEvent(e.id, ContentValues().apply {
            put("restored", 1)
            put("mirror_id", id)
        })
        Toast.makeText(this, "Restored as a silent card in your shade", Toast.LENGTH_SHORT).show()
        load()
    }

    private fun makeRule() {
        val e = event ?: return
        val conditions: ConditionSet
        val action: RuleAction
        val name: String
        when {
            e.type == NotificationType.GROUP_CHAT -> {
                name = "Cooldown ${e.appLabel} groups"
                conditions = ConditionSet(packages = listOf(e.pkg), groupChat = Tri.YES)
                action = RuleAction(type = ActionType.COOLDOWN, minutes = 15, mirror = false, urgentBreakthrough = true)
            }
            e.type == NotificationType.OTP -> {
                name = "OTP quick cards"
                conditions = ConditionSet(types = setOf(NotificationType.OTP))
                action = RuleAction(type = ActionType.EXTRACT_OTP)
            }
            e.type == NotificationType.PROMO -> {
                name = "Dismiss promos & marketing"
                conditions = ConditionSet(minPromo = 0.65f)
                action = RuleAction(type = ActionType.DISMISS, urgentBreakthrough = true)
            }
            else -> {
                name = "Quiet ${e.appLabel}"
                conditions = ConditionSet(packages = listOf(e.pkg))
                action = RuleAction(type = ActionType.MUTE, urgentBreakthrough = true)
            }
        }
        startActivity(RuleEditorActivity.prefillIntent(this, Rule(name = name, conditions = conditions, action = action)))
    }

    private fun removalReasonLabel(reason: Int): String = when (reason) {
        -1 -> "not removed yet / unknown"
        1 -> "opened by you (click)"
        2 -> "cancelled by the app"
        3 -> "cancelled by the app (cancel all)"
        4 -> "system error"
        5 -> "package changed"
        6 -> "dismissed by you"
        7 -> "package banned"
        8 -> "cancelled by the app"
        9 -> "cancelled by the app (all)"
        10 -> "cancelled by Hushline"
        11 -> "cancelled by Hushline (all)"
        12 -> "group summary cancelled"
        13 -> "group optimisation"
        14 -> "package suspended"
        15 -> "profile turned off"
        16 -> "un-autobundled"
        17 -> "channel banned"
        18 -> "snoozed"
        19 -> "timed out"
        20 -> "channel removed"
        21 -> "app data cleared"
        22 -> "assistant cancelled"
        23 -> "device lockdown"
        else -> "reason $reason"
    }

    private fun feedbackLabel(feedback: String): String = when (feedback) {
        Feedback.IMPORTANT -> "important"
        Feedback.NOT_IMPORTANT -> "not important"
        else -> "none"
    }

    companion object {
        const val EXTRA_EVENT_ID = "event_id"
        fun intent(context: Context, eventId: Long): Intent =
            Intent(context, EventDetailActivity::class.java).putExtra(EXTRA_EVENT_ID, eventId)
    }
}
