package com.leothefleo49.hushline.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.time.Instant
import java.util.Locale

enum class ExportFormat(val label: String, val extension: String, val mime: String, val hint: String) {
    JSONL("JSON Lines", "jsonl", "application/x-ndjson", "One complete JSON object per line. Best for streaming into notebooks, spreadsheets, or monitoring pipelines."),
    JSON("JSON", "json", "application/json", "One JSON document with export metadata and an events array. Best for archiving and APIs."),
    CSV("CSV", "csv", "text/csv", "Flat table with a header row. Opens directly in Excel, Numbers, Google Sheets, pandas, and BI tools."),
}

/**
 * Pure export formatting shared by the app and JVM unit tests.
 * No network code exists anywhere in Hushline; exports are written only to a user-chosen file or share target.
 */
object EventExporter {
    const val SCHEMA_EVENTS = "hushline.notifications.v1"
    const val SCHEMA_RULES = "hushline.rules.v1"

    val csvColumns: List<String> = listOf(
        "id", "loggedAtMs", "postedAtMs", "loggedAtIso", "postedAtIso",
        "package", "app", "notificationKey", "notificationId", "tag",
        "title", "text", "bigText", "conversationTitle", "sender", "senders",
        "categoryDeclared", "typeInferred", "typeLabel", "typeConfidence", "isGroupChat", "isGroupSummary",
        "isOngoing", "isClearable", "channelId", "channelName", "channelImportance",
        "alertRequested", "alertSound", "alertVibrate", "alertPopup", "alertFullscreen",
        "neuralUrgent", "neuralImportant", "neuralPromo", "neuralHuman", "neuralTransactional",
        "engagementScore", "decision", "decisionLabel", "ruleId", "ruleName",
        "outcome", "outcomeLabel", "suppressionConfirmed", "cancelLatencyMs", "postLagMs",
        "timingVerdict", "timingLabel", "snoozeUntilMs", "snoozeUntilIso", "batchId",
        "userAction", "removalReason", "feedback", "detail", "restored"
    )

    fun iso(ts: Long): String = if (ts <= 0) "" else Instant.ofEpochMilli(ts).toString()

    fun eventToJson(e: LogEvent): JSONObject = JSONObject().apply {
        put("id", e.id)
        put("loggedAtMs", e.loggedAt)
        put("postedAtMs", e.postedAt)
        put("loggedAtIso", iso(e.loggedAt))
        put("postedAtIso", iso(e.postedAt))
        put("package", e.pkg)
        put("app", e.appLabel)
        put("notificationKey", e.key)
        put("notificationId", e.notificationId)
        put("tag", e.tag)
        put("title", e.title)
        put("text", e.displayBody)
        put("bigText", e.bigText)
        put("conversationTitle", e.conversationTitle)
        put("sender", e.sender)
        put("senders", JSONArray(e.senders.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
        put("categoryDeclared", e.categoryDeclared)
        put("typeInferred", e.typeInferred)
        put("typeLabel", e.type.label)
        put("typeConfidence", round(e.typeConfidence))
        put("isGroupChat", e.isGroupChat)
        put("isGroupSummary", e.isGroupSummary)
        put("isOngoing", e.isOngoing)
        put("isClearable", e.isClearable)
        put("channelId", e.channelId)
        put("channelName", e.channelName)
        put("channelImportance", e.channelImportance)
        put("alertRequested", e.alertRequested)
        put("alertSound", e.alertSound)
        put("alertVibrate", e.alertVibrate)
        put("alertPopup", e.alertPopup)
        put("alertFullscreen", e.alertFullscreen)
        put("alertSummary", e.alertSummary)
        put("neuralUrgent", round(e.neuralUrgent))
        put("neuralImportant", round(e.neuralImportant))
        put("neuralPromo", round(e.neuralPromo))
        put("neuralHuman", round(e.neuralHuman))
        put("neuralTransactional", round(e.neuralTransactional))
        put("engagementScore", round(e.engagementScore))
        put("decision", e.decision)
        put("decisionLabel", Decisions.label(e.decision))
        put("ruleId", e.ruleId ?: JSONObject.NULL)
        put("ruleName", e.ruleName)
        put("outcome", e.outcome)
        put("outcomeLabel", Outcomes.label(e.outcome, e.decision))
        put("suppressionConfirmed", e.suppressionConfirmed ?: JSONObject.NULL)
        put("cancelLatencyMs", e.cancelLatencyMs)
        put("postLagMs", e.postLagMs)
        put("timingVerdict", e.timingVerdict)
        put("timingLabel", e.verdict.label)
        put("snoozeUntilMs", if (e.snoozeUntil > 0) e.snoozeUntil else JSONObject.NULL)
        put("snoozeUntilIso", if (e.snoozeUntil > 0) iso(e.snoozeUntil) else "")
        put("batchId", e.batchId)
        put("userAction", e.userAction)
        put("userActionLabel", UserActions.label(e.userAction))
        put("removalReason", e.removalReason)
        put("feedback", e.feedback)
        put("detail", e.detail)
        put("restored", e.restored)
    }

    fun eventToCsvRow(e: LogEvent): List<String> = listOf(
        e.id.toString(), e.loggedAt.toString(), e.postedAt.toString(), iso(e.loggedAt), iso(e.postedAt),
        e.pkg, e.appLabel, e.key, e.notificationId.toString(), e.tag,
        e.title, e.displayBody, e.bigText, e.conversationTitle, e.sender, e.senders,
        e.categoryDeclared, e.typeInferred, e.type.label, round(e.typeConfidence).toString(),
        e.isGroupChat.toString(), e.isGroupSummary.toString(), e.isOngoing.toString(), e.isClearable.toString(),
        e.channelId, e.channelName, e.channelImportance.toString(),
        e.alertRequested.toString(), e.alertSound.toString(), e.alertVibrate.toString(),
        e.alertPopup.toString(), e.alertFullscreen.toString(),
        round(e.neuralUrgent).toString(), round(e.neuralImportant).toString(), round(e.neuralPromo).toString(),
        round(e.neuralHuman).toString(), round(e.neuralTransactional).toString(), round(e.engagementScore).toString(),
        e.decision, Decisions.label(e.decision), e.ruleId?.toString() ?: "", e.ruleName,
        e.outcome, Outcomes.label(e.outcome, e.decision),
        e.suppressionConfirmed?.let { if (it == 1) "true" else "false" } ?: "",
        e.cancelLatencyMs.toString(), e.postLagMs.toString(),
        e.timingVerdict, e.verdict.label, if (e.snoozeUntil > 0) e.snoozeUntil.toString() else "",
        if (e.snoozeUntil > 0) iso(e.snoozeUntil) else "", e.batchId,
        e.userAction, e.removalReason.toString(), e.feedback, e.detail, e.restored.toString()
    )

    fun csvEscape(value: String): String {
        val needsQuote = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) "\"${value.replace("\"", "\"\"")}\"" else value
    }

    fun eventsJsonlStream(events: Sequence<LogEvent>, out: OutputStream) {
        val w = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
        for (e in events) {
            w.write(eventToJson(e).toString())
            w.write("\n")
            w.flush()
        }
        w.flush()
    }

    fun eventsJsonStream(events: List<LogEvent>, out: OutputStream, exportedAt: Long = System.currentTimeMillis(), appVersion: String = "1.0.0") {
        val w = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
        val countsByDecision = LinkedHashMap<String, Int>()
        for (e in events) countsByDecision[e.decision] = (countsByDecision[e.decision] ?: 0) + 1
        val decisionCounts = JSONObject().apply { countsByDecision.forEach { (k, v) -> put(k, v) } }
        w.write("{\n")
        w.write("  \"schema\": \"$SCHEMA_EVENTS\",\n")
        w.write("  \"app\": \"Hushline\",\n")
        w.write("  \"appVersion\": ${JSONObject.quote(appVersion)},\n")
        w.write("  \"exportedAtMs\": $exportedAt,\n")
        w.write("  \"exportedAtIso\": \"${iso(exportedAt)}\",\n")
        w.write("  \"count\": ${events.size},\n")
        w.write("  \"countsByDecision\": ${decisionCounts},\n")
        w.write("  \"events\": [\n")
        events.forEachIndexed { i, e ->
            w.write("    ")
            w.write(eventToJson(e).toString())
            w.write(if (i < events.lastIndex) ",\n" else "\n")
        }
        w.write("  ]\n}\n")
        w.flush()
    }

    fun eventsCsvStream(events: Sequence<LogEvent>, out: OutputStream) {
        val w = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
        w.write(csvColumns.joinToString(",") { csvEscape(it) })
        w.write("\n")
        for (e in events) {
            w.write(eventToCsvRow(e).joinToString(",") { csvEscape(it) })
            w.write("\n")
        }
        w.flush()
    }

    fun rulesJsonStream(rules: List<Rule>, out: OutputStream, exportedAt: Long = System.currentTimeMillis()) {
        val root = JSONObject().apply {
            put("schema", SCHEMA_RULES)
            put("app", "Hushline")
            put("exportedAtMs", exportedAt)
            put("exportedAtIso", iso(exportedAt))
            put("count", rules.size)
            put("rules", JSONArray().apply { rules.forEach { put(it.toJson()) } })
        }
        out.write(root.toString(2).toByteArray(Charsets.UTF_8))
        out.flush()
    }

    fun parseRulesJson(text: String): List<Rule> {
        val root = JSONObject(text)
        val arr = root.optJSONArray("rules") ?: throw IllegalArgumentException("Missing rules array")
        val out = mutableListOf<Rule>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out += ruleFromJson(obj).copy(id = 0L, triggerCount = 0L, lastTriggeredAt = 0L)
        }
        return out
    }

    private fun round(v: Float): Double = Math.round(v * 10000.0) / 10000.0

    fun suggestedFilename(format: ExportFormat, now: Long = System.currentTimeMillis()): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(java.util.Date(now))
        return "hushline-notifications-$stamp.${format.extension}"
    }
}
