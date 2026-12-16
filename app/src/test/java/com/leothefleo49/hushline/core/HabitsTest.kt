package com.leothefleo49.hushline.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HabitsTest {

    @Test
    fun habitStoreCountsAndPersists() {
        val persisted = mutableListOf<Triple<String, Int, LongArray>>()
        val store = HabitStore { pkg, hour, shown, engaged, ignored -> persisted += Triple(pkg, hour, longArrayOf(shown, engaged, ignored)) }
        store.recordShown("com.chat", 9)
        store.recordShown("com.chat", 9)
        store.recordEngaged("com.chat", 9)
        store.recordIgnored("com.chat", 9)
        store.recordShown("com.chat", 14)
        val s = store.stats("com.chat", 9)
        assertEquals(2, s.shown)
        assertEquals(1, s.engaged)
        assertEquals(1, s.ignored)
        // Bayesian smoothing: (1 + 1) / (2 + 4) = 0.333...
        assertEquals(2f / 6f, s.engagementRate, 0.0001f)
        assertEquals(5, persisted.size)
        assertEquals("com.chat", persisted.last().first)
        assertEquals(14, persisted.last().second)
        val app = store.appStats("com.chat")
        assertEquals(3, app.shown)
        assertEquals(1, app.engaged)
        assertEquals(1, app.ignored)
        // Unseen app has the neutral prior 1/4.
        assertEquals(0.25f, store.appStats("com.other").engagementRate, 0.0001f)
        assertEquals(0.25f, store.stats("com.chat", 23).engagementRate, 0.0001f)
    }

    @Test
    fun loadAndSnapshotRoundTrip() {
        val store = HabitStore()
        store.load(listOf(Triple("com.a", 8, longArrayOf(5, 2, 1)), Triple("com.b", 18, longArrayOf(9, 1, 7))))
        assertEquals(5, store.stats("com.a", 8).shown)
        assertEquals(2, store.stats("com.a", 8).engaged)
        assertEquals(9, store.stats("com.b", 18).shown)
        val rows = store.snapshotRows()
        assertEquals(2, rows.size)
        val reloaded = HabitStore()
        reloaded.load(rows)
        assertEquals(store.appStats("com.b").engaged, reloaded.appStats("com.b").engaged)
        store.clear()
        assertEquals(0, store.stats("com.a", 8).shown)
    }

    @Test
    fun hourIsClampedToValidRange() {
        val store = HabitStore()
        store.recordShown("com.a", 99)
        assertEquals(1, store.stats("com.a", 23).shown)
        store.recordShown("com.a", -3)
        assertEquals(1, store.stats("com.a", 0).shown)
        assertEquals(2, store.appStats("com.a").shown)
    }

    private fun rankerWithFeatures(scores: NeuralScores, screenOn: Boolean = true, appRate: Float = 0.5f, hourRate: Float = 0.5f, group: Boolean = false): PersonalRanker {
        val r = PersonalRanker()
        val f = r.features(scores, screenOn, appRate, hourRate, group)
        return r.also { lastFeatures = f }
    }

    private var lastFeatures: FloatArray = FloatArray(0)

    @Test
    fun rankerPriorsPreferHumanUrgentOverPromo() {
        val ranker = PersonalRanker()
        fun score(scores: NeuralScores): Float = ranker.score(ranker.features(scores, true, 0.5f, 0.5f, false))
        val urgent = score(NeuralScores(0.95f, 0.95f, 0.0f, 0.9f, 0.0f))
        val casual = score(NeuralScores(0.05f, 0.5f, 0.0f, 0.9f, 0.0f))
        val promo = score(NeuralScores(0.02f, 0.06f, 0.95f, 0.0f, 0.03f))
        assertTrue("urgent=$urgent casual=$casual promo=$promo", urgent > casual && casual > promo)
        assertTrue(urgent in 0f..1f && promo in 0f..1f)
    }

    @Test
    fun rankerLearnsFromPositiveAndNegativeFeedback() {
        val ranker = PersonalRanker()
        val scores = NeuralScores(0.1f, 0.35f, 0.0f, 0.8f, 0.0f)
        val f = ranker.features(scores, true, 0.5f, 0.5f, false)
        val before = ranker.score(f)
        ranker.update(f, engaged = true)
        val afterPositive = ranker.score(f)
        assertTrue("Positive feedback should increase score ($before -> $afterPositive)", afterPositive > before)
        assertEquals(1, ranker.updates)
        repeat(5) { ranker.update(f, engaged = false) }
        val afterNegative = ranker.score(f)
        assertTrue("Negative feedback should decrease score ($afterPositive -> $afterNegative)", afterNegative < afterPositive)
        assertEquals(6, ranker.updates)
        for (w in ranker.weights) assertTrue(w in -6f..6f)
    }

    @Test
    fun rankerPersistenceCallbackAndStateRestore() {
        var savedWeights: FloatArray? = null
        var savedUpdates = 0
        val ranker = PersonalRanker(onChange = { w, u -> savedWeights = w.copyOf(); savedUpdates = u })
        val f = ranker.features(NeuralScores(0.9f, 0.9f, 0f, 0.8f, 0f), false, 0.8f, 0.7f, true)
        ranker.update(f, true)
        assertEquals(1, savedUpdates)
        assertFalse(savedWeights!!.contentEquals(PersonalRanker.defaultWeights()))
        val restored = PersonalRanker(savedWeights, onChange = null).also { it.setState(savedWeights!!, savedUpdates) }
        assertEquals(savedUpdates, restored.updates)
        assertEquals(ranker.score(f), restored.score(f), 0.00001f)
        // Wrong-sized persisted arrays are ignored in favor of defaults.
        val bad = PersonalRanker(floatArrayOf(1f, 2f))
        assertEquals(PersonalRanker.FEATURE_COUNT, bad.weights.size)
    }

    @Test
    fun neuralEngineIntegratesModelHabitsAndRanker() {
        val net = TinyNet.parse(java.io.File("src/main/assets/tiny_net.json").readBytes())
        val habits = HabitStore()
        val ranker = PersonalRanker()
        val engine = NeuralEngine(net, habits, ranker)
        val promo = TestData.snapshot(pkg = "com.shop", title = "MEGA SALE", text = "50% off everything today only! Shop now!", messaging = false, category = "promo")
        val otp = TestData.snapshot(pkg = "com.bank", title = "Hushline Bank", text = "482913 is your verification code. Do not share it.", messaging = false)
        val urgent = TestData.snapshot(pkg = "com.chat", title = "Mom", text = "Can you call me right now? It's an emergency!", messaging = true)
        val a1 = engine.analyze(promo, true, 14, 1_700_000_000_000L)
        val a2 = engine.analyze(otp, true, 14, 1_700_000_000_000L)
        val a3 = engine.analyze(urgent, true, 14, 1_700_000_000_000L)
        assertEquals(NotificationType.PROMO, a1.type)
        assertEquals(NotificationType.OTP, a2.type)
        assertEquals("482913", a2.otpCode)
        assertEquals(NotificationType.MESSAGE, a3.type)
        assertTrue("promo engagement should be low, was ${a1.engagement}", a1.engagement < a3.engagement)
        assertTrue("urgent should score higher than promo: ${a3.scores.urgent} vs ${a1.scores.urgent}", a3.scores.urgent > a1.scores.urgent)
        assertEquals(3L, engine.totalAnalyses)
        assertTrue(engine.lastInferenceNanos > 0)
        assertTrue(engine.averageInferenceNanos > 0)

        // A promoted app with strong engagement history scores higher than an ignored app.
        val promoSnap = TestData.analysis(type = NotificationType.PROMO, promo = 0.9f, human = 0f, urgent = 0.02f, important = 0.05f)
        val before = ranker.score(ranker.features(promoSnap.scores, true, habits.appStats("com.shop").engagementRate, 0f, false))
        habits.recordShown("com.shop", 14)
        repeat(5) { habits.recordEngaged("com.shop", 14) }
        val after = ranker.score(ranker.features(promoSnap.scores, true, habits.appStats("com.shop").engagementRate, habits.stats("com.shop", 14).engagementRate, false))
        assertTrue("Habit-aware score should rise ($before -> $after)", after > before)
    }

    @Test
    fun engineCalibratesMessagingStyleHumanSignalAndPromoGate() {
        val net = TinyNet.parse(java.io.File("src/main/assets/tiny_net.json").readBytes())
        val engine = NeuralEngine(net, HabitStore(), PersonalRanker())
        // Short, unusual chat line: raw MLP may be unsure, but MessagingStyle guarantees a human conversation.
        val chat = TestData.snapshot(title = "Sarah", text = "Hey! How are you doing? Want to grab coffee next week?", messaging = true, category = "msg")
        val aChat = engine.analyze(chat, true, 12, 1L)
        assertTrue("human=${aChat.scores.human}", aChat.scores.human >= 0.80f)
        assertEquals(NotificationType.MESSAGE, aChat.type)
        // Spam that happens to use MessagingStyle is still held back by the promo gate.
        val spam = TestData.snapshot(title = "Shop", text = "FLASH SALE 70% off today only! Shop now and claim your gift card!", messaging = true, category = "msg")
        val aSpam = engine.analyze(spam, true, 12, 1L)
        assertTrue("promo=${aSpam.scores.promo}", aSpam.scores.promo >= 0.7f)
        assertEquals(NotificationType.PROMO, aSpam.type)
        // Non-messaging email with conversational cues gets a modest human boost.
        val email = TestData.snapshot(pkg = "com.google.android.gm", title = "Weekend plans", text = "Are you free for dinner on Saturday? Let me know what works.", messaging = false, category = "email")
        val aEmail = engine.analyze(email, true, 12, 1L)
        assertEquals(NotificationType.EMAIL, aEmail.type)
        assertTrue(aEmail.scores.human > 0.0f)
    }

    @Test
    fun engineCalibratesDeclaredCallAlarmAndSystemRedaction() {
        val net = TinyNet.parse(java.io.File("src/main/assets/tiny_net.json").readBytes())
        val engine = NeuralEngine(net, HabitStore(), PersonalRanker())
        val call = TestData.snapshot(title = "Mom", text = "Incoming call", messaging = false, category = "call")
        val aCall = engine.analyze(call, true, 12, 1L)
        assertEquals(NotificationType.CALL, aCall.type)
        assertTrue(aCall.scores.urgent >= 0.87f)
        assertTrue(aCall.scores.promo <= 0.1f)
        val hidden = TestData.snapshot(title = "Bank", text = "Sensitive notification content hidden", messaging = false)
        val aHidden = engine.analyze(hidden, true, 12, 2L)
        assertEquals(NotificationType.SENSITIVE, aHidden.type)
        assertEquals(null, aHidden.otpCode)
    }
}
