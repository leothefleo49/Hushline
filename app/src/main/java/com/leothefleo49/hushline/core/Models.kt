package com.leothefleo49.hushline.core

import org.json.JSONArray
import org.json.JSONObject

// ---------------------------------------------------------------------------
// Notification types
// ---------------------------------------------------------------------------

enum class NotificationType(val label: String) {
    MESSAGE("Message"),
    GROUP_CHAT("Group chat"),
    OTP("Verification code"),
    CALL("Call"),
    MISSED_CALL("Missed call"),
    EMAIL("Email"),
    CALENDAR("Calendar"),
    ALARM("Alarm"),
    REMINDER("Reminder"),
    PROMO("Promo / marketing"),
    NEWS("News"),
    SOCIAL("Social"),
    DELIVERY("Delivery"),
    TRANSACTION("Order / payment"),
    SECURITY("Security"),
    TRAVEL("Travel"),
    HEALTH("Health"),
    MEDIA("Media"),
    DOWNLOAD("Download"),
    NAVIGATION("Navigation"),
    SYSTEM("System"),
    SENSITIVE("Hidden by Android (sensitive)"),
    OTHER("Other");

    companion object {
        fun fromName(value: String?): NotificationType =
            entries.firstOrNull { it.name == value } ?: OTHER
    }
}

// ---------------------------------------------------------------------------
// Decisions, outcomes, timing verdicts
// ---------------------------------------------------------------------------

object Decisions {
    const val ALLOWED = "ALLOWED"
    const val BREAKTHROUGH = "BREAKTHROUGH"
    const val RESUMED = "RESUMED"
    const val BLOCKED = "BLOCKED"
    const val DISMISSED = "DISMISSED"
    const val MUTED = "MUTED"
    const val REDACTED = "REDACTED"
    const val SNOOZED = "SNOOZED"
    const val COMPRESSED = "COMPRESSED"
    const val COOLDOWN_STARTED = "COOLDOWN_STARTED"
    const val COOLDOWN_HELD = "COOLDOWN_HELD"
    const val ALERTED = "ALERTED"
    const val REMINDING = "REMINDING"
    const val OTP_EXTRACTED = "OTP_EXTRACTED"
    const val AUTOPILOT = "AUTOPILOT"
    const val RESTORED = "RESTORED"
    const val REPLIED = "REPLIED"
    const val LIVE_SUMMARY = "LIVE_SUMMARY"

    fun label(decision: String): String = when (decision) {
        ALLOWED -> "Allowed"
        BREAKTHROUGH -> "Urgent breakthrough"
        RESUMED -> "Returned from snooze"
        BLOCKED -> "Blocked"
        DISMISSED -> "Dismissed"
        MUTED -> "Muted"
        REDACTED -> "Redacted"
        SNOOZED -> "Snoozed"
        COMPRESSED -> "Compressed"
        COOLDOWN_STARTED -> "Cooldown started"
        COOLDOWN_HELD -> "Cooldown held"
        ALERTED -> "Alerted"
        REMINDING -> "Reminding"
        OTP_EXTRACTED -> "Code extracted"
        AUTOPILOT -> "Autopilot"
        RESTORED -> "Restored"
        REPLIED -> "Auto-replied"
        LIVE_SUMMARY -> "Live summary"
        else -> decision
    }

    fun isSuppression(decision: String): Boolean = decision in setOf(
        BLOCKED, DISMISSED, MUTED, REDACTED, SNOOZED, COMPRESSED, COOLDOWN_HELD, AUTOPILOT
    )

    fun isVisibleQuiet(decision: String): Boolean = decision in setOf(
        MUTED, REDACTED, COOLDOWN_HELD, AUTOPILOT, RESTORED
    )
}

object Outcomes {
    const val VISIBLE = "VISIBLE"
    const val REQUESTED = "REQUESTED"
    const val CONFIRMED = "CONFIRMED"
    const val FAILED = "FAILED"
    const val SCHEDULED = "SCHEDULED"
    const val HELD = "HELD"
    const val RELEASED = "RELEASED"
    const val EXTRACTED = "EXTRACTED"
    const val NO_CODE = "NO_CODE"
    const val STARTED = "STARTED"
    const val ACTIVE = "ACTIVE"
    const val STOPPED = "STOPPED"
    const val RESURFACED = "RESURFACED"
    const val SENT = "SENT"
    const val GROUPED = "GROUPED"

    fun label(outcome: String, decision: String = ""): String = when (outcome) {
        VISIBLE -> if (decision == Decisions.BREAKTHROUGH) "Delivered urgently" else "Delivered"
        REQUESTED -> "Cancel requested"
        CONFIRMED -> when (decision) {
            Decisions.SNOOZED -> "Snoozed with Android"
            Decisions.COMPRESSED -> "Removed · held in digest"
            else -> "Removal confirmed"
        }
        FAILED -> "Suppression failed"
        SCHEDULED -> "Snooze scheduled"
        HELD -> "Held in digest"
        RELEASED -> "Digest released"
        EXTRACTED -> "Code card posted"
        NO_CODE -> "No code found"
        STARTED -> "First one allowed"
        ACTIVE -> "Reminder active"
        STOPPED -> "Stopped"
        RESURFACED -> "Returned after snooze"
        SENT -> "Reply sent"
        GROUPED -> "In live summary"
        else -> outcome
    }
}

object UserActions {
    const val NONE = "NONE"
    const val OPENED = "OPENED"
    const val DISMISSED = "DISMISSED"
    const val REMOVED = "REMOVED"

    fun label(action: String): String = when (action) {
        OPENED -> "Opened"
        DISMISSED -> "Dismissed by you"
        REMOVED -> "Removed"
        else -> "—"
    }
}

object Feedback {
    const val NONE = "NONE"
    const val IMPORTANT = "IMPORTANT"
    const val NOT_IMPORTANT = "NOT_IMPORTANT"
}

enum class TimingVerdict(val label: String, val detail: String, val severity: Int) {
    // severity: 0 = neutral/good, 1 = caution, 2 = bad
    NOT_APPLICABLE("Not suppressed", "No alert suppression was attempted.", 0),
    QUIET_BY_SOURCE("Quiet from source", "The app's channel was already silent, so no sound, vibration or popup was requested.", 0),
    MUTED_IN_TIME("Interrupted in time", "The cancel was issued and confirmed quickly after posting. Stock Android starts alerts just before notifying listeners, so Hushline cuts the alert off and removes the popup, but a brief initial sound/vibration can still escape.", 0),
    AT_RISK("Leak risk", "The cancel was issued late relative to the post. Sound, vibration or a popup likely played at least partly before the cancel took effect.", 1),
    LIKELY_LEAKED("Alert likely leaked", "The cancel took too long or was not confirmed. The phone very likely played the alert.", 2),
    NOT_CONFIRMED("Block failed", "Hushline could not confirm that the notification was removed.", 2);

    companion object {
        fun fromName(value: String?): TimingVerdict =
            entries.firstOrNull { it.name == value } ?: NOT_APPLICABLE
    }
}

/** Pure timing policy shared by the listener and unit tests. */
object TimingPolicy {
    /** Total (post-to-callback lag + time to issue cancel) considered a fast interruption. */
    const val IN_TIME_BUDGET_MS = 300L
    /** Above this total, the alert very likely finished or played substantially before cancellation. */
    const val RISK_BUDGET_MS = 900L

    fun verdict(
        alertRequested: Boolean,
        postLagMs: Long,
        cancelLatencyMs: Long,
        confirmed: Boolean?,
    ): TimingVerdict {
        if (!alertRequested) return TimingVerdict.QUIET_BY_SOURCE
        if (confirmed == false) return TimingVerdict.NOT_CONFIRMED
        val total = safeLag(postLagMs) + cancelLatencyMs.coerceAtLeast(0)
        return when {
            total <= IN_TIME_BUDGET_MS -> TimingVerdict.MUTED_IN_TIME
            total <= RISK_BUDGET_MS -> TimingVerdict.AT_RISK
            else -> TimingVerdict.LIKELY_LEAKED
        }
    }

    fun reevaluateWithConfirmation(base: TimingVerdict, confirmed: Boolean): TimingVerdict = when {
        !confirmed -> TimingVerdict.NOT_CONFIRMED
        base == TimingVerdict.NOT_CONFIRMED -> TimingVerdict.AT_RISK
        else -> base
    }

    fun safeLag(value: Long): Long = value.coerceIn(0L, 60_000L)
}

// ---------------------------------------------------------------------------
// Alert profile
// ---------------------------------------------------------------------------

data class AlertProfile(
    val channelId: String = "",
    val channelName: String = "",
    val channelImportance: Int = -1,
    val sound: Boolean = false,
    val vibration: Boolean = false,
    val popup: Boolean = false,
    val fullScreen: Boolean = false,
) {
    val anyAlert: Boolean get() = sound || vibration || popup || fullScreen
    val kinds: List<String>
        get() = buildList {
            if (sound) add("sound")
            if (vibration) add("vibration")
            if (popup) add("popup")
            if (fullScreen) add("fullscreen")
        }
    fun summary(): String = if (kinds.isEmpty()) "quiet" else kinds.joinToString(" + ")
}

// ---------------------------------------------------------------------------
// Parsed notification and analysis
// ---------------------------------------------------------------------------

data class ChatMessage(val sender: String, val text: String, val timestamp: Long)

data class NotificationSnapshot(
    val key: String,
    val pkg: String,
    val appLabel: String,
    val notificationId: Int,
    val tag: String?,
    val userId: Int,
    val title: String,
    val text: String,
    val bigText: String?,
    val subText: String?,
    val summaryText: String?,
    val lines: List<String>,
    val conversationTitle: String?,
    val sender: String,
    val senders: List<String>,
    val messages: List<ChatMessage>,
    val messagingStyle: Boolean,
    val isGroupChat: Boolean,
    val isGroupSummary: Boolean,
    val groupKey: String?,
    val categoryDeclared: String,
    val channelId: String,
    val template: String,
    val isOngoing: Boolean,
    val isBubble: Boolean,
    val hasRemoteInput: Boolean,
    val hasFullScreenIntent: Boolean,
    val flags: Int,
    val priority: Int,
    val postTime: Long,
) {
    val body: String
        get() = bigText?.takeIf { it.isNotBlank() } ?: text.takeIf { it.isNotBlank() }
            ?: lines.joinToString(" ").takeIf { it.isNotBlank() } ?: summaryText.orEmpty()

    /** Plain content used for keyword matching. */
    val searchableText: String
        get() = listOf(title, text, bigText.orEmpty(), subText.orEmpty(), summaryText.orEmpty(),
            conversationTitle.orEmpty(), sender, lines.joinToString(" ")).joinToString("\n")
}

data class NeuralScores(
    val urgent: Float,
    val important: Float,
    val promo: Float,
    val human: Float,
    val transactional: Float,
) {
    fun pretty(): String =
        "urgent ${pct(urgent)} · important ${pct(important)} · promo ${pct(promo)} · human ${pct(human)} · transactional ${pct(transactional)}"

    companion object {
        fun pct(v: Float): String = "${Math.round(v.coerceIn(0f, 1f) * 100)}%"
    }
}

data class NotificationAnalysis(
    val scores: NeuralScores,
    val type: NotificationType,
    val typeConfidence: Float,
    val otpCode: String?,
    val engagement: Float,
    val inferenceNanos: Long,
)

// ---------------------------------------------------------------------------
// Rules
// ---------------------------------------------------------------------------

enum class ActionType(val label: String, val blurb: String) {
    BLOCK("Block", "Remove instantly and show nothing in the shade."),
    DISMISS("Dismiss", "Auto-dismiss it quietly; it stays restorable in history."),
    MUTE("Mute", "Remove the alerting original and leave a silent copy in the shade."),
    REDACT("Redact", "Hide the content in the shade; keep a tap-to-open card."),
    SNOOZE("Snooze", "Hide it now and let Android bring it back after a delay."),
    DIGEST("Compress & batch", "Hold matching notifications, then deliver one digest."),
    COOLDOWN("Cooldown", "Let the first one alert, suppress repeats for a while."),
    ALERT("Custom alert", "Play a high-priority Hushline alert with sound/vibration."),
    REMIND("Remind me", "Repeat a high-priority alert until opened or dismissed."),
    AUTO_REPLY("Auto-reply", "Send a quick reply through the notification's own direct-reply action."),
    LIVE_SUMMARY("Live summary", "Collect matching notifications in one live grouped card with counts and types."),
    EXTRACT_OTP("Extract code", "Pull out the verification code as a silent, tap-to-copy card.");

    companion object {
        fun fromName(value: String?): ActionType = entries.firstOrNull { it.name == value } ?: DISMISS
        fun isSuppress(type: ActionType): Boolean = type in setOf(BLOCK, DISMISS, MUTE, REDACT, SNOOZE, DIGEST, COOLDOWN)
    }
}

enum class KeywordMode { ANY, ALL }
enum class OngoingMode { SKIP, ONLY, ANY }
enum class Tri { ANY, YES, NO }
enum class NetworkCondition { ANY, WIFI, CELLULAR, OFFLINE, OTHER }

data class TimeCondition(
    val enabled: Boolean = true,
    val startMinute: Int = 22 * 60,
    val endMinute: Int = 7 * 60,
    val daysMask: Int = 0x7F,
) {
    fun daysLabel(): String {
        if (daysMask == 0x7F) return "Every day"
        if (daysMask == 0x1F) return "Weekdays"
        if (daysMask == 0x60) return "Weekends"
        val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val picked = names.filterIndexed { i, _ -> daysMask and (1 shl i) != 0 }
        return if (picked.isEmpty()) "No days" else picked.joinToString(" ")
    }
}

data class DeviceCondition(
    val screenOn: Tri = Tri.ANY,
    val charging: Tri = Tri.ANY,
    val headphones: Tri = Tri.ANY,
    val network: NetworkCondition = NetworkCondition.ANY,
    val wifiSsid: String = "",
    val audioDeviceName: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val radiusMeters: Int = 200,
) {
    val hasLocation: Boolean get() = latitude != null && longitude != null

    val isActive: Boolean
        get() = screenOn != Tri.ANY || charging != Tri.ANY || headphones != Tri.ANY ||
            network != NetworkCondition.ANY || wifiSsid.isNotBlank() || audioDeviceName.isNotBlank() || hasLocation
}

data class ConditionSet(
    val packages: List<String> = emptyList(),
    val excludePackages: List<String> = emptyList(),
    val includeKeywords: List<String> = emptyList(),
    val keywordMode: KeywordMode = KeywordMode.ANY,
    val excludeKeywords: List<String> = emptyList(),
    val senderText: String = "",
    val regex: String = "",
    val types: Set<NotificationType> = emptySet(),
    val groupChat: Tri = Tri.ANY,
    val ongoing: OngoingMode = OngoingMode.SKIP,
    val minUrgency: Float? = null,
    val minImportance: Float? = null,
    val minPromo: Float? = null,
    val maxPromo: Float? = null,
    val minHuman: Float? = null,
    val minTransactional: Float? = null,
    val time: TimeCondition? = null,
    val device: DeviceCondition = DeviceCondition(),
) {
    val hasNeuralFilter: Boolean
        get() = minUrgency != null || minImportance != null || minPromo != null || maxPromo != null ||
            minHuman != null || minTransactional != null

    val isEmpty: Boolean
        get() = packages.isEmpty() && excludePackages.isEmpty() && includeKeywords.isEmpty() &&
            excludeKeywords.isEmpty() && senderText.isBlank() && regex.isBlank() && types.isEmpty() &&
            groupChat == Tri.ANY && ongoing == OngoingMode.SKIP && !hasNeuralFilter && time == null && !device.isActive
}

data class RuleAction(
    val type: ActionType = ActionType.MUTE,
    val minutes: Int = 60,
    val mirror: Boolean = false,
    val redactTitle: Boolean = false,
    val urgentBreakthrough: Boolean = false,
    val alertSound: String = "alarm",
    val replyText: String = "",
    /** For LIVE_SUMMARY: leave matching originals in the shade instead of moving them into the summary. */
    val summaryKeepOriginals: Boolean = false,
)

data class Rule(
    val id: Long = 0L,
    val name: String = "",
    val enabled: Boolean = true,
    val conditions: ConditionSet = ConditionSet(),
    val action: RuleAction = RuleAction(),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val triggerCount: Long = 0L,
    val lastTriggeredAt: Long = 0L,
    /** Lower priorities are evaluated first. 0 means "assign next when saved". */
    val priority: Int = 0,
)

/** Runtime device snapshot used while evaluating rules. */
data class DeviceContext(
    val now: Long,
    val screenOn: Boolean,
    val charging: Boolean,
    val headphones: Boolean,
    val network: NetworkCondition,
    val wifiSsid: String = "",
    val audioDeviceName: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
) {
    companion object {
        fun unknown(now: Long) = DeviceContext(now, true, false, false, NetworkCondition.ANY)
    }
}

/** What the rule engine wants the listener to do. */
sealed class PlannedAction {
    data class Allow(
        val decision: String = Decisions.ALLOWED,
        val detail: String = "",
        val ruleId: Long? = null,
        val ruleName: String = "",
        val cooldownKey: String = "",
    ) : PlannedAction()
    data class Suppress(
        val decision: String,
        val ruleId: Long?,
        val ruleName: String,
        val mirror: MirrorMode,
        val snoozeMinutes: Int = 0,
        val digestMinutes: Int = 0,
        val detail: String = "",
    ) : PlannedAction()
    data class Alert(
        val remind: Boolean,
        val intervalMinutes: Int,
        val sound: String,
        val ruleId: Long?,
        val ruleName: String,
        val detail: String = "",
    ) : PlannedAction()
    data class ExtractOtp(val ruleId: Long?, val ruleName: String) : PlannedAction()
    data class Reply(val text: String, val ruleId: Long?, val ruleName: String) : PlannedAction()
    data class Summary(
        val ruleId: Long?,
        val ruleName: String,
        val keepOriginals: Boolean,
        val detail: String = "",
    ) : PlannedAction()
}

enum class MirrorMode { NONE, SILENT, REDACT }

// ---------------------------------------------------------------------------
// Log records
// ---------------------------------------------------------------------------

data class LogEvent(
    val id: Long = 0L,
    val postedAt: Long = 0L,
    val loggedAt: Long = 0L,
    val pkg: String = "",
    val appLabel: String = "",
    val key: String = "",
    val notificationId: Int = 0,
    val tag: String = "",
    val title: String = "",
    val text: String = "",
    val bigText: String = "",
    val conversationTitle: String = "",
    val sender: String = "",
    val senders: String = "",
    val categoryDeclared: String = "",
    val typeInferred: String = NotificationType.OTHER.name,
    val typeConfidence: Float = 0f,
    val isGroupChat: Boolean = false,
    val isGroupSummary: Boolean = false,
    val isOngoing: Boolean = false,
    val isClearable: Boolean = true,
    val channelId: String = "",
    val channelName: String = "",
    val channelImportance: Int = -1,
    val alertSound: Boolean = false,
    val alertVibrate: Boolean = false,
    val alertPopup: Boolean = false,
    val alertFullscreen: Boolean = false,
    val alertRequested: Boolean = false,
    val neuralUrgent: Float = 0f,
    val neuralImportant: Float = 0f,
    val neuralPromo: Float = 0f,
    val neuralHuman: Float = 0f,
    val neuralTransactional: Float = 0f,
    val engagementScore: Float = 0f,
    val decision: String = Decisions.ALLOWED,
    val ruleId: Long? = null,
    val ruleName: String = "",
    val outcome: String = Outcomes.VISIBLE,
    val suppressionConfirmed: Int? = null,
    val cancelLatencyMs: Long = 0L,
    val postLagMs: Long = 0L,
    val timingVerdict: String = TimingVerdict.NOT_APPLICABLE.name,
    val snoozeUntil: Long = 0L,
    val batchId: String = "",
    val mirrorId: Int = 0,
    val removedAt: Long = 0L,
    val removalReason: Int = -1,
    val userAction: String = UserActions.NONE,
    val feedback: String = Feedback.NONE,
    val detail: String = "",
    val restored: Boolean = false,
) {
    val displayBody: String get() = if (text.isNotBlank()) text else bigText
    val type: NotificationType get() = NotificationType.fromName(typeInferred)
    val verdict: TimingVerdict get() = TimingVerdict.fromName(timingVerdict)
    val suppressed: Boolean
        get() = Decisions.isSuppression(decision) ||
            (decision == Decisions.LIVE_SUMMARY && timingVerdict != TimingVerdict.NOT_APPLICABLE.name)
    val alertSummary: String
        get() = buildList {
            if (alertSound) add("sound")
            if (alertVibrate) add("vibration")
            if (alertPopup) add("popup")
            if (alertFullscreen) add("fullscreen")
        }.let { if (it.isEmpty()) "quiet" else it.joinToString(" + ") }
}

data class DigestRecord(
    val id: String,
    val ruleId: Long?,
    val ruleName: String,
    val createdAt: Long,
    val releaseAt: Long,
    val status: String = "PENDING",
    val releasedAt: Long = 0L,
    val count: Int = 0,
)

data class ReminderRecord(
    val eventId: Long,
    val notificationKey: String,
    val pkg: String,
    val alertId: Int,
    val title: String,
    val text: String,
    val intervalMinutes: Int,
    val nextAt: Long,
    val active: Boolean = true,
    val sound: String = "alarm",
    val ruleName: String = "",
)

data class AppStat(val pkg: String, val appLabel: String, val total: Long, val suppressed: Long,
                   val engaged: Long, val ignored: Long, val mutedInTime: Long, val risk: Long, val lastAt: Long)

data class HourBucket(val hour: Int, val total: Long, val suppressed: Long)

data class HabitStats(val shown: Long, val engaged: Long, val ignored: Long) {
    val engagementRate: Float
        get() = (engaged + 1f) / (shown + 4f) // Bayesian smoothing
}

// ---------------------------------------------------------------------------
// JSON helpers
// ---------------------------------------------------------------------------

private fun JSONObject.putNullable(key: String, value: Float?) {
    if (value == null) put(key, JSONObject.NULL) else put(key, value.toDouble())
}

private fun JSONObject.optNullableFloat(key: String): Float? =
    if (!has(key) || isNull(key)) null else getDouble(key).toFloat()

private fun JSONObject.putNullableDouble(key: String, value: Double?) {
    if (value == null) put(key, JSONObject.NULL) else put(key, value)
}

private fun JSONObject.optNullableDouble(key: String): Double? =
    if (!has(key) || isNull(key)) null else getDouble(key)

private fun JSONArray.strings(): List<String> = (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotEmpty() } }

fun ConditionSet.toJson(): JSONObject = JSONObject().apply {
    put("packages", JSONArray(packages))
    put("excludePackages", JSONArray(excludePackages))
    put("includeKeywords", JSONArray(includeKeywords))
    put("keywordMode", keywordMode.name)
    put("excludeKeywords", JSONArray(excludeKeywords))
    put("senderText", senderText)
    put("regex", regex)
    put("types", JSONArray(types.map { it.name }))
    put("groupChat", groupChat.name)
    put("ongoing", ongoing.name)
    putNullable("minUrgency", minUrgency)
    putNullable("minImportance", minImportance)
    putNullable("minPromo", minPromo)
    putNullable("maxPromo", maxPromo)
    putNullable("minHuman", minHuman)
    putNullable("minTransactional", minTransactional)
    put("time", time?.let { t ->
        JSONObject().apply {
            put("enabled", t.enabled)
            put("startMinute", t.startMinute)
            put("endMinute", t.endMinute)
            put("daysMask", t.daysMask)
        }
    } ?: JSONObject.NULL)
    put("device", JSONObject().apply {
        put("screenOn", device.screenOn.name)
        put("charging", device.charging.name)
        put("headphones", device.headphones.name)
        put("network", device.network.name)
        put("wifiSsid", device.wifiSsid)
        put("audioDeviceName", device.audioDeviceName)
        putNullableDouble("latitude", device.latitude)
        putNullableDouble("longitude", device.longitude)
        put("radiusMeters", device.radiusMeters)
    })
}

fun conditionSetFromJson(o: JSONObject?): ConditionSet {
    if (o == null) return ConditionSet()
    val device = o.optJSONObject("device")
    val timeObj = o.optJSONObject("time")
    return ConditionSet(
        packages = o.optJSONArray("packages")?.strings() ?: emptyList(),
        excludePackages = o.optJSONArray("excludePackages")?.strings() ?: emptyList(),
        includeKeywords = o.optJSONArray("includeKeywords")?.strings() ?: emptyList(),
        keywordMode = runCatching { KeywordMode.valueOf(o.optString("keywordMode", "ANY")) }.getOrDefault(KeywordMode.ANY),
        excludeKeywords = o.optJSONArray("excludeKeywords")?.strings() ?: emptyList(),
        senderText = o.optString("senderText", ""),
        regex = o.optString("regex", ""),
        types = (o.optJSONArray("types")?.strings() ?: emptyList()).map { NotificationType.fromName(it) }.toSet(),
        groupChat = runCatching { Tri.valueOf(o.optString("groupChat", "ANY")) }.getOrDefault(Tri.ANY),
        ongoing = runCatching { OngoingMode.valueOf(o.optString("ongoing", "SKIP")) }.getOrDefault(OngoingMode.SKIP),
        minUrgency = o.optNullableFloat("minUrgency"),
        minImportance = o.optNullableFloat("minImportance"),
        minPromo = o.optNullableFloat("minPromo"),
        maxPromo = o.optNullableFloat("maxPromo"),
        minHuman = o.optNullableFloat("minHuman"),
        minTransactional = o.optNullableFloat("minTransactional"),
        time = timeObj?.let {
            TimeCondition(
                enabled = it.optBoolean("enabled", true),
                startMinute = it.optInt("startMinute", 22 * 60),
                endMinute = it.optInt("endMinute", 7 * 60),
                daysMask = it.optInt("daysMask", 0x7F),
            )
        },
        device = DeviceCondition(
            screenOn = runCatching { Tri.valueOf(device?.optString("screenOn", "ANY") ?: "ANY") }.getOrDefault(Tri.ANY),
            charging = runCatching { Tri.valueOf(device?.optString("charging", "ANY") ?: "ANY") }.getOrDefault(Tri.ANY),
            headphones = runCatching { Tri.valueOf(device?.optString("headphones", "ANY") ?: "ANY") }.getOrDefault(Tri.ANY),
            network = runCatching { NetworkCondition.valueOf(device?.optString("network", "ANY") ?: "ANY") }.getOrDefault(NetworkCondition.ANY),
            wifiSsid = device?.optString("wifiSsid", "")?.take(128) ?: "",
            audioDeviceName = device?.optString("audioDeviceName", "")?.take(128) ?: "",
            latitude = device?.optNullableDouble("latitude"),
            longitude = device?.optNullableDouble("longitude"),
            radiusMeters = (device?.optInt("radiusMeters", 200) ?: 200).coerceIn(20, 50_000),
        ),
    )
}

fun RuleAction.toJson(): JSONObject = JSONObject().apply {
    put("type", type.name)
    put("minutes", minutes)
    put("mirror", mirror)
    put("redactTitle", redactTitle)
    put("urgentBreakthrough", urgentBreakthrough)
    put("alertSound", alertSound)
    put("replyText", replyText)
    put("summaryKeepOriginals", summaryKeepOriginals)
}

fun ruleActionFromJson(o: JSONObject?): RuleAction {
    if (o == null) return RuleAction()
    val rawSound = o.optString("alertSound", "alarm")
    val sound = when {
        rawSound in setOf("alarm", "chime", "silent") -> rawSound
        rawSound.startsWith("custom:") && rawSound.length <= 2048 -> rawSound
        else -> "alarm"
    }
    return RuleAction(
        type = ActionType.fromName(o.optString("type", ActionType.MUTE.name)),
        minutes = o.optInt("minutes", 60).coerceIn(0, 10080),
        mirror = o.optBoolean("mirror", false),
        redactTitle = o.optBoolean("redactTitle", false),
        urgentBreakthrough = o.optBoolean("urgentBreakthrough", false),
        alertSound = sound,
        replyText = o.optString("replyText", "").take(1000),
        summaryKeepOriginals = o.optBoolean("summaryKeepOriginals", false),
    )
}

fun Rule.toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("name", name)
    put("enabled", enabled)
    put("conditions", conditions.toJson())
    put("action", action.toJson())
    put("createdAt", createdAt)
    put("updatedAt", updatedAt)
    put("triggerCount", triggerCount)
    put("lastTriggeredAt", lastTriggeredAt)
    put("priority", priority)
}

fun ruleFromJson(o: JSONObject): Rule = Rule(
    id = o.optLong("id", 0L),
    name = o.optString("name", "Untitled rule"),
    enabled = o.optBoolean("enabled", true),
    conditions = conditionSetFromJson(o.optJSONObject("conditions")),
    action = ruleActionFromJson(o.optJSONObject("action")),
    createdAt = o.optLong("createdAt", 0L),
    updatedAt = o.optLong("updatedAt", 0L),
    triggerCount = o.optLong("triggerCount", 0L),
    lastTriggeredAt = o.optLong("lastTriggeredAt", 0L),
    priority = o.optInt("priority", 0),
)

// ---------------------------------------------------------------------------
// Small shared helpers
// ---------------------------------------------------------------------------

object Format {
    fun timeLabel(minuteOfDay: Int): String {
        val m = ((minuteOfDay % 1440) + 1440) % 1440
        return "%02d:%02d".format(m / 60, m % 60)
    }

    fun score(v: Float): String = "${Math.round(v.coerceIn(0f, 1f) * 100)}%"

    fun durationMinutesLabel(minutes: Int): String {
        return when {
            minutes < 60 -> "${minutes}m"
            minutes % 1440 == 0 -> "${minutes / 1440}d"
            minutes % 60 == 0 -> "${minutes / 60}h"
            else -> "${minutes / 60}h ${minutes % 60}m"
        }
    }

    fun absoluteTime(ts: Long): String {
        if (ts <= 0) return "—"
        return java.text.SimpleDateFormat("MMM d, yyyy · HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(ts))
    }

    fun clock(ts: Long): String {
        if (ts <= 0) return "—"
        return java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ts))
    }

    fun relative(ts: Long, now: Long = System.currentTimeMillis()): String {
        if (ts <= 0) return "—"
        val diff = now - ts
        return when {
            diff < 0 -> "just now"
            diff < 60_000 -> "just now"
            diff < 3_600_000 -> "${diff / 60_000}m ago"
            diff < 86_400_000 -> "${diff / 3_600_000}h ago"
            diff < 172_800_000 -> "yesterday"
            diff < 7 * 86_400_000L -> "${diff / 86_400_000L}d ago"
            else -> java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(java.util.Date(ts))
        }
    }

    fun bytes(n: Long): String {
        if (n < 1024) return "$n B"
        if (n < 1024 * 1024) return "%.1f KB".format(n / 1024.0)
        return "%.2f MB".format(n / (1024.0 * 1024.0))
    }
}
