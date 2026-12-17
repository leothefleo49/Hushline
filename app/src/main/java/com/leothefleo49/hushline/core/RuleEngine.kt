package com.leothefleo49.hushline.core

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

object TimeEvaluator {
    /** Monday = bit 0 ... Sunday = bit 6. */
    fun dayIndex(cal: Calendar): Int = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7

    fun matches(tc: TimeCondition, now: Long, tz: TimeZone = TimeZone.getDefault()): Boolean {
        if (!tc.enabled) return true
        val cal = Calendar.getInstance(tz).apply { timeInMillis = now }
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val today = dayIndex(cal)
        val start = tc.startMinute.coerceIn(0, 1439)
        val end = tc.endMinute.coerceIn(0, 1439)
        if (start == end) return tc.daysMask and (1 shl today) != 0
        return if (start < end) {
            nowMin >= start && nowMin < end && tc.daysMask and (1 shl today) != 0
        } else {
            (nowMin >= start && tc.daysMask and (1 shl today) != 0) ||
                (nowMin < end && tc.daysMask and (1 shl ((today + 6) % 7)) != 0)
        }
    }

    /** First minute boundary after [now] at which the rule's schedule window is no longer active. */
    fun nextWindowEnd(tc: TimeCondition, now: Long, tz: TimeZone = TimeZone.getDefault()): Long {
        if (!tc.enabled) return now + 60 * 60_000L
        val cal = Calendar.getInstance(tz)
        val start = tc.startMinute.coerceIn(0, 1439)
        val end = tc.endMinute.coerceIn(0, 1439)
        for (d in 0..8) {
            cal.timeInMillis = now
            cal.add(Calendar.DAY_OF_YEAR, d)
            if (start == end) {
                // All-day window: release at the same clock time on the next selected day.
                cal.set(Calendar.HOUR_OF_DAY, end / 60)
                cal.set(Calendar.MINUTE, end % 60)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                if (d == 0) cal.add(Calendar.DAY_OF_YEAR, 1)
            } else {
                cal.set(Calendar.HOUR_OF_DAY, end / 60)
                cal.set(Calendar.MINUTE, end % 60)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
            }
            val candidate = cal.timeInMillis
            if (candidate > now && matches(tc, candidate - 60_000L, tz)) return candidate
        }
        return now + 60 * 60_000L
    }
}

class CooldownTracker(
    private val storage: MutableMap<String, Long> = mutableMapOf(),
    private val onMark: ((String, Long) -> Unit)? = null,
) {
    fun key(ruleId: Long, snapshot: NotificationSnapshot): String {
        val scope = when {
            snapshot.isGroupChat -> snapshot.conversationTitle?.takeIf { it.isNotBlank() }
                ?: snapshot.title.ifBlank { snapshot.groupKey.orEmpty() }
            snapshot.messagingStyle -> snapshot.conversationTitle?.takeIf { it.isNotBlank() }
                ?: snapshot.sender.ifBlank { snapshot.title }
            else -> ""
        }.lowercase(Locale.ROOT).take(80)
        return "$ruleId|${snapshot.pkg}|$scope"
    }

    fun lastAt(key: String): Long = storage[key] ?: 0L

    fun mark(key: String, at: Long) {
        storage[key] = at
        onMark?.invoke(key, at)
    }
}

object RuleEngine {

    fun evaluate(
        snapshot: NotificationSnapshot,
        analysis: NotificationAnalysis,
        rules: List<Rule>,
        ctx: DeviceContext,
        now: Long = ctx.now,
        cooldown: CooldownTracker = CooldownTracker(),
    ): PlannedAction {
        for (rule in rules) {
            if (!rule.enabled) continue
            if (!matchesConditions(rule.conditions, snapshot, analysis, ctx, now)) continue
            val action = rule.action
            val suppressLike = ActionType.isSuppress(action.type) ||
                (action.type == ActionType.LIVE_SUMMARY && !action.summaryKeepOriginals)
            if (action.urgentBreakthrough && suppressLike &&
                UrgentGate.qualifies(snapshot, analysis)
            ) {
                return PlannedAction.Allow(
                    decision = Decisions.BREAKTHROUGH,
                    detail = "Urgent breakthrough · rule \"${rule.name}\" stepped aside",
                    ruleId = rule.id,
                    ruleName = rule.name,
                )
            }
            when (action.type) {
                ActionType.BLOCK -> return PlannedAction.Suppress(Decisions.BLOCKED, rule.id, rule.name, MirrorMode.NONE)
                ActionType.DISMISS -> return PlannedAction.Suppress(Decisions.DISMISSED, rule.id, rule.name, MirrorMode.NONE)
                ActionType.MUTE -> return PlannedAction.Suppress(Decisions.MUTED, rule.id, rule.name, MirrorMode.SILENT)
                ActionType.REDACT -> return PlannedAction.Suppress(
                    Decisions.REDACTED, rule.id, rule.name, MirrorMode.REDACT,
                    detail = if (action.redactTitle) "Title and content hidden" else "Content hidden"
                )
                ActionType.SNOOZE -> return PlannedAction.Suppress(
                    Decisions.SNOOZED, rule.id, rule.name, MirrorMode.NONE,
                    snoozeMinutes = action.minutes.coerceIn(1, 10080),
                )
                ActionType.DIGEST -> return PlannedAction.Suppress(
                    Decisions.COMPRESSED, rule.id, rule.name, MirrorMode.NONE,
                    digestMinutes = action.minutes.coerceIn(0, 10080),
                )
                ActionType.COOLDOWN -> {
                    val key = cooldown.key(rule.id, snapshot)
                    val last = cooldown.lastAt(key)
                    val windowMs = action.minutes.coerceIn(1, 10080) * 60_000L
                    return if (last == 0L || now - last >= windowMs) {
                        PlannedAction.Allow(
                            decision = Decisions.COOLDOWN_STARTED,
                            detail = "First notification in ${action.minutes}m cooldown window was allowed",
                            ruleId = rule.id,
                            ruleName = rule.name,
                            cooldownKey = key,
                        )
                    } else {
                        val remainingMin = ((windowMs - (now - last)) / 60_000L).coerceAtLeast(1L)
                        PlannedAction.Suppress(
                            decision = Decisions.COOLDOWN_HELD,
                            ruleId = rule.id,
                            ruleName = rule.name,
                            mirror = if (action.mirror) MirrorMode.SILENT else MirrorMode.NONE,
                            detail = "Suppressed repeat inside ${action.minutes}m cooldown (~${remainingMin}m left)",
                        )
                    }
                }
                ActionType.ALERT -> return PlannedAction.Alert(
                    remind = false, intervalMinutes = 0, sound = action.alertSound,
                    ruleId = rule.id, ruleName = rule.name,
                )
                ActionType.REMIND -> return PlannedAction.Alert(
                    remind = true, intervalMinutes = action.minutes.coerceIn(1, 1440), sound = action.alertSound,
                    ruleId = rule.id, ruleName = rule.name,
                )
                ActionType.AUTO_REPLY -> return PlannedAction.Reply(action.replyText.trim(), rule.id, rule.name)
                ActionType.LIVE_SUMMARY -> return PlannedAction.Summary(
                    ruleId = rule.id,
                    ruleName = rule.name,
                    keepOriginals = action.summaryKeepOriginals,
                    detail = if (action.summaryKeepOriginals) "Added to live summary; original left in shade" else "Moved into live summary group",
                )
                ActionType.EXTRACT_OTP -> return PlannedAction.ExtractOtp(rule.id, rule.name)
            }
        }
        return PlannedAction.Allow()
    }

    /**
     * Optional habit-aware autopilot. Never touches calls, alarms, OTPs, security or anything urgent;
     * only silences items the personal model predicts the user would ignore anyway.
     */
    fun evaluateAutopilot(
        snapshot: NotificationSnapshot,
        analysis: NotificationAnalysis,
        enabled: Boolean,
        threshold: Float,
        screenOn: Boolean,
    ): PlannedAction.Suppress? {
        if (!enabled) return null
        if (snapshot.isOngoing) return null
        val type = analysis.type
        if (type in setOf(
                NotificationType.CALL, NotificationType.MISSED_CALL, NotificationType.ALARM,
                NotificationType.OTP, NotificationType.SECURITY, NotificationType.HEALTH
            )
        ) return null
        if (UrgentGate.qualifies(snapshot, analysis)) return null
        val s = analysis.scores
        if (s.urgent >= 0.55f) return null
        if (snapshot.body.contains("@") && s.urgent >= 0.30f) return null
        // On-screen, be a little stricter: only clearly low-signal notifications are held silently.
        val effectiveThreshold = if (screenOn) threshold * 0.85f else threshold
        if (analysis.engagement >= effectiveThreshold) return null
        // Do not suppress strong direct human messages unless the user has aggressive settings and habits strongly disagree.
        if (s.human >= 0.75f && s.urgent >= 0.25f) return null
        return PlannedAction.Suppress(
            decision = Decisions.AUTOPILOT,
            ruleId = null,
            ruleName = "Autopilot",
            mirror = MirrorMode.SILENT,
            detail = "Predicted ${Format.score(analysis.engagement)} engagement (threshold ${Format.score(effectiveThreshold)})",
        )
    }

    fun matchesConditions(
        c: ConditionSet,
        snapshot: NotificationSnapshot,
        analysis: NotificationAnalysis,
        ctx: DeviceContext,
        now: Long = ctx.now,
    ): Boolean {
        // Apps
        if (c.packages.isNotEmpty() && snapshot.pkg !in c.packages) return false
        if (snapshot.pkg in c.excludePackages) return false

        // Ongoing safety
        when (c.ongoing) {
            OngoingMode.SKIP -> if (snapshot.isOngoing) return false
            OngoingMode.ONLY -> if (!snapshot.isOngoing) return false
            OngoingMode.ANY -> Unit
        }

        // Type and group chat
        if (c.types.isNotEmpty() && analysis.type !in c.types) return false
        when (c.groupChat) {
            Tri.YES -> if (!snapshot.isGroupChat) return false
            Tri.NO -> if (snapshot.isGroupChat) return false
            Tri.ANY -> Unit
        }

        // Neural filters
        val s = analysis.scores
        if (c.minUrgency != null && s.urgent < c.minUrgency) return false
        if (c.minImportance != null && s.important < c.minImportance) return false
        if (c.minPromo != null && s.promo < c.minPromo) return false
        if (c.maxPromo != null && s.promo > c.maxPromo) return false
        if (c.minHuman != null && s.human < c.minHuman) return false
        if (c.minTransactional != null && s.transactional < c.minTransactional) return false

        // Text conditions
        val haystack = snapshot.searchableText.lowercase(Locale.ROOT)
        if (c.includeKeywords.isNotEmpty()) {
            when (c.keywordMode) {
                KeywordMode.ANY -> if (c.includeKeywords.none { haystack.contains(it.lowercase(Locale.ROOT)) }) return false
                KeywordMode.ALL -> if (c.includeKeywords.any { !haystack.contains(it.lowercase(Locale.ROOT)) }) return false
            }
        }
        if (c.excludeKeywords.any { it.isNotBlank() && haystack.contains(it.lowercase(Locale.ROOT)) }) return false
        if (c.senderText.isNotBlank()) {
            val senderHay = listOf(snapshot.title, snapshot.conversationTitle.orEmpty(), snapshot.sender,
                snapshot.senders.joinToString(" ")).joinToString("\n").lowercase(Locale.ROOT)
            val phrases = splitCsv(c.senderText)
            if (phrases.isNotEmpty() && phrases.none { senderHay.contains(it.lowercase(Locale.ROOT)) }) return false
        }
        if (c.regex.isNotBlank()) {
            val rx = runCatching { Regex(c.regex, RegexOption.IGNORE_CASE) }.getOrNull() ?: return false
            if (!rx.containsMatchIn(snapshot.searchableText)) return false
        }

        // Schedule
        c.time?.let { tc ->
            if (tc.enabled && !TimeEvaluator.matches(tc, now)) return false
        }

        // Device context
        val d = c.device
        if (d.screenOn != Tri.ANY && (d.screenOn == Tri.YES) != ctx.screenOn) return false
        if (d.charging != Tri.ANY && (d.charging == Tri.YES) != ctx.charging) return false
        if (d.headphones != Tri.ANY && (d.headphones == Tri.YES) != ctx.headphones) return false
        if (d.network != NetworkCondition.ANY && d.network != ctx.network) return false
        if (d.wifiSsid.isNotBlank() && !ctx.wifiSsid.equals(d.wifiSsid.trim(), ignoreCase = true)) return false
        if (d.audioDeviceName.isNotBlank()) {
            val wanted = d.audioDeviceName.trim().lowercase(Locale.ROOT)
            if (!ctx.audioDeviceName.lowercase(Locale.ROOT).contains(wanted)) return false
        }
        if (d.hasLocation) {
            val lat = ctx.latitude ?: return false
            val lon = ctx.longitude ?: return false
            if (haversineMeters(lat, lon, d.latitude!!, d.longitude!!) > d.radiusMeters.coerceAtLeast(10)) return false
        }

        return true
    }

    /** Great-circle distance in meters between two WGS84 coordinates. */
    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = Math.toRadians(lat2 - lat1)
        val dl = Math.toRadians(lon2 - lon1)
        val a = kotlin.math.sin(dp / 2) * kotlin.math.sin(dp / 2) +
            kotlin.math.cos(p1) * kotlin.math.cos(p2) * kotlin.math.sin(dl / 2) * kotlin.math.sin(dl / 2)
        return 2 * r * kotlin.math.asin(kotlin.math.min(1.0, kotlin.math.sqrt(a)))
    }

    /** When a compress-and-batch rule should release its digest. 0 minutes means "when the schedule window ends". */
    fun digestReleaseAt(rule: Rule, now: Long, tz: TimeZone = TimeZone.getDefault()): Long {
        val minutes = rule.action.minutes
        if (minutes > 0) return now + minutes.coerceIn(1, 10080) * 60_000L
        val tc = rule.conditions.time
        return if (tc != null && tc.enabled) {
            TimeEvaluator.nextWindowEnd(tc, now, tz).coerceAtLeast(now + 30_000L)
        } else {
            now + 60 * 60_000L
        }
    }

    fun splitCsv(value: String): List<String> =
        value.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

object AutopilotLevels {
    const val CONSERVATIVE = "conservative"
    const val BALANCED = "balanced"
    const val AGGRESSIVE = "aggressive"

    fun threshold(level: String): Float = when (level) {
        CONSERVATIVE -> 0.22f
        AGGRESSIVE -> 0.48f
        else -> 0.34f
    }

    fun label(level: String): String = when (level) {
        CONSERVATIVE -> "Conservative"
        AGGRESSIVE -> "Aggressive"
        else -> "Balanced"
    }
}

/** VIP senders/words that always bypass suppression when the global VIP switch is on. */
object VipGate {
    fun match(snapshot: NotificationSnapshot, vipTerms: List<String>): String? {
        if (vipTerms.isEmpty()) return null
        val haystack = listOf(
            snapshot.title, snapshot.sender, snapshot.conversationTitle.orEmpty(),
            snapshot.senders.joinToString(" "), snapshot.body, snapshot.subText.orEmpty(),
        ).joinToString("\n").lowercase(Locale.ROOT)
        return vipTerms.firstOrNull { it.isNotBlank() && haystack.contains(it.trim().lowercase(Locale.ROOT)) }
    }
}

object RuleDescriber {
    fun soundLabel(sound: String): String = when {
        sound == "alarm" -> "alarm"
        sound == "chime" -> "chime"
        sound == "silent" -> "silent popup"
        sound.startsWith("custom:") -> "custom sound"
        else -> sound
    }

    fun actionLine(rule: Rule): String {
        val a = rule.action
        val base = when (a.type) {
            ActionType.BLOCK -> "Block instantly"
            ActionType.DISMISS -> "Auto-dismiss"
            ActionType.MUTE -> "Mute · silent copy stays in shade"
            ActionType.REDACT -> if (a.redactTitle) "Redact title + content" else "Redact content"
            ActionType.SNOOZE -> "Snooze for ${Format.durationMinutesLabel(a.minutes)}"
            ActionType.DIGEST -> if (a.minutes == 0) "Compress & batch · release when schedule ends" else "Compress & batch · one digest after ${Format.durationMinutesLabel(a.minutes)}"
            ActionType.COOLDOWN -> "Cooldown ${Format.durationMinutesLabel(a.minutes)} · repeats go to ${if (a.mirror) "silent copies" else "history"}"
            ActionType.ALERT -> "Custom alert · ${soundLabel(a.alertSound)}"
            ActionType.REMIND -> "Remind every ${Format.durationMinutesLabel(a.minutes)} · ${soundLabel(a.alertSound)}"
            ActionType.AUTO_REPLY -> "Auto-reply: “${a.replyText.take(48).ifBlank { "(no reply text)" }}${if (a.replyText.length > 48) "…" else ""}”"
            ActionType.LIVE_SUMMARY -> if (a.summaryKeepOriginals) "Live summary group · originals stay in shade" else "Live summary group · one silent grouped card"
            ActionType.EXTRACT_OTP -> "Extract code as silent tap-to-copy card"
        }
        return if (a.urgentBreakthrough && ActionType.isSuppress(a.type)) "$base · lets urgent through" else base
    }

    fun conditionLines(rule: Rule, appLabel: (String) -> String): List<String> {
        val c = rule.conditions
        val out = mutableListOf<String>()
        out += if (c.packages.isEmpty()) "Any app" else "Apps: " + c.packages.joinToString(", ") { appLabel(it) }
        if (c.excludePackages.isNotEmpty()) out += "Except: " + c.excludePackages.joinToString(", ") { appLabel(it) }
        if (c.types.isNotEmpty()) out += "Types: " + c.types.joinToString(", ") { it.label }
        if (c.groupChat == Tri.YES) out += "Group chats only"
        if (c.groupChat == Tri.NO) out += "Not group chats"
        if (c.includeKeywords.isNotEmpty()) {
            val word = if (c.keywordMode == KeywordMode.ALL) "all of" else "any of"
            out += "Contains $word: " + c.includeKeywords.joinToString(", ") { "\"$it\"" }
        }
        if (c.excludeKeywords.isNotEmpty()) out += "Without: " + c.excludeKeywords.joinToString(", ") { "\"$it\"" }
        if (c.senderText.isNotBlank()) out += "Sender/chat: ${c.senderText}"
        if (c.regex.isNotBlank()) out += "Regex: ${c.regex}"
        val neural = mutableListOf<String>()
        c.minUrgency?.let { neural += "urgency ≥ ${Format.score(it)}" }
        c.minImportance?.let { neural += "importance ≥ ${Format.score(it)}" }
        c.minPromo?.let { neural += "promo ≥ ${Format.score(it)}" }
        c.maxPromo?.let { neural += "promo ≤ ${Format.score(it)}" }
        c.minHuman?.let { neural += "human ≥ ${Format.score(it)}" }
        c.minTransactional?.let { neural += "transactional ≥ ${Format.score(it)}" }
        if (neural.isNotEmpty()) out += "Smart: " + neural.joinToString(", ")
        c.time?.takeIf { it.enabled }?.let {
            out += "${Format.timeLabel(it.startMinute)}–${Format.timeLabel(it.endMinute)} · ${it.daysLabel()}"
        }
        val d = c.device
        if (d.isActive) {
            val bits = mutableListOf<String>()
            if (d.screenOn != Tri.ANY) bits += "screen ${if (d.screenOn == Tri.YES) "on" else "off"}"
            if (d.charging != Tri.ANY) bits += if (d.charging == Tri.YES) "charging" else "on battery"
            if (d.headphones != Tri.ANY) bits += if (d.headphones == Tri.YES) "headphones" else "no headphones"
            if (d.network != NetworkCondition.ANY) bits += d.network.name.lowercase(Locale.ROOT)
            if (d.wifiSsid.isNotBlank()) bits += "Wi-Fi “${d.wifiSsid}”"
            if (d.audioDeviceName.isNotBlank()) bits += "audio device contains “${d.audioDeviceName}”"
            if (d.hasLocation) bits += "within ${d.radiusMeters}m of ${"%.4f".format(Locale.US, d.latitude)}, ${"%.4f".format(Locale.US, d.longitude)}"
            out += "When " + bits.joinToString(", ")
        }
        if (c.ongoing == OngoingMode.ONLY) out += "Ongoing notifications only"
        if (out.isEmpty()) out += "No conditions"
        return out
    }

    fun shortSummary(rule: Rule, appLabel: (String) -> String): String {
        val c = rule.conditions
        val parts = mutableListOf<String>()
        parts += if (c.packages.isEmpty()) "Any app" else c.packages.take(2).joinToString(", ") { appLabel(it) } +
            if (c.packages.size > 2) " +${c.packages.size - 2}" else ""
        if (c.types.isNotEmpty()) parts += c.types.take(2).joinToString(", ") { it.label } + if (c.types.size > 2) " +${c.types.size - 2}" else ""
        if (c.groupChat == Tri.YES) parts += "group chats"
        if (c.includeKeywords.isNotEmpty()) parts += "“${c.includeKeywords.first()}”" + if (c.includeKeywords.size > 1) " +${c.includeKeywords.size - 1}" else ""
        if (c.includeKeywords.isEmpty() && c.types.isEmpty() && c.packages.isEmpty() && c.groupChat == Tri.ANY) {
            if (c.includeKeywords.isNotEmpty()) parts += "keywords"
            if (c.hasNeuralFilter) parts += "smart signals"
            if (c.time != null) parts += "${Format.timeLabel(c.time.startMinute)}–${Format.timeLabel(c.time.endMinute)}"
            if (c.device.isActive) parts += "device context"
        }
        return parts.distinct().joinToString(" · ")
    }
}
