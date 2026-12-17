package com.leothefleo49.hushline.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.leothefleo49.hushline.core.AppStat
import com.leothefleo49.hushline.core.ConditionSet
import com.leothefleo49.hushline.core.Decisions
import com.leothefleo49.hushline.core.DigestRecord
import com.leothefleo49.hushline.core.Feedback
import com.leothefleo49.hushline.core.HabitStore
import com.leothefleo49.hushline.core.HourBucket
import com.leothefleo49.hushline.core.LogEvent
import com.leothefleo49.hushline.core.Outcomes
import com.leothefleo49.hushline.core.ReminderRecord
import com.leothefleo49.hushline.core.Rule
import com.leothefleo49.hushline.core.RuleAction
import com.leothefleo49.hushline.core.TimingVerdict
import com.leothefleo49.hushline.core.UserActions
import com.leothefleo49.hushline.core.conditionSetFromJson
import com.leothefleo49.hushline.core.ruleActionFromJson
import com.leothefleo49.hushline.core.toJson
import org.json.JSONObject

data class LogFilter(
    val search: String = "",
    val chip: String = "all",
    val limit: Int = 300,
    val offset: Int = 0,
    /** When set, only events currently active in that rule's live summary are returned. */
    val summaryRuleId: Long? = null,
)

object LogChips {
    val entries: List<Pair<String, String>> = listOf(
        "all" to "All",
        "allowed" to "Allowed",
        "blocked" to "Blocked",
        "dismissed" to "Dismissed",
        "muted" to "Muted",
        "redacted" to "Redacted",
        "snoozed" to "Snoozed",
        "digest" to "Compressed",
        "alerts" to "Alerts",
        "replied" to "Replied",
        "summary" to "Summaries",
        "cooldown" to "Cooldown",
        "risk" to "Leaks / failed",
    )
}

data class Totals(
    val total: Long = 0,
    val suppressed: Long = 0,
    val confirmed: Long = 0,
    val failed: Long = 0,
    val mutedInTime: Long = 0,
    val atRisk: Long = 0,
    val leaked: Long = 0,
    val feedback: Long = 0,
)

class HushDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(false)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE rules (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                conditions_json TEXT NOT NULL,
                action_json TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                trigger_count INTEGER NOT NULL DEFAULT 0,
                last_triggered_at INTEGER NOT NULL DEFAULT 0,
                priority INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL(
            """CREATE TABLE events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                posted_at INTEGER NOT NULL,
                logged_at INTEGER NOT NULL,
                pkg TEXT NOT NULL,
                app_label TEXT NOT NULL,
                notif_key TEXT NOT NULL,
                notif_id INTEGER NOT NULL,
                tag TEXT NOT NULL,
                title TEXT NOT NULL,
                text TEXT NOT NULL,
                big_text TEXT NOT NULL,
                conversation_title TEXT NOT NULL,
                sender TEXT NOT NULL,
                senders TEXT NOT NULL,
                category_declared TEXT NOT NULL,
                type_inferred TEXT NOT NULL,
                type_confidence REAL NOT NULL,
                is_group_chat INTEGER NOT NULL,
                is_group_summary INTEGER NOT NULL,
                is_ongoing INTEGER NOT NULL,
                is_clearable INTEGER NOT NULL,
                channel_id TEXT NOT NULL,
                channel_name TEXT NOT NULL,
                channel_importance INTEGER NOT NULL,
                alert_sound INTEGER NOT NULL,
                alert_vibrate INTEGER NOT NULL,
                alert_popup INTEGER NOT NULL,
                alert_fullscreen INTEGER NOT NULL,
                alert_requested INTEGER NOT NULL,
                neural_urgent REAL NOT NULL,
                neural_important REAL NOT NULL,
                neural_promo REAL NOT NULL,
                neural_human REAL NOT NULL,
                neural_transactional REAL NOT NULL,
                engagement_score REAL NOT NULL,
                decision TEXT NOT NULL,
                rule_id INTEGER,
                rule_name TEXT NOT NULL,
                outcome TEXT NOT NULL,
                suppression_confirmed INTEGER,
                cancel_latency_ms INTEGER NOT NULL,
                post_lag_ms INTEGER NOT NULL,
                timing_verdict TEXT NOT NULL,
                snooze_until INTEGER NOT NULL,
                batch_id TEXT NOT NULL,
                mirror_id INTEGER NOT NULL,
                removed_at INTEGER NOT NULL,
                removal_reason INTEGER NOT NULL,
                user_action TEXT NOT NULL,
                feedback TEXT NOT NULL,
                detail TEXT NOT NULL,
                restored INTEGER NOT NULL
            )"""
        )
        db.execSQL("CREATE INDEX idx_events_logged ON events(logged_at DESC)")
        db.execSQL("CREATE INDEX idx_events_pkg ON events(pkg)")
        db.execSQL("CREATE INDEX idx_events_key ON events(notif_key)")
        db.execSQL("CREATE INDEX idx_events_decision ON events(decision)")
        db.execSQL("CREATE INDEX idx_events_batch ON events(batch_id)")
        db.execSQL("CREATE INDEX idx_events_rule ON events(rule_id)")
        db.execSQL(
            """CREATE TABLE digests (
                id TEXT PRIMARY KEY,
                rule_id INTEGER,
                rule_name TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                release_at INTEGER NOT NULL,
                status TEXT NOT NULL,
                released_at INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL(
            """CREATE TABLE reminders (
                event_id INTEGER PRIMARY KEY,
                notification_key TEXT NOT NULL,
                pkg TEXT NOT NULL,
                alert_id INTEGER NOT NULL,
                title TEXT NOT NULL,
                text TEXT NOT NULL,
                interval_minutes INTEGER NOT NULL,
                next_at INTEGER NOT NULL,
                active INTEGER NOT NULL DEFAULT 1,
                sound TEXT NOT NULL DEFAULT 'alarm',
                rule_name TEXT NOT NULL DEFAULT ''
            )"""
        )
        db.execSQL(
            """CREATE TABLE app_stats (
                pkg TEXT NOT NULL,
                hour INTEGER NOT NULL,
                shown INTEGER NOT NULL DEFAULT 0,
                engaged INTEGER NOT NULL DEFAULT 0,
                ignored INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(pkg, hour)
            )"""
        )
        createSummarySchema(db)
    }

    /** Additive-only: safe to call from onCreate or any future onUpgrade. Never drops user data. */
    private fun createSummarySchema(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS summary_items (
                event_id INTEGER PRIMARY KEY,
                rule_id INTEGER NOT NULL,
                rule_name TEXT NOT NULL,
                added_at INTEGER NOT NULL,
                active INTEGER NOT NULL DEFAULT 1,
                cleared_at INTEGER NOT NULL DEFAULT 0
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_summary_rule ON summary_items(rule_id, active)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // POLICY: migrations are strictly additive (ADD COLUMN / CREATE TABLE IF NOT EXISTS /
        // backfills). Never DROP or DELETE user tables/rows/columns here. A raw pre-migration
        // database copy is written by DataSafety before SQLiteOpenHelper calls this.
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE rules ADD COLUMN priority INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE rules SET priority = id")
        }
        if (oldVersion < 3) {
            createSummarySchema(db)
        }
    }

    // -----------------------------------------------------------------------
    // Rules
    // -----------------------------------------------------------------------

    fun getRules(): List<Rule> {
        val out = mutableListOf<Rule>()
        readableDatabase.query("rules", null, null, null, null, null, "priority ASC, id ASC").use { c ->
            while (c.moveToNext()) out += ruleFromCursor(c)
        }
        return out
    }

    fun getRule(id: Long): Rule? {
        readableDatabase.query("rules", null, "id = ?", arrayOf(id.toString()), null, null, null).use { c ->
            return if (c.moveToFirst()) ruleFromCursor(c) else null
        }
    }

    fun insertRule(rule: Rule): Long {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("name", rule.name)
            put("enabled", if (rule.enabled) 1 else 0)
            put("conditions_json", rule.conditions.toJson().toString())
            put("action_json", rule.action.toJson().toString())
            put("created_at", if (rule.createdAt > 0) rule.createdAt else now)
            put("updated_at", now)
            put("trigger_count", rule.triggerCount)
            put("last_triggered_at", rule.lastTriggeredAt)
            put("priority", rule.priority)
        }
        return writableDatabase.insert("rules", null, cv)
    }

    fun updateRule(rule: Rule) {
        val cv = ContentValues().apply {
            put("name", rule.name)
            put("enabled", if (rule.enabled) 1 else 0)
            put("conditions_json", rule.conditions.toJson().toString())
            put("action_json", rule.action.toJson().toString())
            put("updated_at", System.currentTimeMillis())
            put("priority", rule.priority)
        }
        writableDatabase.update("rules", cv, "id = ?", arrayOf(rule.id.toString()))
    }

    fun updateRulePriority(id: Long, priority: Int) {
        writableDatabase.update("rules", ContentValues().apply { put("priority", priority) }, "id = ?", arrayOf(id.toString()))
    }

    fun deleteRule(id: Long) {
        writableDatabase.delete("rules", "id = ?", arrayOf(id.toString()))
    }

    fun incrementRuleTrigger(id: Long, at: Long) {
        writableDatabase.execSQL(
            "UPDATE rules SET trigger_count = trigger_count + 1, last_triggered_at = ? WHERE id = ?",
            arrayOf<Any>(at, id)
        )
    }

    private fun ruleFromCursor(c: Cursor): Rule {
        val cond = runCatching { conditionSetFromJson(JSONObject(c.str("conditions_json"))) }.getOrDefault(ConditionSet())
        val act = runCatching { ruleActionFromJson(JSONObject(c.str("action_json"))) }.getOrDefault(RuleAction())
        return Rule(
            id = c.lng("id"),
            name = c.str("name"),
            enabled = c.int("enabled") == 1,
            conditions = cond,
            action = act,
            createdAt = c.lng("created_at"),
            updatedAt = c.lng("updated_at"),
            triggerCount = c.lng("trigger_count"),
            lastTriggeredAt = c.lng("last_triggered_at"),
            priority = c.int("priority"),
        )
    }

    // -----------------------------------------------------------------------
    // Events
    // -----------------------------------------------------------------------

    fun insertEvent(event: LogEvent): Long {
        val cv = event.toContentValues()
        cv.remove("id")
        return writableDatabase.insert("events", null, cv)
    }

    fun updateEvent(id: Long, values: ContentValues) {
        writableDatabase.update("events", values, "id = ?", arrayOf(id.toString()))
    }

    fun getEvent(id: Long): LogEvent? {
        readableDatabase.query("events", null, "id = ?", arrayOf(id.toString()), null, null, null).use { c ->
            return if (c.moveToFirst()) eventFromCursor(c) else null
        }
    }

    fun queryEvents(filter: LogFilter): List<LogEvent> {
        val (where, args) = buildWhere(filter)
        val out = mutableListOf<LogEvent>()
        readableDatabase.query(
            "events", null, where, args, null, null, "logged_at DESC, id DESC", "${filter.offset},${filter.limit}"
        ).use { c ->
            while (c.moveToNext()) out += eventFromCursor(c)
        }
        return out
    }

    fun countEventsFiltered(filter: LogFilter): Int {
        val (where, args) = buildWhere(filter)
        readableDatabase.rawQuery("SELECT COUNT(*) FROM events WHERE $where", args).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun buildWhere(filter: LogFilter): Pair<String, Array<String>> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (filter.search.isNotBlank()) {
            val like = "%${filter.search.trim()}%"
            clauses += "(title LIKE ? OR text LIKE ? OR big_text LIKE ? OR app_label LIKE ? OR pkg LIKE ? OR sender LIKE ? OR rule_name LIKE ? OR detail LIKE ?)"
            repeat(8) { args += like }
        }
        val suppress = "('${Decisions.BLOCKED}','${Decisions.DISMISSED}','${Decisions.MUTED}','${Decisions.REDACTED}','${Decisions.SNOOZED}','${Decisions.COMPRESSED}','${Decisions.COOLDOWN_HELD}','${Decisions.AUTOPILOT}')"
        when (filter.chip) {
            "allowed" -> clauses += "decision IN ('${Decisions.ALLOWED}','${Decisions.BREAKTHROUGH}','${Decisions.RESUMED}','${Decisions.COOLDOWN_STARTED}','${Decisions.OTP_EXTRACTED}')"
            "blocked" -> { clauses += "decision = ?"; args += Decisions.BLOCKED }
            "dismissed" -> { clauses += "decision = ?"; args += Decisions.DISMISSED }
            "muted" -> clauses += "decision IN ('${Decisions.MUTED}','${Decisions.AUTOPILOT}')"
            "redacted" -> { clauses += "decision = ?"; args += Decisions.REDACTED }
            "snoozed" -> { clauses += "decision = ?"; args += Decisions.SNOOZED }
            "digest" -> { clauses += "decision = ?"; args += Decisions.COMPRESSED }
            "alerts" -> clauses += "decision IN ('${Decisions.ALERTED}','${Decisions.REMINDING}')"
            "replied" -> { clauses += "decision = ?"; args += Decisions.REPLIED }
            "summary" -> { clauses += "decision = ?"; args += Decisions.LIVE_SUMMARY }
            "cooldown" -> clauses += "decision IN ('${Decisions.COOLDOWN_STARTED}','${Decisions.COOLDOWN_HELD}')"
            "risk" -> clauses += "(timing_verdict IN ('AT_RISK','LIKELY_LEAKED','NOT_CONFIRMED') OR outcome = 'FAILED')"
            "suppressed" -> clauses += "decision IN $suppress"
        }
        if (filter.summaryRuleId != null) {
            clauses += "EXISTS (SELECT 1 FROM summary_items si WHERE si.event_id = events.id AND si.rule_id = ? AND si.active = 1)"
            args += filter.summaryRuleId.toString()
        }
        if (clauses.isEmpty()) return "1=1" to emptyArray()
        return clauses.joinToString(" AND ") to args.toTypedArray()
    }

    // -----------------------------------------------------------------------
    // Live summary items
    // -----------------------------------------------------------------------

    fun addSummaryItem(eventId: Long, ruleId: Long, ruleName: String, addedAt: Long) {
        val cv = ContentValues().apply {
            put("event_id", eventId)
            put("rule_id", ruleId)
            put("rule_name", ruleName)
            put("added_at", addedAt)
            put("active", 1)
            put("cleared_at", 0)
        }
        writableDatabase.insertWithOnConflict("summary_items", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getActiveSummaryEvents(ruleId: Long): List<LogEvent> {
        val out = mutableListOf<LogEvent>()
        readableDatabase.rawQuery(
            """SELECT e.* FROM events e INNER JOIN summary_items s ON s.event_id = e.id
               WHERE s.rule_id = ? AND s.active = 1 ORDER BY s.added_at ASC, e.id ASC""",
            arrayOf(ruleId.toString())
        ).use { c ->
            while (c.moveToNext()) out += eventFromCursor(c)
        }
        return out
    }

    fun getActiveSummaryRuleIds(): List<Long> {
        val out = mutableListOf<Long>()
        readableDatabase.rawQuery("SELECT DISTINCT rule_id FROM summary_items WHERE active = 1 ORDER BY rule_id ASC", null).use { c ->
            while (c.moveToNext()) out += c.getLong(0)
        }
        return out
    }

    fun getSummaryRuleName(ruleId: Long): String {
        readableDatabase.rawQuery("SELECT rule_name FROM summary_items WHERE rule_id = ? ORDER BY added_at DESC LIMIT 1", arrayOf(ruleId.toString())).use { c ->
            if (c.moveToFirst()) return c.getString(0) ?: ""
        }
        return ""
    }

    fun clearSummaryItems(ruleId: Long, clearedAt: Long): Int {
        val cv = ContentValues().apply {
            put("active", 0)
            put("cleared_at", clearedAt)
        }
        return writableDatabase.update("summary_items", cv, "rule_id = ? AND active = 1", arrayOf(ruleId.toString()))
    }

    fun hasActiveSummary(ruleId: Long): Boolean {
        readableDatabase.rawQuery("SELECT 1 FROM summary_items WHERE rule_id = ? AND active = 1 LIMIT 1", arrayOf(ruleId.toString())).use { c ->
            return c.moveToFirst()
        }
    }

    fun countEvents(): Long {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM events", null).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    fun deleteAllEvents() {
        writableDatabase.delete("summary_items", null, null)
        writableDatabase.delete("events", null, null)
        writableDatabase.delete("digests", null, null)
        writableDatabase.delete("reminders", null, null)
    }

    private fun purgeKeepClause(now: Long = System.currentTimeMillis()): String =
        "NOT (decision = '${Decisions.COMPRESSED}' AND outcome = '${Outcomes.HELD}') " +
            "AND NOT (decision = '${Decisions.SNOOZED}' AND snooze_until > $now) " +
            "AND NOT (decision = '${Decisions.REMINDING}' AND outcome = '${Outcomes.ACTIVE}') " +
            "AND NOT EXISTS (SELECT 1 FROM summary_items si WHERE si.event_id = events.id AND si.active = 1)"

    /** True when a retention purge would actually remove something (so we only snapshot when needed). */
    fun hasPurgeableOlderThan(cutoff: Long): Boolean {
        readableDatabase.rawQuery(
            "SELECT 1 FROM events WHERE logged_at < ? AND ${purgeKeepClause()} LIMIT 1",
            arrayOf(cutoff.toString())
        ).use { return it.moveToFirst() }
    }

    /** Returns the number of deleted rows. Pending digest items, active snoozes, reminders and live-summary items are preserved. */
    fun purgeOlderThan(cutoff: Long): Int =
        writableDatabase.delete("events", "logged_at < ? AND ${purgeKeepClause()}", arrayOf(cutoff.toString()))

    /** Outstanding snoozes keyed by notification key, used by the listener to detect returned notifications. */
    fun getOutstandingSnoozes(): Map<String, Long> {
        val out = HashMap<String, Long>()
        readableDatabase.query(
            "events", arrayOf("notif_key", "snooze_until"), "decision = ? AND outcome IN (?, ?, ?)",
            arrayOf(Decisions.SNOOZED, Outcomes.SCHEDULED, Outcomes.CONFIRMED, Outcomes.REQUESTED),
            null, null, "logged_at ASC"
        ).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0)
                val until = c.getLong(1)
                if (until > (out[key] ?: 0L)) out[key] = until
            }
        }
        return out
    }

    /** If this key currently has an outstanding snooze, mark it as returned and return true. */
    fun consumeResurfacedSnooze(key: String, now: Long): Boolean {
        val candidates = mutableListOf<LogEvent>()
        readableDatabase.query(
            "events", null, "notif_key = ? AND decision = ? AND outcome IN (?, ?, ?)",
            arrayOf(key, Decisions.SNOOZED, Outcomes.SCHEDULED, Outcomes.CONFIRMED, Outcomes.REQUESTED),
            null, null, "logged_at DESC", "1"
        ).use { c ->
            while (c.moveToNext()) candidates += eventFromCursor(c)
        }
        val event = candidates.firstOrNull() ?: return false
        if (event.snoozeUntil > now + 10_000L) return false
        val cv = ContentValues().apply {
            put("outcome", Outcomes.RESURFACED)
            put("detail", "Snooze elapsed; notification returned at ${com.leothefleo49.hushline.core.Format.clock(now)}")
        }
        updateEvent(event.id, cv)
        return true
    }

    fun markDigestReleased(batchId: String, releasedAt: Long): Int {
        val cv = ContentValues().apply {
            put("outcome", Outcomes.RELEASED)
        }
        return writableDatabase.update(
            "events", cv, "batch_id = ? AND decision = ? AND outcome = ?",
            arrayOf(batchId, Decisions.COMPRESSED, Outcomes.HELD)
        )
    }

    fun getEventsSince(since: Long, limit: Int = 5000): List<LogEvent> {
        val out = mutableListOf<LogEvent>()
        readableDatabase.query("events", null, "logged_at >= ?", arrayOf(since.toString()), null, null, "logged_at DESC", limit.toString()).use { c ->
            while (c.moveToNext()) out += eventFromCursor(c)
        }
        return out
    }

    fun countEventsSince(since: Long): Long {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM events WHERE logged_at >= ?", arrayOf(since.toString())).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    /** All events in chronological order for export. [since] = 0 exports the complete retained log. */
    fun getEventsForExport(since: Long): List<LogEvent> {
        val out = ArrayList<LogEvent>()
        readableDatabase.query(
            "events", null, "logged_at >= ?", arrayOf(since.toString()), null, null, "logged_at ASC, id ASC"
        ).use { c ->
            while (c.moveToNext()) out += eventFromCursor(c)
        }
        return out
    }

    fun getAppStats(since: Long): List<AppStat> {
        val suppress = "('${Decisions.BLOCKED}','${Decisions.DISMISSED}','${Decisions.MUTED}','${Decisions.REDACTED}','${Decisions.SNOOZED}','${Decisions.COMPRESSED}','${Decisions.COOLDOWN_HELD}','${Decisions.AUTOPILOT}')"
        val sql = """SELECT pkg, MAX(app_label) AS app_label, COUNT(*) AS total,
            SUM(CASE WHEN decision IN $suppress THEN 1 ELSE 0 END) AS suppressed,
            SUM(CASE WHEN user_action = '${UserActions.OPENED}' THEN 1 ELSE 0 END) AS engaged,
            SUM(CASE WHEN user_action = '${UserActions.DISMISSED}' THEN 1 ELSE 0 END) AS ignored,
            SUM(CASE WHEN timing_verdict = 'MUTED_IN_TIME' THEN 1 ELSE 0 END) AS muted_in_time,
            SUM(CASE WHEN timing_verdict IN ('AT_RISK','LIKELY_LEAKED','NOT_CONFIRMED') OR outcome = 'FAILED' THEN 1 ELSE 0 END) AS risk,
            MAX(logged_at) AS last_at
            FROM events WHERE logged_at >= ? GROUP BY pkg ORDER BY total DESC"""
        val out = mutableListOf<AppStat>()
        readableDatabase.rawQuery(sql, arrayOf(since.toString())).use { c ->
            while (c.moveToNext()) {
                out += AppStat(
                    pkg = c.getString(0),
                    appLabel = c.getString(1) ?: c.getString(0),
                    total = c.getLong(2),
                    suppressed = c.getLong(3),
                    engaged = c.getLong(4),
                    ignored = c.getLong(5),
                    mutedInTime = c.getLong(6),
                    risk = c.getLong(7),
                    lastAt = c.getLong(8),
                )
            }
        }
        return out
    }

    fun getHourBuckets(since: Long): List<HourBucket> {
        val suppress = "('${Decisions.BLOCKED}','${Decisions.DISMISSED}','${Decisions.MUTED}','${Decisions.REDACTED}','${Decisions.SNOOZED}','${Decisions.COMPRESSED}','${Decisions.COOLDOWN_HELD}','${Decisions.AUTOPILOT}')"
        val sql = """SELECT CAST(strftime('%H', logged_at / 1000, 'unixepoch', 'localtime') AS INTEGER) AS h,
            COUNT(*) AS total,
            SUM(CASE WHEN decision IN $suppress THEN 1 ELSE 0 END) AS suppressed
            FROM events WHERE logged_at >= ? GROUP BY h ORDER BY h ASC"""
        val map = HashMap<Int, HourBucket>()
        readableDatabase.rawQuery(sql, arrayOf(since.toString())).use { c ->
            while (c.moveToNext()) {
                val h = c.getInt(0)
                map[h] = HourBucket(h, c.getLong(1), c.getLong(2))
            }
        }
        return map.values.sortedBy { it.hour }
    }

    fun getDecisionCounts(since: Long): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        readableDatabase.rawQuery(
            "SELECT decision, COUNT(*) FROM events WHERE logged_at >= ? GROUP BY decision ORDER BY COUNT(*) DESC",
            arrayOf(since.toString())
        ).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getLong(1)
        }
        return out
    }

    fun getVerdictCounts(since: Long): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        readableDatabase.rawQuery(
            "SELECT timing_verdict, COUNT(*) FROM events WHERE logged_at >= ? GROUP BY timing_verdict",
            arrayOf(since.toString())
        ).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getLong(1)
        }
        return out
    }

    fun getTypeCounts(since: Long): Map<String, Long> = groupCount("type_inferred", since)

    fun getFeedbackCounts(since: Long): Map<String, Long> = groupCount("feedback", since, "feedback != 'NONE'")

    fun getChannelCounts(since: Long): Map<String, Long> = groupCount("decision", since)

    private fun groupCount(column: String, since: Long, extraWhere: String = ""): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        val extra = if (extraWhere.isBlank()) "" else " AND $extraWhere"
        readableDatabase.rawQuery(
            "SELECT $column, COUNT(*) FROM events WHERE logged_at >= ?$extra GROUP BY $column ORDER BY COUNT(*) DESC",
            arrayOf(since.toString())
        ).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getLong(1)
        }
        return out
    }

    fun getTotals(since: Long): Totals {
        val suppress = "('${Decisions.BLOCKED}','${Decisions.DISMISSED}','${Decisions.MUTED}','${Decisions.REDACTED}','${Decisions.SNOOZED}','${Decisions.COMPRESSED}','${Decisions.COOLDOWN_HELD}','${Decisions.AUTOPILOT}')"
        val sql = """SELECT COUNT(*),
            COALESCE(SUM(CASE WHEN decision IN $suppress THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN suppression_confirmed = 1 THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN suppression_confirmed = 0 OR outcome = 'FAILED' THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN timing_verdict = 'MUTED_IN_TIME' THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN timing_verdict = 'AT_RISK' THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN timing_verdict = 'LIKELY_LEAKED' THEN 1 ELSE 0 END), 0),
            COALESCE(SUM(CASE WHEN feedback != 'NONE' THEN 1 ELSE 0 END), 0)
            FROM events WHERE logged_at >= ?"""
        readableDatabase.rawQuery(sql, arrayOf(since.toString())).use { c ->
            if (c.moveToFirst()) {
                return Totals(c.getLong(0), c.getLong(1), c.getLong(2), c.getLong(3), c.getLong(4), c.getLong(5), c.getLong(6), c.getLong(7))
            }
        }
        return Totals()
    }

    // -----------------------------------------------------------------------
    // Digests
    // -----------------------------------------------------------------------

    fun insertDigest(record: DigestRecord) {
        val cv = ContentValues().apply {
            put("id", record.id)
            if (record.ruleId == null) putNull("rule_id") else put("rule_id", record.ruleId)
            put("rule_name", record.ruleName)
            put("created_at", record.createdAt)
            put("release_at", record.releaseAt)
            put("status", record.status)
            put("released_at", record.releasedAt)
        }
        writableDatabase.insertWithOnConflict("digests", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateDigestStatus(id: String, status: String, releasedAt: Long) {
        val cv = ContentValues().apply {
            put("status", status)
            put("released_at", releasedAt)
        }
        writableDatabase.update("digests", cv, "id = ?", arrayOf(id))
    }

    fun updateDigestReleaseAt(id: String, releaseAt: Long) {
        val cv = ContentValues().apply { put("release_at", releaseAt) }
        writableDatabase.update("digests", cv, "id = ?", arrayOf(id))
    }

    fun getDigest(id: String): DigestRecord? {
        readableDatabase.query("digests", null, "id = ?", arrayOf(id), null, null, null).use { c ->
            if (c.moveToFirst()) return digestFromCursor(c)
        }
        return null
    }

    fun getPendingDigests(): List<DigestRecord> {
        val out = mutableListOf<DigestRecord>()
        readableDatabase.query("digests", null, "status = 'PENDING'", null, null, null, "release_at ASC").use { c ->
            while (c.moveToNext()) out += digestFromCursor(c)
        }
        return out
    }

    fun getDueDigests(now: Long): List<DigestRecord> {
        val out = mutableListOf<DigestRecord>()
        readableDatabase.query("digests", null, "status = 'PENDING' AND release_at <= ?", arrayOf(now.toString()), null, null, "release_at ASC").use { c ->
            while (c.moveToNext()) out += digestFromCursor(c)
        }
        return out
    }

    fun getEventsForBatch(batchId: String): List<LogEvent> {
        val out = mutableListOf<LogEvent>()
        readableDatabase.query("events", null, "batch_id = ?", arrayOf(batchId), null, null, "logged_at ASC").use { c ->
            while (c.moveToNext()) out += eventFromCursor(c)
        }
        return out
    }

    private fun digestFromCursor(c: Cursor): DigestRecord = DigestRecord(
        id = c.str("id"),
        ruleId = c.nullableLong("rule_id"),
        ruleName = c.str("rule_name"),
        createdAt = c.lng("created_at"),
        releaseAt = c.lng("release_at"),
        status = c.str("status"),
        releasedAt = c.lng("released_at"),
        count = 0,
    )

    // -----------------------------------------------------------------------
    // Reminders
    // -----------------------------------------------------------------------

    fun upsertReminder(r: ReminderRecord) {
        val cv = ContentValues().apply {
            put("event_id", r.eventId)
            put("notification_key", r.notificationKey)
            put("pkg", r.pkg)
            put("alert_id", r.alertId)
            put("title", r.title)
            put("text", r.text)
            put("interval_minutes", r.intervalMinutes)
            put("next_at", r.nextAt)
            put("active", if (r.active) 1 else 0)
            put("sound", r.sound)
            put("rule_name", r.ruleName)
        }
        writableDatabase.insertWithOnConflict("reminders", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getReminder(eventId: Long): ReminderRecord? {
        readableDatabase.query("reminders", null, "event_id = ?", arrayOf(eventId.toString()), null, null, null).use { c ->
            if (c.moveToFirst()) return reminderFromCursor(c)
        }
        return null
    }

    fun findReminderByKey(key: String): ReminderRecord? {
        readableDatabase.query("reminders", null, "notification_key = ? AND active = 1", arrayOf(key), null, null, "next_at DESC", "1").use { c ->
            if (c.moveToFirst()) return reminderFromCursor(c)
        }
        return null
    }

    fun findReminderByAlertId(alertId: Int): ReminderRecord? {
        readableDatabase.query("reminders", null, "alert_id = ?", arrayOf(alertId.toString()), null, null, null).use { c ->
            if (c.moveToFirst()) return reminderFromCursor(c)
        }
        return null
    }

    fun getActiveReminders(): List<ReminderRecord> {
        val out = mutableListOf<ReminderRecord>()
        readableDatabase.query("reminders", null, "active = 1", null, null, null, "next_at ASC").use { c ->
            while (c.moveToNext()) out += reminderFromCursor(c)
        }
        return out
    }

    fun getDueReminders(now: Long): List<ReminderRecord> {
        val out = mutableListOf<ReminderRecord>()
        readableDatabase.query("reminders", null, "active = 1 AND next_at <= ?", arrayOf(now.toString()), null, null, "next_at ASC").use { c ->
            while (c.moveToNext()) out += reminderFromCursor(c)
        }
        return out
    }

    fun updateReminderNext(eventId: Long, nextAt: Long) {
        val cv = ContentValues().apply { put("next_at", nextAt) }
        writableDatabase.update("reminders", cv, "event_id = ?", arrayOf(eventId.toString()))
    }

    fun stopReminder(eventId: Long) {
        val cv = ContentValues().apply { put("active", 0); put("next_at", 0) }
        writableDatabase.update("reminders", cv, "event_id = ?", arrayOf(eventId.toString()))
    }

    fun deleteReminder(eventId: Long) {
        writableDatabase.delete("reminders", "event_id = ?", arrayOf(eventId.toString()))
    }

    private fun reminderFromCursor(c: Cursor): ReminderRecord = ReminderRecord(
        eventId = c.lng("event_id"),
        notificationKey = c.str("notification_key"),
        pkg = c.str("pkg"),
        alertId = c.int("alert_id"),
        title = c.str("title"),
        text = c.str("text"),
        intervalMinutes = c.int("interval_minutes"),
        nextAt = c.lng("next_at"),
        active = c.int("active") == 1,
        sound = c.str("sound"),
        ruleName = c.str("rule_name"),
    )

    // -----------------------------------------------------------------------
    // Habits
    // -----------------------------------------------------------------------

    fun upsertHabitRow(pkg: String, hour: Int, shown: Long, engaged: Long, ignored: Long) {
        val cv = ContentValues().apply {
            put("pkg", pkg)
            put("hour", hour)
            put("shown", shown)
            put("engaged", engaged)
            put("ignored", ignored)
        }
        writableDatabase.insertWithOnConflict("app_stats", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteAllHabits() {
        writableDatabase.delete("app_stats", null, null)
    }

    fun loadHabitRows(): List<Triple<String, Int, LongArray>> {
        val out = mutableListOf<Triple<String, Int, LongArray>>()
        readableDatabase.query("app_stats", null, null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                out += Triple(c.getString(0), c.getInt(1), longArrayOf(c.getLong(2), c.getLong(3), c.getLong(4)))
            }
        }
        return out
    }

    // -----------------------------------------------------------------------
    // Mapping helpers
    // -----------------------------------------------------------------------

    private fun LogEvent.toContentValues(): ContentValues = ContentValues().apply {
        put("posted_at", postedAt)
        put("logged_at", loggedAt)
        put("pkg", pkg)
        put("app_label", appLabel)
        put("notif_key", key)
        put("notif_id", notificationId)
        put("tag", tag)
        put("title", title)
        put("text", text)
        put("big_text", bigText)
        put("conversation_title", conversationTitle)
        put("sender", sender)
        put("senders", senders)
        put("category_declared", categoryDeclared)
        put("type_inferred", typeInferred)
        put("type_confidence", typeConfidence)
        put("is_group_chat", if (isGroupChat) 1 else 0)
        put("is_group_summary", if (isGroupSummary) 1 else 0)
        put("is_ongoing", if (isOngoing) 1 else 0)
        put("is_clearable", if (isClearable) 1 else 0)
        put("channel_id", channelId)
        put("channel_name", channelName)
        put("channel_importance", channelImportance)
        put("alert_sound", if (alertSound) 1 else 0)
        put("alert_vibrate", if (alertVibrate) 1 else 0)
        put("alert_popup", if (alertPopup) 1 else 0)
        put("alert_fullscreen", if (alertFullscreen) 1 else 0)
        put("alert_requested", if (alertRequested) 1 else 0)
        put("neural_urgent", neuralUrgent)
        put("neural_important", neuralImportant)
        put("neural_promo", neuralPromo)
        put("neural_human", neuralHuman)
        put("neural_transactional", neuralTransactional)
        put("engagement_score", engagementScore)
        put("decision", decision)
        if (ruleId == null) putNull("rule_id") else put("rule_id", ruleId)
        put("rule_name", ruleName)
        put("outcome", outcome)
        if (suppressionConfirmed == null) putNull("suppression_confirmed") else put("suppression_confirmed", suppressionConfirmed)
        put("cancel_latency_ms", cancelLatencyMs)
        put("post_lag_ms", postLagMs)
        put("timing_verdict", timingVerdict)
        put("snooze_until", snoozeUntil)
        put("batch_id", batchId)
        put("mirror_id", mirrorId)
        put("removed_at", removedAt)
        put("removal_reason", removalReason)
        put("user_action", userAction)
        put("feedback", feedback)
        put("detail", detail)
        put("restored", if (restored) 1 else 0)
    }

    private fun eventFromCursor(c: Cursor): LogEvent = LogEvent(
        id = c.lng("id"),
        postedAt = c.lng("posted_at"),
        loggedAt = c.lng("logged_at"),
        pkg = c.str("pkg"),
        appLabel = c.str("app_label"),
        key = c.str("notif_key"),
        notificationId = c.int("notif_id"),
        tag = c.str("tag"),
        title = c.str("title"),
        text = c.str("text"),
        bigText = c.str("big_text"),
        conversationTitle = c.str("conversation_title"),
        sender = c.str("sender"),
        senders = c.str("senders"),
        categoryDeclared = c.str("category_declared"),
        typeInferred = c.str("type_inferred"),
        typeConfidence = c.flt("type_confidence"),
        isGroupChat = c.int("is_group_chat") == 1,
        isGroupSummary = c.int("is_group_summary") == 1,
        isOngoing = c.int("is_ongoing") == 1,
        isClearable = c.int("is_clearable") == 1,
        channelId = c.str("channel_id"),
        channelName = c.str("channel_name"),
        channelImportance = c.int("channel_importance"),
        alertSound = c.int("alert_sound") == 1,
        alertVibrate = c.int("alert_vibrate") == 1,
        alertPopup = c.int("alert_popup") == 1,
        alertFullscreen = c.int("alert_fullscreen") == 1,
        alertRequested = c.int("alert_requested") == 1,
        neuralUrgent = c.flt("neural_urgent"),
        neuralImportant = c.flt("neural_important"),
        neuralPromo = c.flt("neural_promo"),
        neuralHuman = c.flt("neural_human"),
        neuralTransactional = c.flt("neural_transactional"),
        engagementScore = c.flt("engagement_score"),
        decision = c.str("decision"),
        ruleId = c.nullableLong("rule_id"),
        ruleName = c.str("rule_name"),
        outcome = c.str("outcome"),
        suppressionConfirmed = c.nullableInt("suppression_confirmed"),
        cancelLatencyMs = c.lng("cancel_latency_ms"),
        postLagMs = c.lng("post_lag_ms"),
        timingVerdict = c.str("timing_verdict"),
        snoozeUntil = c.lng("snooze_until"),
        batchId = c.str("batch_id"),
        mirrorId = c.int("mirror_id"),
        removedAt = c.lng("removed_at"),
        removalReason = c.int("removal_reason"),
        userAction = c.str("user_action"),
        feedback = c.str("feedback"),
        detail = c.str("detail"),
        restored = c.int("restored") == 1,
    )

    companion object {
        const val DB_NAME = "hushline.db"
        const val DB_VERSION = 3
    }
}

// Cursor helpers
private fun Cursor.idx(name: String): Int = getColumnIndexOrThrow(name)
private fun Cursor.str(name: String): String = getString(idx(name)) ?: ""
private fun Cursor.lng(name: String): Long = getLong(idx(name))
private fun Cursor.int(name: String): Int = getInt(idx(name))
private fun Cursor.flt(name: String): Float = getFloat(idx(name))
private fun Cursor.nullableLong(name: String): Long? {
    val i = idx(name)
    return if (isNull(i)) null else getLong(i)
}
private fun Cursor.nullableInt(name: String): Int? {
    val i = idx(name)
    return if (isNull(i)) null else getInt(i)
}
