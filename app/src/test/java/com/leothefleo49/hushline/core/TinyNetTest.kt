package com.leothefleo49.hushline.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class TinyNetTest {
    companion object {
        private lateinit var net: TinyNet

        @JvmStatic
        @BeforeClass
        fun load() {
            val f = File("src/main/assets/tiny_net.json")
            assertTrue("Model asset missing at ${f.absolutePath}", f.exists())
            net = TinyNet.parse(f.readBytes())
            println("TinyNet loaded: params=${net.parameterCount}, weightBytes=${net.weightBytes}, assetBytes=${net.assetBytes}")
        }
    }

    private fun predict(title: String, text: String, category: String = "", group: Boolean = false): NeuralScores {
        val feat = FeatureExtractor.extract(title, text, category, group)
        assertEquals(177, feat.size)
        return net.scores(feat)
    }

    @Test
    fun modelDimensionsAndBudget() {
        assertEquals(177, net.inputs)
        assertEquals(16, net.hidden)
        assertEquals(5, net.outputs)
        assertEquals(listOf("urgent", "important", "promo", "human", "transactional"), net.outputNames)
        assertEquals(2933, net.parameterCount)
        assertEquals(2912, net.weightBytes) // int8 quantized weights (~2.8 KB)
        assertTrue("Asset should stay tiny (few KB, not MB)", net.assetBytes < 12_000)
    }

    @Test
    fun outputsAreProbabilities() {
        val p = net.predict(FloatArray(177))
        assertEquals(5, p.size)
        for (v in p) assertTrue("probability out of range: $v", v in 0f..1f)
        val text = predict("Mom", "Can you call me right now? Emergency!", "msg")
        for (v in listOf(text.urgent, text.important, text.promo, text.human, text.transactional)) {
            assertTrue(v in 0f..1f)
        }
    }

    @Test
    fun urgentDirectMessage() {
        val s = predict("Mom", "Can you call me right now? It's urgent, please pick up the phone.", "msg")
        assertTrue("urgent=${s.urgent}", s.urgent > 0.75f)
        assertTrue("important=${s.important}", s.important > 0.75f)
        assertTrue("human=${s.human}", s.human > 0.7f)
        assertTrue("promo=${s.promo}", s.promo < 0.25f)
    }

    @Test
    fun unseenUrgentParaphrase() {
        val s = predict("Alex", "Please call me back immediately, I'm stranded and need help.", "")
        assertTrue("urgent=${s.urgent}", s.urgent > 0.6f)
        assertTrue("important=${s.important}", s.important > 0.6f)
        assertTrue("promo=${s.promo}", s.promo < 0.2f)
    }

    @Test
    fun marketingIsPromoNotHuman() {
        val s = predict("MEGA SALE", "FLASH SALE: 50% off everything today only! Shop now before it's gone. Use code SAVE50.", "promo")
        assertTrue("promo=${s.promo}", s.promo > 0.85f)
        assertTrue("human=${s.human}", s.human < 0.25f)
        assertTrue("urgent=${s.urgent}", s.urgent < 0.3f)
    }

    @Test
    fun unseenPromoParaphrase() {
        val s = predict("Weekend offer", "Exclusive members-only deal: 40% off your entire order until Sunday. Claim your offer now.")
        assertTrue("promo=${s.promo}", s.promo > 0.6f)
        assertTrue("human=${s.human}", s.human < 0.3f)
        assertTrue("urgent=${s.urgent}", s.urgent < 0.25f)
    }

    @Test
    fun verificationCodeIsUrgentTransactional() {
        val s = predict("Hushline Bank", "482913 is your verification code. Do not share it with anyone. It expires in 10 minutes.", "")
        assertTrue("urgent=${s.urgent}", s.urgent > 0.7f)
        assertTrue("important=${s.important}", s.important > 0.8f)
        assertTrue("transactional=${s.transactional}", s.transactional > 0.8f)
        assertTrue("promo=${s.promo}", s.promo < 0.2f)
    }

    @Test
    fun deliveryIsTransactionalNotUrgent() {
        val s = predict("Amazon", "Your package is out for delivery and will arrive today between 2 and 4 PM.", "status")
        assertTrue("transactional=${s.transactional}", s.transactional > 0.8f)
        assertTrue("promo=${s.promo}", s.promo < 0.35f)
        assertTrue("urgent=${s.urgent}", s.urgent < 0.45f)
    }

    @Test
    fun newsIsNotPromo() {
        val s = predict("Daily Briefing", "5 things to know this morning: markets rally, storm warnings, and more.", "recommendation")
        assertTrue("promo=${s.promo}", s.promo < 0.55f)
        assertTrue("human=${s.human}", s.human < 0.3f)
        assertTrue("urgent=${s.urgent}", s.urgent < 0.35f)
    }

    @Test
    fun casualChatIsNotUrgentOrPromo() {
        val s = predict("Sarah", "Hey! How are you doing? Want to grab coffee next week?", "")
        // Raw human confidence is intentionally modest for out-of-vocabulary phrasing; NeuralEngine's
        // MessagingStyle calibration raises it to >= 80% for real chat notifications (covered in HabitsTest).
        assertTrue("human=${s.human}", s.human > 0.2f)
        assertTrue("urgent=${s.urgent}", s.urgent < 0.35f)
        assertTrue("promo=${s.promo}", s.promo < 0.35f)
        assertTrue("important=${s.important}", s.important < 0.75f)
    }

    @Test
    fun inferenceIsFastOnJvmHotPath() {
        val features = FeatureExtractor.extract("Family", "Mom: Can you call me right now? Emergency!", "msg", true)
        repeat(200) { net.predict(features) }
        val start = System.nanoTime()
        val iterations = 2000
        var checksum = 0f
        repeat(iterations) {
            checksum += net.predict(features)[0]
        }
        val avgNanos = (System.nanoTime() - start) / iterations.toDouble()
        println("Average TinyNet.predict(): %.2f µs (checksum=%.2f)".format(avgNanos / 1000.0, checksum))
        assertTrue("Expected sub-millisecond inference, got $avgNanos ns", avgNanos < 1_000_000)
    }
}
