package com.leothefleo49.hushline.ui

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import android.widget.EditText
import android.widget.FrameLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.leothefleo49.hushline.BuildConfig
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.AutopilotLevels
import com.leothefleo49.hushline.core.EventExporter
import com.leothefleo49.hushline.core.Format
import com.leothefleo49.hushline.core.PersonalRanker
import com.leothefleo49.hushline.service.AlarmScheduler
import com.leothefleo49.hushline.service.HushNotificationListener

class SettingsFragment : Fragment(R.layout.fragment_settings), Refreshable {

    private val retentionValues = listOf(7, 30, 90, 365, 0)
    private val retentionLabels = listOf("7 days", "30 days", "90 days", "1 year", "Forever (until I delete)")

    private val ruleExportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val ctx = context?.applicationContext ?: return@registerForActivityResult
        val app = HushApp.get(ctx)
        app.io.execute {
            val res = runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    EventExporter.rulesJsonStream(app.ruleStore.rules, out)
                } ?: error("Could not open destination")
                app.ruleStore.rules.size
            }
            app.mainHandler.post {
                res.onSuccess { n -> Toast.makeText(ctx, "Backed up $n rule${if (n == 1) "" else "s"}", Toast.LENGTH_SHORT).show() }
                    .onFailure { e -> Toast.makeText(ctx, "Rule backup failed: ${e.message ?: "unknown error"}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private val ruleImportLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val app = context?.applicationContext?.let { HushApp.get(it) } ?: return@registerForActivityResult
        app.io.execute {
            val parsed = runCatching {
                val text = app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: error("Could not read the selected file")
                EventExporter.parseRulesJson(text)
            }
            app.mainHandler.post {
                // Dialogs must be built with the themed Activity context, never the application context.
                val uiCtx = context ?: return@post
                parsed.onSuccess { rules ->
                    if (rules.isEmpty()) {
                        Toast.makeText(uiCtx, "No rules found in that backup file", Toast.LENGTH_LONG).show()
                    } else {
                        MaterialAlertDialogBuilder(uiCtx)
                            .setTitle("Restore ${rules.size} rule${if (rules.size == 1) "" else "s"}?")
                            .setMessage("Imported rules are appended after your existing rules in backup order. IDs and trigger counts are reset; each rule keeps its saved enabled/disabled state.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Restore") { _, _ ->
                                app.io.execute {
                                    val count = runCatching { app.ruleStore.importRules(rules) }.getOrDefault(0)
                                    app.mainHandler.post {
                                        Toast.makeText(uiCtx, "Restored $count rule${if (count == 1) "" else "s"} — check their order in Rules", Toast.LENGTH_LONG).show()
                                        refresh()
                                    }
                                }
                            }
                            .show()
                    }
                }.onFailure { e ->
                    Toast.makeText(uiCtx, "Could not restore rules: ${e.message ?: "invalid backup"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        val app = HushApp.get(ctx)

        view.findViewById<View>(R.id.btn_access).setOnClickListener { SystemUi.openNotificationAccess(ctx) }
        view.findViewById<View>(R.id.btn_notif_perm).setOnClickListener { (activity as? MainActivity)?.requestPostNotifications() }
        view.findViewById<View>(R.id.btn_battery).setOnClickListener { SystemUi.openBatterySettings(ctx) }
        view.findViewById<View>(R.id.btn_rebind).setOnClickListener {
            runCatching {
                android.service.notification.NotificationListenerService.requestRebind(
                    ComponentName(ctx, HushNotificationListener::class.java)
                )
            }
            Toast.makeText(ctx, "Asked Android to reconnect the listener", Toast.LENGTH_SHORT).show()
            refresh()
        }
        view.findViewById<View>(R.id.btn_exact_alarm).setOnClickListener {
            if (Build.VERSION.SDK_INT >= 31) {
                runCatching {
                    startActivity(
                        android.content.Intent(
                            android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:${ctx.packageName}")
                        )
                    )
                }.onFailure {
                    Toast.makeText(ctx, "Open Settings → Apps → Special access → Alarms & reminders to allow Hushline.", Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(ctx, "Exact alarms are already available on this Android version.", Toast.LENGTH_SHORT).show()
            }
        }

        val swAuto = view.findViewById<MaterialSwitch>(R.id.switch_autopilot_settings)
        swAuto.isChecked = app.prefs.autopilotEnabled
        swAuto.setOnCheckedChangeListener { _, checked ->
            app.prefs.autopilotEnabled = checked
            updateIntelligenceText()
        }
        val rg = view.findViewById<RadioGroup>(R.id.rg_autopilot_level)
        when (app.prefs.autopilotLevel) {
            AutopilotLevels.CONSERVATIVE -> rg.check(R.id.rb_conservative)
            AutopilotLevels.AGGRESSIVE -> rg.check(R.id.rb_aggressive)
            else -> rg.check(R.id.rb_balanced)
        }
        rg.setOnCheckedChangeListener { _, id ->
            app.prefs.autopilotLevel = when (id) {
                R.id.rb_conservative -> AutopilotLevels.CONSERVATIVE
                R.id.rb_aggressive -> AutopilotLevels.AGGRESSIVE
                else -> AutopilotLevels.BALANCED
            }
            updateIntelligenceText()
        }

        val swPers = view.findViewById<MaterialSwitch>(R.id.switch_personalization)
        swPers.isChecked = app.prefs.personalizationEnabled
        swPers.setOnCheckedChangeListener { _, checked -> app.prefs.personalizationEnabled = checked }

        view.findViewById<View>(R.id.btn_reset_personalization).setOnClickListener {
            MaterialAlertDialogBuilder(ctx)
                .setTitle("Reset learned weights?")
                .setMessage("The personal ranker goes back to its out-of-the-box priors. Your notification log and habit counts stay intact.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset") { _, _ ->
                    app.ranker.setState(PersonalRanker.defaultWeights(), 0)
                    app.prefs.resetPersonalization()
                    Toast.makeText(ctx, "Personal weights reset", Toast.LENGTH_SHORT).show()
                    updateIntelligenceText()
                }
                .show()
        }

        val retention = view.findViewById<Spinner>(R.id.spinner_retention)
        val selected = retentionValues.indexOf(app.prefs.retentionDays).takeIf { it >= 0 } ?: 2
        SpinnerUtil.setup(retention, retentionLabels, selected) { pos ->
            val days = retentionValues.getOrElse(pos) { 90 }
            if (app.prefs.retentionDays != days) {
                app.prefs.retentionDays = days
                app.prefs.lastPurgeAt = 0L
                app.io.execute {
                    runCatching { app.runRetentionIfDue() }
                    com.leothefleo49.hushline.ChangeBus.notifyChanged()
                }
                refreshDataStats()
            }
        }

        val swVip = view.findViewById<MaterialSwitch>(R.id.switch_vip)
        swVip.isChecked = app.prefs.vipEnabled
        swVip.setOnCheckedChangeListener { _, checked ->
            app.prefs.vipEnabled = checked
            refresh()
        }
        view.findViewById<View>(R.id.btn_edit_vip).setOnClickListener { editVipList() }

        view.findViewById<View>(R.id.btn_export_events).setOnClickListener { ExportDialogFragment.show(parentFragmentManager) }
        view.findViewById<View>(R.id.btn_import_rules).setOnClickListener { ruleImportLauncher.launch(arrayOf("*/*")) }
        view.findViewById<View>(R.id.btn_export_rules).setOnClickListener {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
            ruleExportLauncher.launch("hushline-rules-$stamp.json")
        }
        view.findViewById<View>(R.id.btn_clear_log).setOnClickListener {
            MaterialAlertDialogBuilder(ctx)
                .setTitle("Delete all logged notifications?")
                .setMessage("This permanently removes the local notification log, pending digests, reminders, cooldown timers, and habit statistics. Rules and learned weights are kept. This cannot be undone.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete everything") { _, _ ->
                    app.io.execute {
                        runCatching {
                            app.db.deleteAllEvents()
                            app.db.deleteAllHabits()
                            app.habits.clear()
                            app.prefs.clearCooldowns()
                            AlarmScheduler.rescheduleAll(ctx)
                            (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancelAll()
                        }
                        app.mainHandler.post {
                            Toast.makeText(ctx, "Notification history deleted", Toast.LENGTH_SHORT).show()
                            refresh()
                        }
                        com.leothefleo49.hushline.ChangeBus.notifyChanged()
                    }
                }
                .show()
        }

        view.findViewById<TextView>(R.id.tv_about_version).text = "Hushline ${BuildConfig.VERSION_NAME}"
    }

    private fun editVipList() {
        val ctx = requireContext()
        val app = HushApp.get(ctx)
        val edit = EditText(ctx).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 4
            maxLines = 8
            hint = "Mom\nFamily group\nschool pickup\n+1 555 0100"
            setText(app.prefs.vipTermsRaw.replace(", ", "\n"))
            setSelection(text.length)
        }
        val container = FrameLayout(ctx).apply {
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(edit, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle("VIP people & words")
            .setMessage("One name, phrase, or number per line (commas also work). Matching is case-insensitive across the title, sender, chat name, and message text. VIPs always break through rules and Autopilot while the switch above is on.")
            .setView(container)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Clear") { _, _ ->
                app.prefs.vipTermsRaw = ""
                refresh()
            }
            .setPositiveButton("Save") { _, _ ->
                app.prefs.vipTermsRaw = edit.text.toString().replace('\n', ',')
                refresh()
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun refresh() {
        val v = view ?: return
        val ctx = requireContext()
        val app = HushApp.get(ctx)
        val access = SystemUi.hasNotificationAccess(ctx)
        val connected = HushNotificationListener.connected
        val accessView = v.findViewById<TextView>(R.id.tv_access_status)
        accessView.text = when {
            access && connected -> "Notification access: on · listener connected and protecting this device."
            access -> "Notification access: on · waiting for Android to bind the listener. Tap Reconnect below if this persists."
            else -> "Notification access: off · Hushline cannot see or quiet notifications yet."
        }
        (v.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_access)).text =
            if (access) "Open notification access" else getString(R.string.enable_access)

        val canPost = SystemUi.canPostNotifications(ctx)
        v.findViewById<TextView>(R.id.tv_notif_status).text = if (canPost)
            "Hushline notifications: allowed · silent copies, digests, code cards, and alerts can be posted."
        else "Hushline notifications: blocked · silent copies, digests, code cards, and alerts cannot be posted."
        (v.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_notif_perm)).text =
            if (Build.VERSION.SDK_INT >= 33 && !SystemUi.hasPostPermission(ctx)) "Allow notifications" else "Open notification settings"

        val exactOk = AlarmScheduler.canScheduleExact(ctx)
        val exactView = v.findViewById<TextView>(R.id.tv_exact_alarm)
        val exactBtn = v.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_exact_alarm)
        if (Build.VERSION.SDK_INT < 31) {
            exactView.text = "Exact timing for digests & reminders: on (not restricted on this Android version)."
            exactBtn.visibility = View.GONE
        } else if (exactOk) {
            exactView.text = "Exact timing for digests & reminders: on. Scheduled releases and repeat alerts fire on time."
            exactBtn.visibility = View.GONE
        } else {
            exactView.text = "Exact timing for digests & reminders: off — Android may batch alarms and delay them by up to about a minute."
            exactBtn.visibility = View.VISIBLE
            exactBtn.text = "Allow exact timing"
        }

        v.findViewById<MaterialSwitch>(R.id.switch_autopilot_settings).isChecked = app.prefs.autopilotEnabled
        v.findViewById<MaterialSwitch>(R.id.switch_personalization).isChecked = app.prefs.personalizationEnabled
        val rg = v.findViewById<RadioGroup>(R.id.rg_autopilot_level)
        val want = when (app.prefs.autopilotLevel) {
            AutopilotLevels.CONSERVATIVE -> R.id.rb_conservative
            AutopilotLevels.AGGRESSIVE -> R.id.rb_aggressive
            else -> R.id.rb_balanced
        }
        if (rg.checkedRadioButtonId != want) rg.check(want)
        v.findViewById<MaterialSwitch>(R.id.switch_vip).isChecked = app.prefs.vipEnabled
        val vipTerms = app.prefs.vipTerms()
        v.findViewById<TextView>(R.id.tv_vip_summary).text = if (vipTerms.isEmpty()) {
            "No VIPs yet — add names like Mom, partner, boss, or “school pickup”."
        } else {
            "VIPs: " + vipTerms.joinToString(", ").take(160) + if (!app.prefs.vipEnabled) " · currently frozen" else " · always break through"
        }
        updateIntelligenceText()
        refreshDataStats()
    }

    private fun updateIntelligenceText() {
        val v = view ?: return
        val app = HushApp.get(requireContext())
        val net = app.engine.net
        val avgNs = app.prefs.lifetimeAvgInferenceNs
        val speed = when {
            avgNs <= 0L -> "not measured yet"
            avgNs < 1_000_000L -> "%.1f µs avg analysis over ${app.prefs.lifetimeAnalyses} events".format(avgNs / 1000.0)
            else -> "%.2f ms avg analysis over ${app.prefs.lifetimeAnalyses} events".format(avgNs / 1_000_000.0)
        }
        v.findViewById<TextView>(R.id.tv_engine_stats).text = buildString {
            append("Model: ${net.parameterCount} parameters · ${Format.bytes(net.weightBytes.toLong())} int8 weights · $speed\n")
            append("Personal ranker: ${app.ranker.updates} updates · ${if (app.prefs.personalizationEnabled) "learning on" else "frozen (still used for predictions)"}\n")
            append("Autopilot: ${AutopilotLevels.label(app.prefs.autopilotLevel)} · threshold ${Format.score(AutopilotLevels.threshold(app.prefs.autopilotLevel))} engagement")
        }
    }

    private fun refreshDataStats() {
        val v = view ?: return
        val app = HushApp.get(requireContext())
        app.io.execute {
            val count = runCatching { app.db.countEvents() }.getOrDefault(0L)
            val size = runCatching { app.db.readableDatabase.path?.let { java.io.File(it).length() } ?: 0L }.getOrDefault(0L)
            val last = app.prefs.lastExportAt
            app.mainHandler.post {
                val vv = view ?: return@post
                if (!isAdded) return@post
                val days = app.prefs.retentionDays
                val retentionText = if (days <= 0) "kept until you delete them" else "auto-purged after $days days"
                val exportText = if (last > 0) " · last export ${Format.relative(last)}" else " · never exported yet"
                vv.findViewById<TextView>(R.id.tv_data_stats).text =
                    "$count logged notification event${if (count == 1L) "" else "s"} · ${Format.bytes(size)} on disk · $retentionText$exportText"
            }
        }
    }
}
