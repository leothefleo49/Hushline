package com.leothefleo49.hushline.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimingAndModelsTest {

    @Test
    fun quietSourceNeedsNoTimingRisk() {
        assertEquals(TimingVerdict.QUIET_BY_SOURCE, TimingPolicy.verdict(alertRequested = false, postLagMs = 0, cancelLatencyMs = 5, confirmed = null))
        assertEquals(TimingVerdict.QUIET_BY_SOURCE, TimingPolicy.verdict(alertRequested = false, postLagMs = 5000, cancelLatencyMs = 5000, confirmed = true))
    }

    @Test
    fun timingBudgetBoundaries() {
        assertEquals(TimingVerdict.MUTED_IN_TIME, TimingPolicy.verdict(true, 100, 50, null))
        assertEquals(TimingVerdict.MUTED_IN_TIME, TimingPolicy.verdict(true, 200, 100, null)) // exactly 300 ms
        assertEquals(TimingVerdict.AT_RISK, TimingPolicy.verdict(true, 250, 51, null)) // 301 ms
        assertEquals(TimingVerdict.AT_RISK, TimingPolicy.verdict(true, 500, 400, null)) // exactly 900 ms
        assertEquals(TimingVerdict.LIKELY_LEAKED, TimingPolicy.verdict(true, 600, 301, null)) // 901 ms
        assertEquals(TimingVerdict.NOT_CONFIRMED, TimingPolicy.verdict(true, 50, 5, false))
        assertEquals(TimingVerdict.MUTED_IN_TIME, TimingPolicy.verdict(true, 50, 5, true))
    }

    @Test
    fun negativeOrSillyLagsAreClamped() {
        assertEquals(TimingVerdict.MUTED_IN_TIME, TimingPolicy.verdict(true, -500, 10, null))
        assertEquals(60_000L, TimingPolicy.safeLag(999_999L))
        assertEquals(0L, TimingPolicy.safeLag(-5L))
        assertEquals(TimingVerdict.LIKELY_LEAKED, TimingPolicy.verdict(true, 5000, 10_000, null))
    }

    @Test
    fun confirmationCanOnlyFailOrRelaxAnUnconfirmedVerdict() {
        assertEquals(TimingVerdict.MUTED_IN_TIME, TimingPolicy.reevaluateWithConfirmation(TimingVerdict.MUTED_IN_TIME, true))
        assertEquals(TimingVerdict.AT_RISK, TimingPolicy.reevaluateWithConfirmation(TimingVerdict.AT_RISK, true))
        assertEquals(TimingVerdict.LIKELY_LEAKED, TimingPolicy.reevaluateWithConfirmation(TimingVerdict.LIKELY_LEAKED, true))
        assertEquals(TimingVerdict.AT_RISK, TimingPolicy.reevaluateWithConfirmation(TimingVerdict.NOT_CONFIRMED, true))
        assertEquals(TimingVerdict.NOT_CONFIRMED, TimingPolicy.reevaluateWithConfirmation(TimingVerdict.MUTED_IN_TIME, false))
        assertEquals(TimingVerdict.QUIET_BY_SOURCE, TimingPolicy.reevaluateWithConfirmation(TimingVerdict.QUIET_BY_SOURCE, true))
    }

    @Test
    fun alertProfileSummaries() {
        val quiet = AlertProfile()
        assertFalse(quiet.anyAlert)
        assertEquals("quiet", quiet.summary())
        val loud = AlertProfile(channelId = "c", channelName = "Chats", channelImportance = 4, sound = true, vibration = true, popup = true, fullScreen = false)
        assertTrue(loud.anyAlert)
        assertEquals(listOf("sound", "vibration", "popup"), loud.kinds)
        assertEquals("sound + vibration + popup", loud.summary())
        assertTrue(AlertProfile(fullScreen = true).anyAlert)
    }

    @Test
    fun ruleJsonRoundTripsEveryField() {
        val rule = Rule(
            id = 42,
            name = "Complex rule",
            enabled = false,
            conditions = ConditionSet(
                packages = listOf("com.whatsapp", "com.slack"),
                excludePackages = listOf("com.example"),
                includeKeywords = listOf("urgent", "invoice"),
                keywordMode = KeywordMode.ALL,
                excludeKeywords = listOf("promo"),
                senderText = "Mom, Family",
                regex = "code\\s+\\d{6}",
                types = setOf(NotificationType.MESSAGE, NotificationType.GROUP_CHAT, NotificationType.OTP),
                groupChat = Tri.YES,
                ongoing = OngoingMode.ONLY,
                minUrgency = 0.55f,
                minImportance = 0.65f,
                minPromo = null,
                maxPromo = 0.35f,
                minHuman = 0.6f,
                minTransactional = 0.8f,
                time = TimeCondition(enabled = true, startMinute = 22 * 60 + 30, endMinute = 6 * 60 + 15, daysMask = 0x3E),
                device = DeviceCondition(
                    screenOn = Tri.YES, charging = Tri.NO, headphones = Tri.YES, network = NetworkCondition.CELLULAR,
                    wifiSsid = "HomeNet", audioDeviceName = "Buds", latitude = 40.7128, longitude = -74.0060, radiusMeters = 350,
                ),
            ),
            action = RuleAction(type = ActionType.DIGEST, minutes = 0, mirror = true, redactTitle = true, urgentBreakthrough = true, alertSound = "chime"),
            createdAt = 111L,
            updatedAt = 222L,
            triggerCount = 7L,
            lastTriggeredAt = 333L,
            priority = 17,
        )
        val json = rule.toJson()
        val parsed = ruleFromJson(JSONObject(json.toString()))
        assertEquals(rule.copy(conditions = rule.conditions.copy(device = rule.conditions.device), action = rule.action), parsed)
        assertEquals(rule.conditions, parsed.conditions)
        assertEquals(rule.action, parsed.action)
        assertNull(parsed.conditions.minPromo)
        assertEquals(0.35f, parsed.conditions.maxPromo!!, 0.0001f)
        assertEquals(0x3E, parsed.conditions.time!!.daysMask)
        assertEquals(NetworkCondition.CELLULAR, parsed.conditions.device.network)
        assertEquals("HomeNet", parsed.conditions.device.wifiSsid)
        assertEquals("Buds", parsed.conditions.device.audioDeviceName)
        assertEquals(40.7128, parsed.conditions.device.latitude!!, 0.00001)
        assertEquals(-74.0060, parsed.conditions.device.longitude!!, 0.00001)
        assertEquals(350, parsed.conditions.device.radiusMeters)
        assertEquals("chime", parsed.action.alertSound)
        assertEquals(17, parsed.priority)
    }

    @Test
    fun autoReplyAndCustomSoundJsonRoundTrip() {
        val replyRule = Rule(name = "Driving reply", conditions = ConditionSet(packages = listOf("com.whatsapp")), action = RuleAction(type = ActionType.AUTO_REPLY, replyText = "I'm driving — talk soon!"))
        val parsedReply = ruleFromJson(JSONObject(replyRule.toJson().toString()))
        assertEquals(ActionType.AUTO_REPLY, parsedReply.action.type)
        assertEquals("I'm driving — talk soon!", parsedReply.action.replyText)

        val custom = "custom:content://media/internal/audio/media/42"
        val soundRule = Rule(name = "Custom siren", conditions = ConditionSet(packages = listOf("com.bank")), action = RuleAction(type = ActionType.ALERT, alertSound = custom, replyText = "ignored for alert"))
        val parsedSound = ruleFromJson(JSONObject(soundRule.toJson().toString()))
        assertEquals(ActionType.ALERT, parsedSound.action.type)
        assertEquals(custom, parsedSound.action.alertSound)
        assertTrue(RuleDescriber.actionLine(soundRule).contains("custom sound"))

        // Garbage sound values still fall back safely, and legacy JSON without new fields keeps defaults.
        val legacy = JSONObject("""{"name":"Legacy","conditions":{"packages":["com.a"]},"action":{"type":"REMIND","minutes":5,"alertSound":"bogus"}}""")
        val parsedLegacy = ruleFromJson(legacy)
        assertEquals("alarm", parsedLegacy.action.alertSound)
        assertEquals("", parsedLegacy.action.replyText)
        assertEquals(0, parsedLegacy.priority)
        assertFalse(parsedLegacy.conditions.device.hasLocation)
        assertFalse(parsedLegacy.conditions.device.isActive)
    }

    @Test
    fun deviceConditionIsActiveForNewSignals() {
        assertTrue(DeviceCondition(wifiSsid = "Home").isActive)
        assertTrue(DeviceCondition(audioDeviceName = "Buds").isActive)
        assertTrue(DeviceCondition(latitude = 1.0, longitude = 2.0).isActive)
        assertFalse(DeviceCondition(latitude = 1.0, longitude = null).hasLocation)
    }

    @Test
    fun corruptedRuleFieldsFallBackSafely() {
        val obj = JSONObject()
        obj.put("name", "Broken values")
        obj.put("conditions", JSONObject().apply {
            put("keywordMode", "NOT_A_MODE")
            put("groupChat", "MAYBE")
            put("ongoing", "NEVER")
            put("device", JSONObject().apply {
                put("screenOn", "??")
                put("network", "??")
            })
        })
        obj.put("action", JSONObject().apply {
            put("type", "UNKNOWN_ACTION")
            put("minutes", 999999)
            put("alertSound", "airhorn")
        })
        val r = ruleFromJson(obj)
        assertEquals("Broken values", r.name)
        assertEquals(KeywordMode.ANY, r.conditions.keywordMode)
        assertEquals(Tri.ANY, r.conditions.groupChat)
        assertEquals(OngoingMode.SKIP, r.conditions.ongoing)
        assertEquals(Tri.ANY, r.conditions.device.screenOn)
        assertEquals(NetworkCondition.ANY, r.conditions.device.network)
        assertEquals(ActionType.DISMISS, r.action.type)
        assertEquals(10080, r.action.minutes)
        assertEquals("alarm", r.action.alertSound)
        assertTrue(r.enabled)
    }

    @Test
    fun conditionSetIsEmptyAndActiveFlags() {
        assertTrue(ConditionSet().isEmpty)
        assertFalse(ConditionSet(packages = listOf("com.a")).isEmpty)
        assertFalse(ConditionSet(minPromo = 0.5f).isEmpty)
        assertFalse(ConditionSet(time = TimeCondition()).isEmpty)
        assertFalse(ConditionSet(device = DeviceCondition(screenOn = Tri.YES)).isEmpty)
        assertFalse(DeviceCondition().isActive)
        assertTrue(DeviceCondition(charging = Tri.NO).isActive)
    }

    @Test
    fun formatHelpers() {
        assertEquals("22:05", Format.timeLabel(22 * 60 + 5))
        assertEquals("00:00", Format.timeLabel(24 * 60))
        assertEquals("65%", Format.score(0.654f))
        assertEquals("15m", Format.durationMinutesLabel(15))
        assertEquals("1h", Format.durationMinutesLabel(60))
        assertEquals("1h 30m", Format.durationMinutesLabel(90))
        assertEquals("2d", Format.durationMinutesLabel(2880))
        assertEquals("512 B", Format.bytes(512))
        assertEquals("1.0 KB", Format.bytes(1024))
    }

    @Test
    fun weekdayAndWeekendMasks() {
        assertEquals("Every day", TimeCondition(daysMask = 0x7F).daysLabel())
        assertEquals("Weekdays", TimeCondition(daysMask = 0x1F).daysLabel())
        assertEquals("Weekends", TimeCondition(daysMask = 0x60).daysLabel())
        assertEquals("Mon Wed Fri", TimeCondition(daysMask = 0x15).daysLabel())
    }
}
