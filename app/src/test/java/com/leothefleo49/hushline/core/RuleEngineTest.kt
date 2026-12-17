package com.leothefleo49.hushline.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

class RuleEngineTest {
    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    private lateinit var originalZone: TimeZone

    @Before
    fun useUtcAsDeviceZone() {
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(utc)
    }

    @After
    fun restoreDeviceZone() {
        TimeZone.setDefault(originalZone)
    }

    private fun rule(
        id: Long = 1L,
        name: String = "Test rule",
        conditions: ConditionSet = ConditionSet(),
        action: RuleAction = RuleAction(type = ActionType.MUTE),
        enabled: Boolean = true,
    ) = Rule(id = id, name = name, enabled = enabled, conditions = conditions, action = action)

    // ------------------------------------------------------------------ time

    @Test
    fun timeWindowCrossingMidnight() {
        val tc = TimeCondition(true, 22 * 60, 7 * 60, 0x7F)
        val mon23 = TestData.timestamp(2026, 6, 15, 23, 0, utc) // Monday
        val tue03 = TestData.timestamp(2026, 6, 16, 3, 0, utc) // Tuesday early morning
        val tue12 = TestData.timestamp(2026, 6, 16, 12, 0, utc)
        assertTrue(TimeEvaluator.matches(tc, mon23, utc))
        assertTrue(TimeEvaluator.matches(tc, tue03, utc))
        assertFalse(TimeEvaluator.matches(tc, tue12, utc))
        // A disabled time condition imposes no restriction at all.
        assertTrue(TimeEvaluator.matches(tc.copy(enabled = false), tue12, utc))
    }

    @Test
    fun crossingMidnightWindowUsesStartDayForDayMask() {
        val tc = TimeCondition(true, 22 * 60, 7 * 60, 1) // Mondays only (bit 0)
        val mon23 = TestData.timestamp(2026, 6, 15, 23, 0, utc)
        val tue03 = TestData.timestamp(2026, 6, 16, 3, 0, utc)
        val mon03 = TestData.timestamp(2026, 6, 15, 3, 0, utc) // spillover from Sunday, not selected
        val tue23 = TestData.timestamp(2026, 6, 16, 23, 0, utc)
        assertTrue(TimeEvaluator.matches(tc, mon23, utc))
        assertTrue(TimeEvaluator.matches(tc, tue03, utc))
        assertFalse(TimeEvaluator.matches(tc, mon03, utc))
        assertFalse(TimeEvaluator.matches(tc, tue23, utc))
    }

    @Test
    fun sameDayWindowAndWeekdays() {
        val tc = TimeCondition(true, 9 * 60, 17 * 60, 0x1F) // weekdays
        assertTrue(TimeEvaluator.matches(tc, TestData.timestamp(2026, 6, 15, 10, 0, utc), utc)) // Monday
        assertFalse(TimeEvaluator.matches(tc, TestData.timestamp(2026, 6, 15, 8, 59, utc), utc))
        assertFalse(TimeEvaluator.matches(tc, TestData.timestamp(2026, 6, 15, 17, 0, utc), utc)) // end exclusive
        assertFalse(TimeEvaluator.matches(tc, TestData.timestamp(2026, 6, 20, 10, 0, utc), utc)) // Saturday
        assertTrue(TimeEvaluator.matches(tc.copy(daysMask = 0x60), TestData.timestamp(2026, 6, 20, 10, 0, utc), utc))
    }

    @Test
    fun allDayWindowUsesDayMask() {
        val tc = TimeCondition(true, 12 * 60, 12 * 60, 0x60) // all day on weekends
        assertTrue(TimeEvaluator.matches(tc, TestData.timestamp(2026, 6, 20, 3, 0, utc), utc)) // Saturday
        assertFalse(TimeEvaluator.matches(tc, TestData.timestamp(2026, 6, 19, 3, 0, utc), utc)) // Friday
    }

    @Test
    fun nextWindowEndForCrossingWindow() {
        val tc = TimeCondition(true, 22 * 60, 7 * 60, 0x7F)
        val mon23 = TestData.timestamp(2026, 6, 15, 23, 0, utc)
        val tue07 = TestData.timestamp(2026, 6, 16, 7, 0, utc)
        assertEquals(tue07, TimeEvaluator.nextWindowEnd(tc, mon23, utc))
        val tue03 = TestData.timestamp(2026, 6, 16, 3, 0, utc)
        assertEquals(tue07, TimeEvaluator.nextWindowEnd(tc, tue03, utc))
    }

    @Test
    fun nextWindowEndForSameDayWindowAndWeekdays() {
        val tc = TimeCondition(true, 9 * 60, 17 * 60, 0x1F)
        val mon10 = TestData.timestamp(2026, 6, 15, 10, 0, utc)
        assertEquals(TestData.timestamp(2026, 6, 15, 17, 0, utc), TimeEvaluator.nextWindowEnd(tc, mon10, utc))
        val sat10 = TestData.timestamp(2026, 6, 20, 10, 0, utc)
        assertEquals(TestData.timestamp(2026, 6, 22, 17, 0, utc), TimeEvaluator.nextWindowEnd(tc, sat10, utc))
    }

    // ------------------------------------------------------------- conditions

    @Test
    fun appAndExcludeFilters() {
        val s = TestData.snapshot(pkg = "com.whatsapp", text = "hello")
        val a = TestData.analysis()
        val apps = ConditionSet(packages = listOf("com.whatsapp"))
        assertTrue(RuleEngine.matchesConditions(apps, s, a, TestData.context()))
        assertFalse(RuleEngine.matchesConditions(apps.copy(packages = listOf("com.other")), s, a, TestData.context()))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(excludePackages = listOf("com.whatsapp")), s, a, TestData.context()))
    }

    @Test
    fun keywordModesAndExclusions() {
        val s = TestData.snapshot(title = "Family", text = "Mom: Can you call me? Emergency!", group = true)
        val a = TestData.analysis()
        val any = ConditionSet(includeKeywords = listOf("invoice", "emergency"), keywordMode = KeywordMode.ANY)
        val all = ConditionSet(includeKeywords = listOf("emergency", "call"), keywordMode = KeywordMode.ALL)
        val missingAll = ConditionSet(includeKeywords = listOf("emergency", "invoice"), keywordMode = KeywordMode.ALL)
        assertTrue(RuleEngine.matchesConditions(any, s, a, TestData.context()))
        assertTrue(RuleEngine.matchesConditions(all, s, a, TestData.context()))
        assertFalse(RuleEngine.matchesConditions(missingAll, s, a, TestData.context()))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(excludeKeywords = listOf("emergency")), s, a, TestData.context()))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(excludeKeywords = listOf("lottery")), s, a, TestData.context()))
    }

    @Test
    fun senderAndRegexFilters() {
        val s = TestData.snapshot(title = "Family", text = "Mom: call me now", group = true, conversationTitle = "Family", sender = "Mom")
        val a = TestData.analysis()
        assertTrue(RuleEngine.matchesConditions(ConditionSet(senderText = "Family, Work"), s, a, TestData.context()))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(senderText = "Work, Golf"), s, a, TestData.context()))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(regex = "call me\\s+now"), s, a, TestData.context()))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(regex = "call me\\s+later"), s, a, TestData.context()))
        // Invalid regex never matches and never crashes.
        assertFalse(RuleEngine.matchesConditions(ConditionSet(regex = "([unclosed"), s, a, TestData.context()))
    }

    @Test
    fun typeGroupAndNeuralFilters() {
        val s = TestData.snapshot(pkg = "com.whatsapp", group = true, text = "Mom: hi")
        val a = TestData.analysis(urgent = 0.2f, important = 0.5f, promo = 0.12f, human = 0.9f, transactional = 0.05f, type = NotificationType.GROUP_CHAT)
        val ctx = TestData.context()
        assertTrue(RuleEngine.matchesConditions(ConditionSet(types = setOf(NotificationType.GROUP_CHAT)), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(types = setOf(NotificationType.PROMO)), s, a, ctx))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(groupChat = Tri.YES), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(groupChat = Tri.NO), s, a, ctx))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(groupChat = Tri.ANY), s, a, ctx))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(minUrgency = 0.15f, minImportance = 0.4f, maxPromo = 0.2f, minHuman = 0.8f), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(minUrgency = 0.5f), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(minPromo = 0.6f), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(minTransactional = 0.5f), s, a, ctx))
    }

    @Test
    fun ongoingSafetyModes() {
        val a = TestData.analysis()
        val ctx = TestData.context()
        val ongoing = TestData.snapshot(ongoing = true, messaging = false, title = "Downloading", text = "42%")
        val normal = TestData.snapshot(ongoing = false)
        assertFalse(RuleEngine.matchesConditions(ConditionSet(), ongoing, a, ctx)) // SKIP default
        assertTrue(RuleEngine.matchesConditions(ConditionSet(), normal, a, ctx))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(ongoing = OngoingMode.ONLY), ongoing, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(ongoing = OngoingMode.ONLY), normal, a, ctx))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(ongoing = OngoingMode.ANY), ongoing, a, ctx))
    }

    @Test
    fun deviceContextConditions() {
        val s = TestData.snapshot()
        val a = TestData.analysis()
        val ctx = TestData.context(screenOn = false, charging = true, headphones = true, network = NetworkCondition.WIFI)
        assertTrue(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(screenOn = Tri.NO, charging = Tri.YES, headphones = Tri.YES, network = NetworkCondition.WIFI)), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(screenOn = Tri.YES)), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(charging = Tri.NO)), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(network = NetworkCondition.CELLULAR)), s, a, ctx))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(network = NetworkCondition.ANY)), s, a, ctx))
    }

    @Test
    fun scheduleConditionInsideEngine() {
        val s = TestData.snapshot()
        val a = TestData.analysis()
        val tc = TimeCondition(true, 22 * 60, 7 * 60, 0x7F)
        val ctxNight = TestData.context(now = TestData.timestamp(2026, 6, 15, 23, 0, utc))
        val ctxNoon = TestData.context(now = TestData.timestamp(2026, 6, 15, 12, 0, utc))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(time = tc), s, a, ctxNight, ctxNight.now))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(time = tc), s, a, ctxNoon, ctxNoon.now))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(time = tc.copy(enabled = false)), s, a, ctxNoon, ctxNoon.now))
    }

    // ---------------------------------------------------------------- actions

    @Test
    fun everyActionTypeMapsToItsPlan() {
        val s = TestData.snapshot(pkg = "com.shop", title = "MEGA SALE", text = "50% off", messaging = false, category = "promo")
        val a = TestData.analysis(type = NotificationType.PROMO, promo = 0.95f, human = 0.0f, urgent = 0.02f, important = 0.05f)
        val ctx = TestData.context()
        fun eval(type: ActionType, minutes: Int = 45, mirror: Boolean = false, redactTitle: Boolean = false, sound: String = "chime"): PlannedAction =
            RuleEngine.evaluate(s, a, listOf(rule(conditions = ConditionSet(packages = listOf("com.shop")), action = RuleAction(type, minutes, mirror, redactTitle, false, sound))), ctx, ctx.now, CooldownTracker())

        assertEquals(Decisions.BLOCKED, (eval(ActionType.BLOCK) as PlannedAction.Suppress).decision)
        assertEquals(MirrorMode.NONE, (eval(ActionType.BLOCK) as PlannedAction.Suppress).mirror)
        assertEquals(Decisions.DISMISSED, (eval(ActionType.DISMISS) as PlannedAction.Suppress).decision)
        val mute = eval(ActionType.MUTE) as PlannedAction.Suppress
        assertEquals(Decisions.MUTED, mute.decision)
        assertEquals(MirrorMode.SILENT, mute.mirror)
        val redact = eval(ActionType.REDACT, redactTitle = true) as PlannedAction.Suppress
        assertEquals(Decisions.REDACTED, redact.decision)
        assertEquals(MirrorMode.REDACT, redact.mirror)
        val snooze = eval(ActionType.SNOOZE, minutes = 30) as PlannedAction.Suppress
        assertEquals(Decisions.SNOOZED, snooze.decision)
        assertEquals(30, snooze.snoozeMinutes)
        val digest = eval(ActionType.DIGEST, minutes = 0) as PlannedAction.Suppress
        assertEquals(Decisions.COMPRESSED, digest.decision)
        assertEquals(0, digest.digestMinutes)
        val alert = eval(ActionType.ALERT, sound = "chime") as PlannedAction.Alert
        assertFalse(alert.remind)
        assertEquals("chime", alert.sound)
        val remind = eval(ActionType.REMIND, minutes = 7, sound = "silent") as PlannedAction.Alert
        assertTrue(remind.remind)
        assertEquals(7, remind.intervalMinutes)
        assertEquals("silent", remind.sound)
        val otp = eval(ActionType.EXTRACT_OTP) as PlannedAction.ExtractOtp
        assertEquals(1L, otp.ruleId)
        val replyRule = rule(conditions = ConditionSet(packages = listOf("com.shop")), action = RuleAction(type = ActionType.AUTO_REPLY, replyText = "  On my way!  "))
        val reply = RuleEngine.evaluate(s, a, listOf(replyRule), ctx, ctx.now, CooldownTracker()) as PlannedAction.Reply
        assertEquals("On my way!", reply.text)
        assertEquals("Test rule", reply.ruleName)
    }

    @Test
    fun firstMatchingEnabledRuleWins() {
        val s = TestData.snapshot(pkg = "com.shop", text = "Sale")
        val a = TestData.analysis(promo = 0.9f)
        val ctx = TestData.context()
        val rules = listOf(
            rule(id = 1, name = "disabled", conditions = ConditionSet(packages = listOf("com.shop")), action = RuleAction(type = ActionType.BLOCK), enabled = false),
            rule(id = 2, name = "mute first", conditions = ConditionSet(packages = listOf("com.shop")), action = RuleAction(type = ActionType.MUTE)),
            rule(id = 3, name = "dismiss second", conditions = ConditionSet(packages = listOf("com.shop")), action = RuleAction(type = ActionType.DISMISS)),
        )
        val plan = RuleEngine.evaluate(s, a, rules, ctx, ctx.now, CooldownTracker()) as PlannedAction.Suppress
        assertEquals("mute first", plan.ruleName)
        assertEquals(Decisions.MUTED, plan.decision)
    }

    @Test
    fun noRuleMatchAllows() {
        val s = TestData.snapshot(pkg = "com.shop")
        val plan = RuleEngine.evaluate(s, TestData.analysis(), emptyList(), TestData.context()) as PlannedAction.Allow
        assertEquals(Decisions.ALLOWED, plan.decision)
    }

    @Test
    fun urgentBreakthroughLetsUrgentPassButNotPromos() {
        val urgentSnap = TestData.snapshot(title = "Mom", text = "Can you call me right now? It's an emergency!", messaging = true)
        val urgentA = TestData.analysis(urgent = 0.94f, important = 0.95f, human = 0.9f, type = NotificationType.MESSAGE)
        val promoSnap = TestData.snapshot(pkg = "com.shop", title = "MEGA SALE", text = "50% off today only", messaging = false, category = "promo")
        val promoA = TestData.analysis(urgent = 0.02f, important = 0.05f, promo = 0.95f, human = 0f, type = NotificationType.PROMO)
        val ctx = TestData.context()
        val muteRule = listOf(rule(conditions = ConditionSet(packages = listOf("com.example.chat", "com.shop")), action = RuleAction(type = ActionType.MUTE, urgentBreakthrough = true)))
        val urgentPlan = RuleEngine.evaluate(urgentSnap, urgentA, muteRule, ctx, ctx.now, CooldownTracker()) as PlannedAction.Allow
        assertEquals(Decisions.BREAKTHROUGH, urgentPlan.decision)
        assertEquals("Test rule", urgentPlan.ruleName)
        val promoPlan = RuleEngine.evaluate(promoSnap, promoA, muteRule, ctx, ctx.now, CooldownTracker()) as PlannedAction.Suppress
        assertEquals(Decisions.MUTED, promoPlan.decision)
        // With the toggle off, the urgent notification is suppressed like everything else.
        val noBreak = listOf(rule(conditions = ConditionSet(packages = listOf("com.example.chat")), action = RuleAction(type = ActionType.MUTE, urgentBreakthrough = false)))
        assertTrue(RuleEngine.evaluate(urgentSnap, urgentA, noBreak, ctx, ctx.now, CooldownTracker()) is PlannedAction.Suppress)
    }

    @Test
    fun cooldownAllowsFirstSuppressesRepeatsAndExpires() {
        val s = TestData.snapshot(group = true, conversationTitle = "Hiking crew", title = "Hiking crew", text = "Lily: snacks?")
        val a = TestData.analysis(urgent = 0.05f, human = 0.85f, type = NotificationType.GROUP_CHAT)
        val base = TestData.timestamp(2026, 6, 15, 12, 0, utc)
        val ctx = TestData.context(now = base)
        val tracker = CooldownTracker()
        val cooldownRule = listOf(rule(id = 9, name = "Cooldown", conditions = ConditionSet(groupChat = Tri.YES), action = RuleAction(type = ActionType.COOLDOWN, minutes = 15, mirror = false, urgentBreakthrough = true)))
        val first = RuleEngine.evaluate(s, a, cooldownRule, ctx, base, tracker) as PlannedAction.Allow
        assertEquals(Decisions.COOLDOWN_STARTED, first.decision)
        assertTrue(first.cooldownKey.contains("hiking crew"))
        tracker.mark(first.cooldownKey, base)
        val second = RuleEngine.evaluate(s.copy(text = "Lily: more snacks"), a, cooldownRule, TestData.context(now = base + 5 * 60_000L), base + 5 * 60_000L, tracker) as PlannedAction.Suppress
        assertEquals(Decisions.COOLDOWN_HELD, second.decision)
        assertEquals(MirrorMode.NONE, second.mirror)
        // After the window expires, the next one is allowed and starts a new window.
        val third = RuleEngine.evaluate(s, a, cooldownRule, TestData.context(now = base + 16 * 60_000L), base + 16 * 60_000L, tracker) as PlannedAction.Allow
        assertEquals(Decisions.COOLDOWN_STARTED, third.decision)
    }

    @Test
    fun cooldownMirrorModeKeepsSilentCopies() {
        val s = TestData.snapshot(group = true, conversationTitle = "Family", title = "Family", text = "Dad: hello")
        val a = TestData.analysis()
        val base = TestData.timestamp(2026, 6, 15, 12, 0, utc)
        val tracker = CooldownTracker()
        val r = listOf(rule(id = 4, conditions = ConditionSet(groupChat = Tri.YES), action = RuleAction(type = ActionType.COOLDOWN, minutes = 10, mirror = true, urgentBreakthrough = false)))
        val first = RuleEngine.evaluate(s, a, r, TestData.context(now = base), base, tracker) as PlannedAction.Allow
        tracker.mark(first.cooldownKey, base)
        val second = RuleEngine.evaluate(s, a, r, TestData.context(now = base + 60_000L), base + 60_000L, tracker) as PlannedAction.Suppress
        assertEquals(Decisions.COOLDOWN_HELD, second.decision)
        assertEquals(MirrorMode.SILENT, second.mirror)
    }

    @Test
    fun cooldownKeyIsScopedToConversation() {
        val tracker = CooldownTracker()
        val groupA = TestData.snapshot(group = true, conversationTitle = "Family", title = "Family", text = "Mom: hi")
        val groupB = TestData.snapshot(group = true, conversationTitle = "Work", title = "Work", text = "Boss: hi")
        val directA = TestData.snapshot(group = false, sender = "Mom", title = "Mom", text = "hi")
        val directB = TestData.snapshot(group = false, sender = "Sarah", title = "Sarah", text = "hi")
        assertNotEquals(tracker.key(1, groupA), tracker.key(1, groupB))
        assertNotEquals(tracker.key(1, directA), tracker.key(1, directB))
        assertEquals(tracker.key(1, groupA), tracker.key(1, groupA.copy(text = "changed")))
    }

    @Test
    fun digestReleaseAtRespectsDurationAndSchedule() {
        val noSchedule = rule(action = RuleAction(type = ActionType.DIGEST, minutes = 30))
        val base = TestData.timestamp(2026, 6, 15, 23, 0, utc)
        assertEquals(base + 30 * 60_000L, RuleEngine.digestReleaseAt(noSchedule, base, utc))
        val zeroNoSchedule = rule(action = RuleAction(type = ActionType.DIGEST, minutes = 0))
        assertEquals(base + 60 * 60_000L, RuleEngine.digestReleaseAt(zeroNoSchedule, base, utc))
        val zeroSchedule = rule(
            conditions = ConditionSet(time = TimeCondition(true, 22 * 60, 7 * 60, 0x7F)),
            action = RuleAction(type = ActionType.DIGEST, minutes = 0),
        )
        assertEquals(TestData.timestamp(2026, 6, 16, 7, 0, utc), RuleEngine.digestReleaseAt(zeroSchedule, base, utc))
    }

    // -------------------------------------------------------------- autopilot

    private fun promoSnap() = TestData.snapshot(pkg = "com.shop", title = "MEGA SALE", text = "50% off today only!", messaging = false, category = "promo")
    private fun promoAnalysis(engagement: Float = 0.2f) = TestData.analysis(urgent = 0.02f, important = 0.06f, promo = 0.95f, human = 0f, type = NotificationType.PROMO, engagement = engagement)

    @Test
    fun autopilotSuppressesOnlyLowEngagementNonUrgentItems() {
        assertNull(RuleEngine.evaluateAutopilot(promoSnap(), promoAnalysis(0.2f), enabled = false, threshold = 0.34f, screenOn = false))
        val held = RuleEngine.evaluateAutopilot(promoSnap(), promoAnalysis(0.2f), enabled = true, threshold = 0.34f, screenOn = false)
        assertNotNull(held)
        assertEquals(Decisions.AUTOPILOT, held!!.decision)
        assertEquals(MirrorMode.SILENT, held.mirror)
        assertNull(RuleEngine.evaluateAutopilot(promoSnap(), promoAnalysis(0.5f), enabled = true, threshold = 0.34f, screenOn = false))
    }

    @Test
    fun autopilotNeverTouchesCriticalTypesOrOngoingOrUrgent() {
        val low = TestData.analysis(urgent = 0.05f, important = 0.3f, promo = 0.1f, human = 0.1f, engagement = 0.1f)
        for (t in listOf(NotificationType.CALL, NotificationType.MISSED_CALL, NotificationType.ALARM, NotificationType.OTP, NotificationType.SECURITY, NotificationType.HEALTH)) {
            assertNull("type $t must pass", RuleEngine.evaluateAutopilot(promoSnap(), low.copy(type = t), enabled = true, threshold = 0.5f, screenOn = false))
        }
        val ongoing = promoSnap().copy(isOngoing = true)
        assertNull(RuleEngine.evaluateAutopilot(ongoing, promoAnalysis(0.1f), enabled = true, threshold = 0.5f, screenOn = false))
        val urgent = promoAnalysis(0.1f).copy(scores = NeuralScores(0.8f, 0.9f, 0.01f, 0.1f, 0f), type = NotificationType.MESSAGE)
        assertNull(RuleEngine.evaluateAutopilot(promoSnap(), urgent, enabled = true, threshold = 0.5f, screenOn = false))
    }

    @Test
    fun autopilotProtectsDirectMentionsAndStrongHumanMessages() {
        val mention = promoSnap().copy(title = "Work chat", text = "Elena: @you can you check this?", isGroupChat = true)
        val mentionAnalysis = TestData.analysis(urgent = 0.35f, human = 0.6f, promo = 0f, engagement = 0.1f, type = NotificationType.GROUP_CHAT)
        assertNull(RuleEngine.evaluateAutopilot(mention, mentionAnalysis, enabled = true, threshold = 0.5f, screenOn = false))
        val human = promoSnap().copy(title = "Mom", text = "Call me when you can")
        val humanAnalysis = TestData.analysis(urgent = 0.3f, human = 0.8f, promo = 0f, engagement = 0.1f, type = NotificationType.MESSAGE)
        assertNull(RuleEngine.evaluateAutopilot(human, humanAnalysis, enabled = true, threshold = 0.5f, screenOn = false))
    }

    @Test
    fun autopilotIsStricterWhileScreenIsOn() {
        val a = promoAnalysis(0.3f)
        assertNotNull(RuleEngine.evaluateAutopilot(promoSnap(), a, enabled = true, threshold = 0.34f, screenOn = false))
        // On-screen effective threshold is 0.34 * 0.85 = 0.289, so 0.30 is delivered.
        assertNull(RuleEngine.evaluateAutopilot(promoSnap(), a, enabled = true, threshold = 0.34f, screenOn = true))
    }

    @Test
    fun wifiAudioAndLocationConditions() {
        val s = TestData.snapshot()
        val a = TestData.analysis()
        val ctx = TestData.context().copy(
            wifiSsid = "HomeNet-5G",
            audioDeviceName = "WH-1000XM5 | Car Audio",
            latitude = 40.7128,
            longitude = -74.0060,
        )
        assertTrue(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(wifiSsid = "homenet-5g")), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(wifiSsid = "Office")), s, a, ctx))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(audioDeviceName = "1000xm5")), s, a, ctx))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(audioDeviceName = "car audio")), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(audioDeviceName = "AirPods")), s, a, ctx))
        assertTrue(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(latitude = 40.7135, longitude = -74.0070, radiusMeters = 200)), s, a, ctx))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(latitude = 40.8000, longitude = -74.0060, radiusMeters = 200)), s, a, ctx))
        // No location available -> a location condition safely does not match.
        assertFalse(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(latitude = 40.7128, longitude = -74.0060, radiusMeters = 500)), s, a, TestData.context()))
        assertFalse(RuleEngine.matchesConditions(ConditionSet(device = DeviceCondition(wifiSsid = "HomeNet-5G")), s, a, TestData.context()))
    }

    @Test
    fun haversineDistanceIsAccurate() {
        // ~111.2 km per degree of latitude at the equator.
        val oneDegree = RuleEngine.haversineMeters(0.0, 0.0, 1.0, 0.0)
        assertEquals(111_195.0, oneDegree, 200.0)
        assertEquals(0.0, RuleEngine.haversineMeters(40.0, -74.0, 40.0, -74.0), 0.001)
        val nycToNewark = RuleEngine.haversineMeters(40.7128, -74.0060, 40.7357, -74.1724)
        assertEquals(14_500.0, nycToNewark, 1_500.0)
    }

    @Test
    fun vipGateMatchesNamesChatsAndWordsCaseInsensitively() {
        val s = TestData.snapshot(title = "Family", text = "Mom: Please pick up the kids after school.", group = true, conversationTitle = "Family", sender = "Mom")
        assertEquals("MOM", VipGate.match(s, listOf("Boss", "MOM")))
        assertEquals("school", VipGate.match(s, listOf("school")))
        assertEquals("family", VipGate.match(s, listOf("family")))
        assertEquals(null, VipGate.match(s, listOf("lottery", "Alice")))
        assertEquals(null, VipGate.match(s, emptyList()))
    }

    @Test
    fun autopilotLevelsMapToThresholds() {
        assertEquals(0.22f, AutopilotLevels.threshold(AutopilotLevels.CONSERVATIVE), 0.0001f)
        assertEquals(0.34f, AutopilotLevels.threshold(AutopilotLevels.BALANCED), 0.0001f)
        assertEquals(0.48f, AutopilotLevels.threshold(AutopilotLevels.AGGRESSIVE), 0.0001f)
    }
}
