package com.leothefleo49.hushline.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.leothefleo49.hushline.ChangeBus
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.ActionType
import com.leothefleo49.hushline.core.AppStat
import com.leothefleo49.hushline.core.ConditionSet
import com.leothefleo49.hushline.core.Format
import com.leothefleo49.hushline.core.HourBucket
import com.leothefleo49.hushline.core.LogEvent
import com.leothefleo49.hushline.core.NotificationType
import com.leothefleo49.hushline.core.Rule
import com.leothefleo49.hushline.core.RuleAction
import com.leothefleo49.hushline.core.TimeCondition
import com.leothefleo49.hushline.core.Tri
import com.leothefleo49.hushline.data.Totals

class InsightsFragment : Fragment(R.layout.fragment_insights), Refreshable {

    private val listener: () -> Unit = { refresh() }

    private data class InsightData(
        val totals: Totals,
        val hours: List<HourBucket>,
        val apps: List<AppStat>,
        val suggestions: List<Rule>,
        val groupEvents: Int,
    )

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
        // Model card (static-ish values can update instantly).
        val net = app.engine.net
        v.findViewById<TextView>(R.id.tv_model_arch).text = "${net.inputs} → ${net.hidden} → ${net.outputs} · int8 MLP · ${net.parameterCount} params"
        v.findViewById<TextView>(R.id.tv_model_size).text = Format.bytes(net.weightBytes.toLong())
        val avgNs = app.prefs.lifetimeAvgInferenceNs
        v.findViewById<TextView>(R.id.tv_model_speed).text = when {
            avgNs <= 0L -> "— µs"
            avgNs < 1_000_000L -> "%.1f µs".format(avgNs / 1000.0)
            else -> "%.2f ms".format(avgNs / 1_000_000.0)
        }
        v.findViewById<TextView>(R.id.tv_model_analyzed).text = app.prefs.lifetimeAnalyses.toString()
        v.findViewById<TextView>(R.id.tv_model_speed).contentDescription = "Measured average analysis time in microseconds"

        app.io.execute {
            val now = System.currentTimeMillis()
            val since = now - 7L * 24 * 60 * 60_000L
            val totals = runCatching { app.db.getTotals(since) }.getOrDefault(Totals())
            val hours = runCatching { app.db.getHourBuckets(since) }.getOrDefault(emptyList())
            val apps = runCatching { app.db.getAppStats(since) }.getOrDefault(emptyList())
            val events = runCatching { app.db.getEventsSince(since, 4000) }.getOrDefault(emptyList())
            val groupCount = events.count { it.isGroupChat }
            val promoCount = events.count { it.type == NotificationType.PROMO || it.neuralPromo >= 0.7f }
            val existing = app.ruleStore.rules
            val suggestions = buildSuggestions(apps, groupCount, promoCount, hours, events, existing, app)
            app.mainHandler.post {
                if (!isAdded) return@post
                val vv = view ?: return@post
                bind(vv, InsightData(totals, hours, apps, suggestions, groupCount))
            }
        }
    }

    private fun buildSuggestions(
        apps: List<AppStat>,
        groupCount: Int,
        promoCount: Int,
        hours: List<HourBucket>,
        events: List<LogEvent>,
        existing: List<Rule>,
        app: HushApp,
    ): List<Rule> {
        val out = mutableListOf<Rule>()
        // 1. Noisy apps the user rarely opens.
        for (st in apps) {
            if (out.size >= 2) break
            if (st.total < 6) continue
            val label = app.appInfo.label(st.pkg)
            // Skip apps already explicitly covered by an enabled rule for that package.
            if (existing.any { it.enabled && st.pkg in it.conditions.packages }) continue
            val openRate = st.engaged.toFloat() / st.total.coerceAtLeast(1)
            val notSuppressed = st.suppressed < st.total / 2
            if (openRate < 0.12f && notSuppressed) {
                out += Rule(
                    name = "Digest ${label}",
                    conditions = ConditionSet(packages = listOf(st.pkg)),
                    action = RuleAction(type = ActionType.DIGEST, minutes = 120, urgentBreakthrough = true),
                )
            }
        }
        // 2. Group chat cooldown.
        if (groupCount >= 4 && existing.none { it.enabled && it.conditions.groupChat == Tri.YES }) {
            out += Rule(
                name = "Group chat cooldown",
                conditions = ConditionSet(groupChat = Tri.YES),
                action = RuleAction(type = ActionType.COOLDOWN, minutes = 15, urgentBreakthrough = true),
            )
        }
        // 3. Promo noise.
        if (promoCount >= 4 && existing.none { it.enabled && it.conditions.minPromo != null }) {
            out += Rule(
                name = "Dismiss promos & marketing",
                conditions = ConditionSet(minPromo = 0.65f),
                action = RuleAction(type = ActionType.DISMISS, urgentBreakthrough = true),
            )
        }
        // 4. Busiest hours digest.
        val peak = hours.maxByOrNull { it.total }
        if (peak != null && peak.total >= 5) {
            val startMin = peak.hour * 60
            val endHour = (peak.hour + 3) % 24
            val already = existing.any {
                it.enabled && it.action.type == ActionType.DIGEST && it.conditions.time?.startMinute == startMin
            }
            if (!already) {
                val h = peak.hour
                val h12 = when {
                    h == 0 -> "12 AM"
                    h < 12 -> "$h AM"
                    h == 12 -> "12 PM"
                    else -> "${h - 12} PM"
                }
                out += Rule(
                    name = "Digest during your $h12 peak",
                    conditions = ConditionSet(
                        types = setOf(NotificationType.SOCIAL, NotificationType.NEWS, NotificationType.PROMO, NotificationType.DELIVERY, NotificationType.TRANSACTION),
                        time = TimeCondition(startMinute = startMin, endMinute = endHour * 60, daysMask = 0x7F),
                    ),
                    action = RuleAction(type = ActionType.DIGEST, minutes = 0, urgentBreakthrough = true),
                )
            }
        }
        return out.take(4)
    }

    private fun bind(v: View, data: InsightData) {
        val ctx = requireContext()
        val app = HushApp.get(ctx)
        v.findViewById<TextView>(R.id.tv_model_signals).text = data.totals.feedback.toString()

        val chart = v.findViewById<HourChartView>(R.id.hour_chart)
        chart.setData(data.hours)
        val peak = data.hours.maxByOrNull { it.total }
        v.findViewById<TextView>(R.id.tv_rhythm_summary).text = if (peak != null && data.totals.total > 0) {
            val quietPct = if (data.totals.total > 0) data.totals.suppressed * 100 / data.totals.total else 0
            "Last 7 days · busiest around ${"%02d".format(peak.hour)}:00 · ${data.totals.suppressed} of ${data.totals.total} quieted ($quietPct%)"
        } else "Last 7 days by hour of day · no data yet"

        val appsContainer = v.findViewById<LinearLayout>(R.id.apps_container)
        appsContainer.removeAllViews()
        val topApps = data.apps.take(5)
        v.findViewById<View>(R.id.tv_apps_empty).visibility = if (topApps.isEmpty()) View.VISIBLE else View.GONE
        val inflater = LayoutInflater.from(ctx)
        for (st in topApps) {
            val row = inflater.inflate(R.layout.item_noisy_app, appsContainer, false)
            val icon = row.findViewById<ImageView>(R.id.iv_noisy_icon)
            val d = app.appInfo.icon(st.pkg)
            if (d != null) {
                icon.imageTintList = null
                icon.setImageDrawable(d)
            } else {
                icon.setImageResource(R.drawable.ic_hush_logo)
                icon.imageTintList = ColorStateList.valueOf(ctx.themedColor(androidx.appcompat.R.attr.colorPrimary))
            }
            row.findViewById<TextView>(R.id.tv_noisy_name).text = st.appLabel.ifBlank { app.appInfo.label(st.pkg) }
            row.findViewById<TextView>(R.id.tv_noisy_total).text = "${st.total} in 7d"
            val rate = if (st.total > 0) (st.suppressed * 100 / st.total).toInt() else 0
            row.findViewById<TextView>(R.id.tv_noisy_stats).text =
                "$rate% quieted · ${st.engaged} opened · ${st.ignored} swiped" + if (st.risk > 0) " · ${st.risk} leak risk" else ""
            row.findViewById<LinearProgressIndicator>(R.id.progress_noisy).setProgressCompat(rate, false)
            row.setOnClickListener {
                (activity as? MainActivity)?.openLogForPackage(st.pkg, app.appInfo.label(st.pkg))
            }
            appsContainer.addView(row)
        }

        val sugContainer = v.findViewById<LinearLayout>(R.id.suggestions_container)
        sugContainer.removeAllViews()
        v.findViewById<View>(R.id.tv_suggestions_none).visibility = if (data.suggestions.isEmpty()) View.VISIBLE else View.GONE
        for (rule in data.suggestions) {
            val card = inflater.inflate(R.layout.item_suggestion, sugContainer, false)
            card.findViewById<TextView>(R.id.tv_suggestion_title).text = rule.name
            card.findViewById<TextView>(R.id.tv_suggestion_body).text = suggestionReason(rule, data, app)
            card.findViewById<View>(R.id.btn_suggestion_create).setOnClickListener {
                startActivity(RuleEditorActivity.prefillIntent(requireContext(), rule))
            }
            sugContainer.addView(card)
        }
    }

    private fun suggestionReason(rule: Rule, data: InsightData, app: HushApp): String {
        return when {
            rule.action.type == ActionType.COOLDOWN && rule.conditions.groupChat == Tri.YES ->
                "You received ${data.groupEvents} group-chat notifications in the last 7 days. Let the first one alert per chat, suppress repeats for 15 minutes, and let urgent mentions break through."
            rule.action.type == ActionType.DISMISS && rule.conditions.minPromo != null ->
                "Your log shows a steady stream of marketing-style notifications. This uses the neural promo score (≥ 65%) so urgent messages still pass."
            rule.conditions.time != null ->
                "Your busiest window starts at ${Format.timeLabel(rule.conditions.time!!.startMinute)}. Batch social, news, promo, delivery, and order updates for 3 hours, then get one digest. Urgent items still break through."
            rule.conditions.packages.isNotEmpty() -> {
                val pkg = rule.conditions.packages.first()
                val st = data.apps.firstOrNull { it.pkg == pkg }
                val total = st?.total ?: 0
                val opened = st?.engaged ?: 0
                "You got $total notifications from ${app.appInfo.label(pkg)} in 7 days but opened only $opened. Batch them into a digest every 2 hours so you can catch up at once."
            }
            else -> RuleDescriberSummary(rule, app)
        }
    }

    private fun RuleDescriberSummary(rule: Rule, app: HushApp): String =
        com.leothefleo49.hushline.core.RuleDescriber.conditionLines(rule) { app.appInfo.label(it) }.joinToString(" · ")
}
