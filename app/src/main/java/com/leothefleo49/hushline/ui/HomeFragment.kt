package com.leothefleo49.hushline.ui

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.leothefleo49.hushline.ChangeBus
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.AutopilotLevels
import com.leothefleo49.hushline.core.Format
import com.leothefleo49.hushline.core.LogEvent
import com.leothefleo49.hushline.data.LogFilter
import com.leothefleo49.hushline.data.Totals
import com.leothefleo49.hushline.service.DigestManager
import com.leothefleo49.hushline.service.HushNotificationListener

class HomeFragment : Fragment(R.layout.fragment_home), Refreshable {

    private val listener: () -> Unit = { refresh() }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        val app = HushApp.get(ctx)
        view.findViewById<TextView>(R.id.tv_date).text =
            java.text.SimpleDateFormat("EEEE, MMM d", java.util.Locale.getDefault()).format(java.util.Date())

        view.findViewById<View>(R.id.btn_enable_access).setOnClickListener { SystemUi.openNotificationAccess(ctx) }
        view.findViewById<View>(R.id.btn_allow_notifications).setOnClickListener {
            (activity as? MainActivity)?.requestPostNotifications()
        }
        view.findViewById<View>(R.id.btn_open_log).setOnClickListener { (activity as? MainActivity)?.selectTab(R.id.nav_log) }
        view.findViewById<View>(R.id.btn_view_all).setOnClickListener { (activity as? MainActivity)?.selectTab(R.id.nav_log) }
        view.findViewById<View>(R.id.btn_new_rule).setOnClickListener {
            startActivity(RuleEditorActivity.newRuleIntent(ctx))
        }
        view.findViewById<View>(R.id.btn_pause).setOnClickListener { onPauseButton() }

        val sw = view.findViewById<MaterialSwitch>(R.id.switch_autopilot)
        sw.isChecked = app.prefs.autopilotEnabled
        updateAutopilotText()
        sw.setOnCheckedChangeListener { _, checked ->
            app.prefs.autopilotEnabled = checked
            updateAutopilotText()
            if (checked) {
                Toast.makeText(ctx, "Autopilot on. Urgent, OTP, call, alarm, security and health items always pass.", Toast.LENGTH_LONG).show()
            }
        }

        view.findViewById<View>(R.id.btn_release_digest).setOnClickListener {
            val a = HushApp.get(requireContext())
            a.io.execute {
                val pending = a.db.getPendingDigests()
                val released = if (pending.isEmpty()) 0 else DigestManager.flushDue(a, onlyId = pending.first().id)
                a.mainHandler.post {
                    if (!isAdded) return@post
                    Toast.makeText(requireContext(), if (released > 0) "Digest released" else "Couldn't post digest — allow Hushline notifications first.", Toast.LENGTH_SHORT).show()
                    refresh()
                }
            }
        }
    }

    private fun onPauseButton() {
        val ctx = context ?: return
        val app = HushApp.get(ctx)
        val now = System.currentTimeMillis()
        if (app.prefs.pauseUntil > now) {
            app.prefs.pauseUntil = 0L
            Toast.makeText(ctx, "Hushline resumed — rules are active again", Toast.LENGTH_SHORT).show()
            app.io.execute {
                runCatching { com.leothefleo49.hushline.service.DigestManager.flushDue(app) }
                runCatching { com.leothefleo49.hushline.service.ReminderManager.fireDue(app) }
                ChangeBus.notifyChanged()
            }
            refresh()
            return
        }
        val labels = arrayOf("15 minutes", "1 hour", "4 hours", "Until tomorrow at 8:00 AM")
        MaterialAlertDialogBuilder(ctx)
            .setTitle("Pause Hushline")
            .setItems(labels) { _, which ->
                val cal = java.util.Calendar.getInstance()
                val until = when (which) {
                    0 -> now + 15 * 60_000L
                    1 -> now + 60 * 60_000L
                    2 -> now + 4 * 60 * 60_000L
                    else -> {
                        cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
                        cal.set(java.util.Calendar.HOUR_OF_DAY, 8)
                        cal.set(java.util.Calendar.MINUTE, 0)
                        cal.set(java.util.Calendar.SECOND, 0)
                        cal.set(java.util.Calendar.MILLISECOND, 0)
                        cal.timeInMillis
                    }
                }
                app.prefs.pauseUntil = until
                app.io.execute {
                    runCatching { com.leothefleo49.hushline.service.AlarmScheduler.scheduleNextDigest(app) }
                    runCatching { com.leothefleo49.hushline.service.AlarmScheduler.scheduleNextReminder(app) }
                }
                Toast.makeText(ctx, "Paused until ${Format.clock(until)} — notifications pass through untouched", Toast.LENGTH_LONG).show()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updatePauseUi() {
        val v = view ?: return
        val app = HushApp.get(requireContext())
        val now = System.currentTimeMillis()
        val until = app.prefs.pauseUntil
        val paused = until > now
        if (until in 1..now) app.prefs.pauseUntil = 0L
        val btn = v.findViewById<MaterialButton>(R.id.btn_pause)
        btn.text = if (paused) "Resume Hushline · paused until ${Format.clock(until)}" else "Pause Hushline"
        btn.icon = androidx.core.content.ContextCompat.getDrawable(requireContext(), if (paused) R.drawable.ic_bolt else R.drawable.ic_pause)
    }

    private fun updateAutopilotText() {
        val v = view ?: return
        val app = HushApp.get(requireContext())
        v.findViewById<TextView>(R.id.tv_autopilot_level).text =
            "${AutopilotLevels.label(app.prefs.autopilotLevel)} · ${if (app.prefs.autopilotEnabled) "actively holding low-signal items" else "off · change level in Settings"}"
    }

    override fun onResume() {
        super.onResume()
        ChangeBus.add(listener)
        refresh()
    }

    override fun onPause() {
        ChangeBus.remove(listener)
        super.onPause()
    }

    override fun refresh() {
        val v = view ?: return
        val ctx = requireContext()
        val app = HushApp.get(ctx)
        val access = SystemUi.hasNotificationAccess(ctx)
        val connected = HushNotificationListener.connected

        v.findViewById<View>(R.id.banner_access).visibility = if (access) View.GONE else View.VISIBLE
        val canPost = SystemUi.canPostNotifications(ctx)
        v.findViewById<View>(R.id.banner_notifications).visibility = if (canPost) View.GONE else View.VISIBLE
        (v.findViewById<MaterialButton>(R.id.btn_allow_notifications)).text =
            if (!SystemUi.hasPostPermission(ctx) && android.os.Build.VERSION.SDK_INT >= 33) "Allow notifications" else "Open notification settings"

        val heroTitle = v.findViewById<TextView>(R.id.tv_hero_title)
        val heroSub = v.findViewById<TextView>(R.id.tv_hero_subtitle)
        when {
            access && connected -> {
                heroTitle.text = "Protection is active"
                heroSub.text = "Listening for notifications on this device"
            }
            access -> {
                heroTitle.text = "Access on · connecting"
                heroSub.text = "Android binds the listener shortly; reconnect in Settings if this persists"
            }
            else -> {
                heroTitle.text = "Protection is off"
                heroSub.text = "Enable notification access to start quieting notifications"
            }
        }
        val pausedUntil = app.prefs.pauseUntil
        if (pausedUntil > System.currentTimeMillis()) {
            heroSub.text = "PAUSED until ${Format.clock(pausedUntil)} — notifications pass through untouched"
        }
        updatePauseUi()
        updateAutopilotText()
        v.findViewById<MaterialSwitch>(R.id.switch_autopilot).isChecked = app.prefs.autopilotEnabled

        val dayStart = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

        app.io.execute {
            val totals = runCatching { app.db.getTotals(dayStart) }.getOrDefault(Totals())
            val recent = runCatching { app.db.queryEvents(LogFilter(limit = 5)) }.getOrDefault(emptyList())
            val pending = runCatching { app.db.getPendingDigests() }.getOrDefault(emptyList())
            val pendingItems = pending.sumOf { d -> runCatching { app.db.getEventsForBatch(d.id).count { it.outcome == "HELD" } }.getOrDefault(0) }
            val nextRelease = pending.minOfOrNull { it.releaseAt } ?: 0L
            val analyzed = app.engine.totalAnalyses
            app.mainHandler.post {
                val vv = view ?: return@post
                if (!isAdded) return@post
                bind(vv, totals, recent, pending.isNotEmpty(), pendingItems, pending.size, nextRelease, analyzed)
            }
        }
    }

    private fun bind(v: View, totals: Totals, recent: List<LogEvent>, hasDigest: Boolean, heldCount: Int, digestCount: Int, nextRelease: Long, analyzed: Long) {
        val ctx = requireContext()
        val app = HushApp.get(ctx)
        v.findViewById<TextView>(R.id.tv_stat_seen).text = totals.total.toString()
        v.findViewById<TextView>(R.id.tv_stat_quieted).text = totals.suppressed.toString()
        v.findViewById<TextView>(R.id.tv_stat_confirmed).text = totals.confirmed.toString()
        v.findViewById<TextView>(R.id.tv_stat_risk).text = (totals.atRisk + totals.leaked + totals.failed).toString()

        v.findViewById<View>(R.id.card_digest).visibility = if (hasDigest) View.VISIBLE else View.GONE
        if (hasDigest) {
            val now = System.currentTimeMillis()
            val title = if (nextRelease <= now) "Digest ready to release" else "Digest in progress"
            v.findViewById<TextView>(R.id.tv_digest_title).text = title
            val diff = (nextRelease - now).coerceAtLeast(0L)
            val rel = when {
                diff >= 86_400_000L -> "in ${diff / 86_400_000L}d"
                diff >= 3_600_000L -> "in ${diff / 3_600_000L}h ${(diff % 3_600_000L) / 60_000L}m"
                else -> "in ${maxOf(1L, diff / 60_000L)}m"
            }
            val releaseText = if (nextRelease <= now) "tap Release now to deliver it" else "releases $rel (${Format.clock(nextRelease)})"
            val extra = if (digestCount > 1) " across $digestCount digests" else ""
            v.findViewById<TextView>(R.id.tv_digest_info).text = "$heldCount notification${if (heldCount == 1) "" else "s"} held quiet$extra · $releaseText"
        }

        val container = v.findViewById<LinearLayout>(R.id.recent_container)
        container.removeAllViews()
        val empty = v.findViewById<View>(R.id.recent_empty)
        empty.visibility = if (recent.isEmpty()) View.VISIBLE else View.GONE
        container.visibility = if (recent.isEmpty()) View.GONE else View.VISIBLE
        for (e in recent) {
            val row = EventBinder.inflate(container)
            EventBinder.bind(row, e, app.appInfo) { event ->
                startActivity(EventDetailActivity.intent(requireContext(), event.id))
            }
            container.addView(row)
        }
    }
}
