package com.leothefleo49.hushline.core

import java.util.Locale

/**
 * Per-app / per-hour habit statistics. Updated when notifications are shown and when the user
 * opens or dismisses them. Kept in memory for zero-latency scoring and persisted asynchronously.
 */
class HabitStore(
    private val persist: ((pkg: String, hour: Int, shown: Long, engaged: Long, ignored: Long) -> Unit)? = null,
) {
    private val data = HashMap<String, LongArray>() // key "pkg|hour" -> [shown, engaged, ignored]

    @Synchronized
    fun load(rows: List<Triple<String, Int, LongArray>>) {
        data.clear()
        for ((pkg, hour, values) in rows) {
            data[key(pkg, hour)] = values.copyOf(3)
        }
    }

    private fun key(pkg: String, hour: Int) = "$pkg|${hour.coerceIn(0, 23)}"

    @Synchronized
    fun recordShown(pkg: String, hour: Int) {
        mutate(pkg, hour) { it[0]++ }
    }

    @Synchronized
    fun recordEngaged(pkg: String, hour: Int) {
        mutate(pkg, hour) { it[1]++ }
    }

    @Synchronized
    fun recordIgnored(pkg: String, hour: Int) {
        mutate(pkg, hour) { it[2]++ }
    }

    private fun mutate(pkg: String, hour: Int, change: (LongArray) -> Unit) {
        val h = hour.coerceIn(0, 23)
        val k = key(pkg, h)
        val arr = data.getOrPut(k) { LongArray(3) }
        change(arr)
        persist?.invoke(pkg, h, arr[0], arr[1], arr[2])
    }

    @Synchronized
    fun stats(pkg: String, hour: Int): HabitStats {
        val arr = data[key(pkg, hour)] ?: return HabitStats(0, 0, 0)
        return HabitStats(arr[0], arr[1], arr[2])
    }

    @Synchronized
    fun appStats(pkg: String): HabitStats {
        var shown = 0L
        var engaged = 0L
        var ignored = 0L
        for ((k, arr) in data) {
            if (k.startsWith("$pkg|")) {
                shown += arr[0]
                engaged += arr[1]
                ignored += arr[2]
            }
        }
        return HabitStats(shown, engaged, ignored)
    }

    @Synchronized
    fun snapshotRows(): List<Triple<String, Int, LongArray>> =
        data.map { (k, v) ->
            val idx = k.lastIndexOf('|')
            Triple(k.substring(0, idx), k.substring(idx + 1).toInt(), v.copyOf())
        }

    @Synchronized
    fun clear() {
        data.clear()
    }
}

/**
 * A single-neuron on-device personalization layer. It learns from real outcomes:
 * opens (label 1) and dismissals / "not important" feedback (label 0).
 * Weights start with sensible priors and adapt with online logistic SGD.
 */
class PersonalRanker(
    initialWeights: FloatArray? = null,
    private val onChange: ((FloatArray, Int) -> Unit)? = null,
) {
    var weights: FloatArray = initialWeights?.copyOf()?.takeIf { it.size == FEATURE_COUNT } ?: defaultWeights()
        private set
    var updates: Int = 0
        private set

    fun features(
        scores: NeuralScores,
        screenOn: Boolean,
        appEngagement: Float,
        hourEngagement: Float,
        groupChat: Boolean,
    ): FloatArray = floatArrayOf(
        1f,
        scores.urgent,
        scores.important,
        scores.promo,
        scores.human,
        scores.transactional,
        if (screenOn) 1f else 0f,
        appEngagement.coerceIn(0f, 1f),
        hourEngagement.coerceIn(0f, 1f),
        if (groupChat) 1f else 0f,
    )

    fun score(features: FloatArray): Float = sigmoid(dot(weights, features))

    fun update(features: FloatArray, engaged: Boolean, learningRate: Float = 0.09f) {
        val target = if (engaged) 1f else 0f
        val p = score(features)
        val err = target - p
        val next = weights.copyOf()
        for (i in next.indices) {
            val reg = if (i == 0) 0f else 0.0005f * next[i]
            next[i] = (next[i] + learningRate * (err * features[i] - reg)).coerceIn(-6f, 6f)
        }
        // Keep priors from being washed out by tiny samples.
        next[0] = next[0].coerceIn(-3f, 2.5f)
        weights = next
        updates++
        onChange?.invoke(next, updates)
    }

    fun setState(weights: FloatArray, updates: Int) {
        if (weights.size == FEATURE_COUNT) this.weights = weights.copyOf()
        this.updates = updates
    }

    fun describe(): String = String.format(
        Locale.US, "personal signals: %d · bias %.2f · urgency %.2f · promo %.2f · habit %.2f",
        updates, weights[0], weights[1], weights[3], weights[7]
    )

    private fun dot(w: FloatArray, x: FloatArray): Float {
        var s = 0f
        for (i in w.indices) s += w[i] * x[i]
        return s.coerceIn(-30f, 30f)
    }

    private fun sigmoid(z: Float): Float = (1.0 / (1.0 + kotlin.math.exp(-z.toDouble()))).toFloat()

    companion object {
        const val FEATURE_COUNT = 10

        fun defaultWeights(): FloatArray = floatArrayOf(
            -0.55f, // calm prior: most notifications are not worth interrupting
            1.35f,  // urgency strongly predicts engagement
            0.75f,  // importance
            -1.25f, // promo is usually ignored
            0.45f,  // human messages
            0.25f,  // transactional
            0.25f,  // screen on
            1.10f,  // apps the user engages with
            0.65f,  // hours when the user engages with this app
            -0.10f, // group chats slightly less engaging by default
        )
    }
}

/**
 * On-device neural analyzer: tiny quantized MLP + habit-aware personal engagement ranker +
 * hybrid type/OTP classifier. Sub-millisecond on modern phones and still fast on old ones.
 */
class NeuralEngine(
    val net: TinyNet,
    val habits: HabitStore,
    val ranker: PersonalRanker,
) {
    @Volatile var averageInferenceNanos: Long = 0L
        private set
    @Volatile var totalAnalyses: Long = 0L
        private set
    @Volatile var lastInferenceNanos: Long = 0L
        private set

    fun analyze(snapshot: NotificationSnapshot, screenOn: Boolean, hour: Int, now: Long = System.currentTimeMillis()): NotificationAnalysis {
        val t0 = System.nanoTime()
        val features = FeatureExtractor.extract(snapshot)
        val raw = net.scores(features)
        val otp = FeatureExtractor.extractOtp(snapshot.title, snapshot.body)
        val cat = NotificationClassifier.normalizeCategory(snapshot.categoryDeclared)

        var urgent = raw.urgent
        var important = raw.important
        var promo = raw.promo
        var human = raw.human
        var transactional = raw.transactional

        // Light calibration for high-precision metadata cases. These only move thresholds for obvious signals.
        if (otp != null) {
            urgent = maxOf(urgent, 0.86f)
            important = maxOf(important, 0.92f)
            transactional = maxOf(transactional, 0.88f)
            promo = minOf(promo, 0.12f)
        }
        if (cat == "call" || cat == "missed_call" || snapshot.template.contains("CallStyle")) {
            urgent = maxOf(urgent, 0.88f)
            important = maxOf(important, 0.9f)
            promo = minOf(promo, 0.05f)
        }
        if (cat == "alarm") {
            urgent = maxOf(urgent, 0.88f)
            important = maxOf(important, 0.92f)
            promo = minOf(promo, 0.05f)
        }
        if (cat == "promo") {
            promo = maxOf(promo, 0.82f)
        }
        // Metadata calibration: a real MessagingStyle conversation is human by construction. This keeps
        // the human signal useful for rules and Autopilot even on short, unusual phrasing the tiny MLP
        // has never seen. Marketing/spam that happens to use messaging style is excluded by the promo gate.
        if (snapshot.messagingStyle && promo < 0.55f) {
            human = maxOf(human, 0.80f)
        } else if ((cat == "msg" || cat == "email") && raw.human >= 0.2f && promo < 0.6f && transactional < 0.55f) {
            human = maxOf(human, (raw.human + 0.2f).coerceAtMost(0.85f))
        }
        val scores = NeuralScores(
            urgent = urgent.coerceIn(0f, 1f),
            important = important.coerceIn(0f, 1f),
            promo = promo.coerceIn(0f, 1f),
            human = human.coerceIn(0f, 1f),
            transactional = transactional.coerceIn(0f, 1f),
        )
        val (typeBase, confidence) = NotificationClassifier.infer(snapshot, scores, otp)
        val type = if (otp != null) NotificationType.OTP else typeBase
        val appRate = habits.appStats(snapshot.pkg).engagementRate
        val hourRate = habits.stats(snapshot.pkg, hour).engagementRate
        val rankFeatures = ranker.features(scores, screenOn, appRate, hourRate, snapshot.isGroupChat)
        val engagement = ranker.score(rankFeatures)
        val elapsed = System.nanoTime() - t0
        lastInferenceNanos = elapsed
        val n = totalAnalyses + 1
        totalAnalyses = n
        averageInferenceNanos = if (n == 1L) elapsed else (averageInferenceNanos * 0.9 + elapsed * 0.1).toLong()
        return NotificationAnalysis(
            scores = scores,
            type = type,
            typeConfidence = confidence,
            otpCode = otp,
            engagement = engagement,
            inferenceNanos = elapsed,
        )
    }

    fun updateRankerFromEvent(event: LogEvent, engaged: Boolean, screenOn: Boolean = true) {
        val s = NeuralScores(event.neuralUrgent, event.neuralImportant, event.neuralPromo, event.neuralHuman, event.neuralTransactional)
        val appRate = habits.appStats(event.pkg).engagementRate
        val hour = java.util.Calendar.getInstance().apply { timeInMillis = if (event.postedAt > 0) event.postedAt else event.loggedAt }.get(java.util.Calendar.HOUR_OF_DAY)
        val hourRate = habits.stats(event.pkg, hour).engagementRate
        val f = ranker.features(s, screenOn, appRate, hourRate, event.isGroupChat)
        ranker.update(f, engaged)
    }
}

/** True when an urgent notification should bypass suppression when "urgent breakthrough" is enabled. */
object UrgentGate {
    private val urgentWords = Regex(
        "(?i)\\b(emergency|urgent|asap|immediately|right now|right away|call me now|call me back|" +
            "need help|help me|locked out|come home|pick me up|missed call|fire|smoke|accident|hospital|" +
            "ambulance|police|danger|evacuate|stranded|where are you|are you ok|are you okay|" +
            "hurry|critical|outage|production is down)\\b"
    )

    fun qualifies(snapshot: NotificationSnapshot, analysis: NotificationAnalysis): Boolean {
        if (analysis.type in setOf(NotificationType.CALL, NotificationType.MISSED_CALL, NotificationType.ALARM, NotificationType.OTP)) return true
        if (analysis.scores.urgent >= 0.8f) return true
        return urgentWords.containsMatchIn(snapshot.title + "\n" + snapshot.body) && analysis.scores.promo < 0.6f
    }
}
