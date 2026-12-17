package com.leothefleo49.hushline

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.leothefleo49.hushline.core.AutopilotLevels
import com.leothefleo49.hushline.core.HabitStore
import com.leothefleo49.hushline.core.NeuralEngine
import com.leothefleo49.hushline.core.PersonalRanker
import com.leothefleo49.hushline.core.Rule
import com.leothefleo49.hushline.core.RuleEngine
import com.leothefleo49.hushline.core.TinyNet
import com.leothefleo49.hushline.data.DataSafety
import com.leothefleo49.hushline.data.HushDatabase
import com.leothefleo49.hushline.service.AlarmScheduler
import com.leothefleo49.hushline.service.LiveSummaryManager
import com.leothefleo49.hushline.service.NotificationChannels
import com.leothefleo49.hushline.service.UpdateManager
import com.leothefleo49.hushline.service.UpdateScheduler
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class HushApp : Application() {
    lateinit var prefs: Prefs
        private set
    lateinit var db: HushDatabase
        private set
    lateinit var habits: HabitStore
        private set
    lateinit var ranker: PersonalRanker
        private set
    lateinit var engine: NeuralEngine
        private set
    lateinit var appInfo: com.leothefleo49.hushline.core.AppInfoCache
        private set
    lateinit var ruleStore: RuleStore
        private set
    val io = Executors.newSingleThreadExecutor { r -> Thread(r, "hushline-io").apply { isDaemon = true } }
    val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(getSharedPreferences("hushline", Context.MODE_PRIVATE))
        // One-time policy upgrade: v1.2.0 keeps logs forever by default (old default was 90-day auto-purge).
        runCatching { prefs.applyDataSafetyPolicy() }
        // Before SQLiteOpenHelper can run any onUpgrade migration, keep a raw copy of the old DB files.
        runCatching { DataSafety.backupBeforeMigrationIfNeeded(this, HushDatabase.DB_VERSION) }
        db = HushDatabase(this)
        habits = HabitStore { pkg, hour, shown, engaged, ignored ->
            io.execute { runCatching { db.upsertHabitRow(pkg, hour, shown, engaged, ignored) } }
        }
        runCatching { habits.load(db.loadHabitRows()) }
        ranker = PersonalRanker(prefs.rankerWeights(), onChange = { weights, updates ->
            prefs.saveRanker(weights, updates)
        })
        engine = NeuralEngine(TinyNet.get(this), habits, ranker)
        appInfo = com.leothefleo49.hushline.core.AppInfoCache(this)
        ruleStore = RuleStore(db)
        runCatching { NotificationChannels.ensure(this) }
        runCatching { UpdateManager.reconcileAfterUpdate(this) }
        runCatching { UpdateScheduler.sync(this) }
        io.execute {
            runCatching { DataSafety.autoBackupIfDue(this@HushApp) }
            runCatching { runRetentionIfDue() }
            runCatching { AlarmScheduler.rescheduleAll(this@HushApp) }
            runCatching { LiveSummaryManager.refreshAll(this@HushApp) }
        }
        // Throttled GitHub release check on app open (JobScheduler also checks every ~15 minutes).
        runCatching { UpdateManager.checkInBackground(this, manual = false) }
    }

    fun runRetentionIfDue() {
        val last = prefs.lastPurgeAt
        val now = System.currentTimeMillis()
        if (now - last < TimeUnit.HOURS.toMillis(1)) return
        prefs.lastPurgeAt = now
        val days = prefs.retentionDays
        if (days > 0) {
            val cutoff = now - TimeUnit.DAYS.toMillis(days.toLong())
            // Even an explicit retention choice takes a raw safety snapshot before removing anything.
            if (db.hasPurgeableOlderThan(cutoff)) {
                DataSafety.createSnapshot(this, "pre-retention")
                db.purgeOlderThan(cutoff)
            }
        }
    }

    companion object {
        @Volatile
        lateinit var instance: HushApp
            private set

        fun get(context: Context): HushApp = context.applicationContext as HushApp
    }
}

/** Shared settings. Defaults are privacy- and calm-first. */
class Prefs(private val sp: SharedPreferences) {
    var autopilotEnabled: Boolean
        get() = sp.getBoolean("autopilot_enabled", false)
        set(value) = sp.edit().putBoolean("autopilot_enabled", value).apply()

    var autopilotLevel: String
        get() = sp.getString("autopilot_level", AutopilotLevels.BALANCED) ?: AutopilotLevels.BALANCED
        set(value) = sp.edit().putString("autopilot_level", value).apply()

    var personalizationEnabled: Boolean
        get() = sp.getBoolean("personalization_enabled", true)
        set(value) = sp.edit().putBoolean("personalization_enabled", value).apply()

    /** Default is 0 = keep forever. Older builds defaulted to 90-day auto-purge. */
    var retentionDays: Int
        get() = sp.getInt("retention_days", 0)
        set(value) = sp.edit().putInt("retention_days", value).apply()

    var lastPurgeAt: Long
        get() = sp.getLong("last_purge_at", 0L)
        set(value) = sp.edit().putLong("last_purge_at", value).apply()

    /** One-time v1.2.0 policy: logs are kept forever unless the user later explicitly opts into a retention window. */
    fun applyDataSafetyPolicy() {
        if (!sp.getBoolean("data_policy_v12", false)) {
            sp.edit().putInt("retention_days", 0).putBoolean("data_policy_v12", true).apply()
        }
    }

    var lastAutoBackupDay: String
        get() = sp.getString("last_auto_backup_day", "") ?: ""
        set(value) = sp.edit().putString("last_auto_backup_day", value).apply()

    var lastAutoBackupAt: Long
        get() = sp.getLong("last_auto_backup_at", 0L)
        set(value) = sp.edit().putLong("last_auto_backup_at", value).apply()

    // --- GitHub updater ---
    var autoUpdateEnabled: Boolean
        get() = sp.getBoolean("auto_update_enabled", true)
        set(value) = sp.edit().putBoolean("auto_update_enabled", value).apply()

    var lastUpdateCheckAt: Long
        get() = sp.getLong("last_update_check_at", 0L)
        set(value) = sp.edit().putLong("last_update_check_at", value).apply()

    var lastUpdateStatus: String
        get() = sp.getString("last_update_status", "") ?: ""
        set(value) = sp.edit().putString("last_update_status", value).apply()

    var lastUpdateError: String
        get() = sp.getString("last_update_error", "") ?: ""
        set(value) = sp.edit().putString("last_update_error", value).apply()

    var pendingUpdatePath: String
        get() = sp.getString("pending_update_path", "") ?: ""
        set(value) = sp.edit().putString("pending_update_path", value).apply()

    var pendingUpdateVersion: String
        get() = sp.getString("pending_update_version", "") ?: ""
        set(value) = sp.edit().putString("pending_update_version", value).apply()

    var pendingUpdateTag: String
        get() = sp.getString("pending_update_tag", "") ?: ""
        set(value) = sp.edit().putString("pending_update_tag", value).apply()

    var pendingUpdateVersionCode: Int
        get() = sp.getInt("pending_update_version_code", 0)
        set(value) = sp.edit().putInt("pending_update_version_code", value).apply()

    var lastExportAt: Long
        get() = sp.getLong("last_export_at", 0L)
        set(value) = sp.edit().putLong("last_export_at", value).apply()

    var vipEnabled: Boolean
        get() = sp.getBoolean("vip_enabled", true)
        set(value) = sp.edit().putBoolean("vip_enabled", value).apply()

    var vipTermsRaw: String
        get() = sp.getString("vip_terms", "") ?: ""
        set(value) = sp.edit().putString("vip_terms", value.trim()).apply()

    fun vipTerms(): List<String> = RuleEngine.splitCsv(vipTermsRaw)

    var pauseUntil: Long
        get() = sp.getLong("pause_until", 0L)
        set(value) = sp.edit().putLong("pause_until", value).apply()

    fun isPaused(now: Long = System.currentTimeMillis()): Boolean = pauseUntil > now

    private var analysesCount: Long = sp.getLong("engine_analyses", 0L)
    private var avgInferenceNs: Long = sp.getLong("engine_avg_ns", 0L)

    val lifetimeAnalyses: Long
        @Synchronized get() = analysesCount

    val lifetimeAvgInferenceNs: Long
        @Synchronized get() = avgInferenceNs

    /** Persist lifetime inference stats so the Insights card stays meaningful across process restarts. */
    @Synchronized
    fun recordInference(nanos: Long) {
        // Ignore cold-JIT / debugger outliers (>5 ms) so the displayed warm average reflects steady state.
        if (nanos <= 0 || nanos > 5_000_000L) return
        analysesCount++
        avgInferenceNs = if (analysesCount <= 1L) nanos else (avgInferenceNs * 0.8 + nanos * 0.2).toLong()
        sp.edit().putLong("engine_analyses", analysesCount).putLong("engine_avg_ns", avgInferenceNs).apply()
    }

    fun rankerWeights(): FloatArray? {
        val raw = sp.getString("ranker_weights", null) ?: return null
        val vals = raw.split(',').mapNotNull { it.trim().toFloatOrNull() }.toFloatArray()
        return vals.takeIf { it.size == PersonalRanker.FEATURE_COUNT }
    }

    fun rankerUpdates(): Int = sp.getInt("ranker_updates", 0)

    fun saveRanker(weights: FloatArray, updates: Int) {
        sp.edit()
            .putString("ranker_weights", weights.joinToString(","))
            .putInt("ranker_updates", updates)
            .apply()
    }

    fun loadCooldowns(): MutableMap<String, Long> {
        val out = HashMap<String, Long>()
        val raw = sp.getString("cooldowns", null) ?: return out
        runCatching {
            val obj = JSONObject(raw)
            obj.keys().forEach { k -> out[k] = obj.optLong(k, 0L) }
        }
        return out
    }

    @Synchronized
    fun saveCooldown(key: String, at: Long) {
        val map = loadCooldowns()
        map[key] = at
        val now = System.currentTimeMillis()
        // Drop entries older than a day to keep prefs small.
        val obj = JSONObject()
        map.forEach { (k, v) -> if (now - v < TimeUnit.DAYS.toMillis(2)) obj.put(k, v) }
        sp.edit().putString("cooldowns", obj.toString()).apply()
    }

    fun clearCooldowns() {
        sp.edit().remove("cooldowns").apply()
    }

    fun resetPersonalization() {
        sp.edit().remove("ranker_weights").putInt("ranker_updates", 0).apply()
    }
}

/** In-memory rule cache backed by SQLite. Listener threads read the volatile list; UI writes through save/delete. */
class RuleStore(private val db: HushDatabase) {
    @Volatile
    var rules: List<Rule> = runCatching { db.getRules() }.getOrDefault(emptyList())
        private set

    fun refresh() {
        rules = db.getRules()
    }

    @Synchronized
    fun save(rule: Rule): Long {
        val now = System.currentTimeMillis()
        val id: Long = if (rule.id == 0L) {
            val nextPriority = (rules.maxOfOrNull { it.priority } ?: 0) + 1
            val priority = if (rule.priority > 0) rule.priority else nextPriority
            db.insertRule(rule.copy(createdAt = if (rule.createdAt > 0) rule.createdAt else now, updatedAt = now, priority = priority))
        } else {
            val existingPriority = rules.firstOrNull { it.id == rule.id }?.priority ?: rule.priority
            val priority = if (rule.priority > 0) rule.priority else existingPriority
            db.updateRule(rule.copy(updatedAt = now, priority = priority))
            rule.id
        }
        refresh()
        ChangeBus.notifyChanged()
        return id
    }

    /** Swap a rule with its neighbour in evaluation order (lower priority number runs first). */
    @Synchronized
    fun move(ruleId: Long, up: Boolean) {
        val current = rules.toMutableList()
        val idx = current.indexOfFirst { it.id == ruleId }
        if (idx < 0) return
        val target = if (up) idx - 1 else idx + 1
        if (target !in current.indices) return
        val reordered = current.toMutableList()
        val tmp = reordered[idx]
        reordered[idx] = reordered[target]
        reordered[target] = tmp
        for ((pos, r) in reordered.withIndex()) db.updateRulePriority(r.id, pos + 1)
        refresh()
        ChangeBus.notifyChanged()
    }

    /** Add imported rules at the end of the evaluation order; returns how many were inserted. */
    @Synchronized
    fun importRules(imported: List<Rule>): Int {
        var nextPriority = (rules.maxOfOrNull { it.priority } ?: 0) + 1
        val now = System.currentTimeMillis()
        var count = 0
        for (r in imported) {
            if (r.name.isBlank()) continue
            val inserted = db.insertRule(
                r.copy(
                    id = 0L, priority = nextPriority++, createdAt = now, updatedAt = now,
                    triggerCount = 0L, lastTriggeredAt = 0L,
                )
            )
            if (inserted > 0) count++
        }
        refresh()
        ChangeBus.notifyChanged()
        return count
    }

    @Synchronized
    fun delete(id: Long) {
        db.deleteRule(id)
        refresh()
        ChangeBus.notifyChanged()
    }

    @Synchronized
    fun setEnabled(id: Long, enabled: Boolean) {
        val r = db.getRule(id) ?: return
        db.updateRule(r.copy(enabled = enabled, updatedAt = System.currentTimeMillis()))
        refresh()
        ChangeBus.notifyChanged()
    }

    @Synchronized
    fun incrementTrigger(id: Long, at: Long) {
        db.incrementRuleTrigger(id, at)
        refresh()
    }
}

/** Lightweight in-process change notifications so visible screens refresh after background log writes. */
object ChangeBus {
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun add(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun remove(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun notifyChanged() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listeners.forEach { it() }
        } else {
            main.post { listeners.forEach { it() } }
        }
    }
}
