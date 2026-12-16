package com.leothefleo49.hushline.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationClassifierTest {

    private fun scores(urgent: Float = 0.1f, important: Float = 0.5f, promo: Float = 0.05f, human: Float = 0.5f, transactional: Float = 0.1f) =
        NeuralScores(urgent, important, promo, human, transactional)

    @Test
    fun messagingStyleIsMessageOrGroupChat() {
        val direct = TestData.snapshot(title = "Sarah", text = "Hey!", group = false, messaging = true, category = "msg")
        assertEquals(NotificationType.MESSAGE, NotificationClassifier.infer(direct, scores(human = 0.95f), null).first)
        val group = TestData.snapshot(title = "Family", text = "Mom: Dinner at 7", group = true, messaging = true, category = "msg")
        assertEquals(NotificationType.GROUP_CHAT, NotificationClassifier.infer(group, scores(human = 0.9f), null).first)
    }

    @Test
    fun otpWinsOverMessagingStyle() {
        val snap = TestData.snapshot(title = "Bank", text = "482913 is your verification code. Do not share it.", messaging = true)
        val r = NotificationClassifier.infer(snap, scores(urgent = 0.86f, important = 0.92f, transactional = 0.9f), "482913")
        assertEquals(NotificationType.OTP, r.first)
        assertEquals(0.95f, r.second, 0.001f)
    }

    @Test
    fun hiddenByAndroidIsDetectedBeforeEverythingElse() {
        val snap = TestData.snapshot(title = "Hushline Bank", text = "Sensitive notification content hidden", category = "msg", messaging = false)
        val r = NotificationClassifier.infer(snap, scores(), null)
        assertEquals(NotificationType.SENSITIVE, r.first)
        assertTrue(r.second > 0.95f)
    }

    @Test
    fun callsAndMissedCalls() {
        val missed = TestData.snapshot(title = "Mom", text = "Missed call", messaging = false, category = "missed_call")
        assertEquals(NotificationType.MISSED_CALL, NotificationClassifier.infer(missed, scores(), null).first)
        val call = TestData.snapshot(title = "Mom", text = "Incoming call", messaging = false, category = "call")
        assertEquals(NotificationType.CALL, NotificationClassifier.infer(call, scores(), null).first)
        val missedText = TestData.snapshot(title = "Unknown", text = "Missed call from +1 202 555 0142", messaging = false)
        assertEquals(NotificationType.MISSED_CALL, NotificationClassifier.infer(missedText, scores(), null).first)
    }

    @Test
    fun alarmCalendarAndReminderTypes() {
        val alarm = TestData.snapshot(title = "Wake up", text = "Alarm · 7:00 AM", messaging = false, category = "alarm")
        assertEquals(NotificationType.ALARM, NotificationClassifier.infer(alarm, scores(), null).first)
        val event = TestData.snapshot(title = "Standup", text = "Starts in 10 minutes · 10:00 – 10:15", messaging = false, category = "event")
        assertEquals(NotificationType.CALENDAR, NotificationClassifier.infer(event, scores(), null).first)
        val reminder = TestData.snapshot(title = "Dentist", text = "Reminder: dentist appointment tomorrow at 9:00 AM", messaging = false, category = "reminder")
        assertEquals(NotificationType.REMINDER, NotificationClassifier.infer(reminder, scores(), null).first)
    }

    @Test
    fun promoAndDeliveryAndSecurityTypes() {
        val promo = TestData.snapshot(pkg = "com.shop", title = "FLASH SALE", text = "50% off everything today only! Shop now!", messaging = false, category = "promo")
        assertEquals(NotificationType.PROMO, NotificationClassifier.infer(promo, scores(promo = 0.9f, human = 0f), null).first)
        val delivery = TestData.snapshot(pkg = "com.amazon", title = "Amazon", text = "Your package is out for delivery and will arrive today.", messaging = false, category = "status")
        assertEquals(NotificationType.DELIVERY, NotificationClassifier.infer(delivery, scores(transactional = 0.95f, human = 0f), null).first)
        val security = TestData.snapshot(pkg = "com.bank", title = "Chase", text = "A new sign-in from an unrecognized device was detected. Was this you?", messaging = false)
        assertEquals(NotificationType.SECURITY, NotificationClassifier.infer(security, scores(urgent = 0.8f, transactional = 0.8f), null).first)
    }

    @Test
    fun transactionTravelHealthNewsAndSystem() {
        assertEquals(NotificationType.TRANSACTION, NotificationClassifier.infer(
            TestData.snapshot(title = "Chase", text = "A \$23.99 purchase was made on your card ending 4821 at Netflix.", messaging = false),
            scores(transactional = 0.9f, human = 0.05f), null).first)
        assertEquals(NotificationType.TRAVEL, NotificationClassifier.infer(
            TestData.snapshot(title = "United Airlines", text = "Your flight UA 842 to Chicago is delayed by 35 minutes.", messaging = false),
            scores(transactional = 0.85f, human = 0.05f), null).first)
        assertEquals(NotificationType.HEALTH, NotificationClassifier.infer(
            TestData.snapshot(title = "Clinic", text = "Your lab results are now available to view.", messaging = false),
            scores(human = 0.1f), null).first)
        assertEquals(NotificationType.NEWS, NotificationClassifier.infer(
            TestData.snapshot(title = "Daily Briefing", text = "5 things to know this morning: markets rally, storm warnings, and more.", messaging = false, category = "recommendation"),
            scores(promo = 0.18f, human = 0f, important = 0.48f), null).first)
        assertEquals(NotificationType.SYSTEM, NotificationClassifier.infer(
            TestData.snapshot(pkg = "android", title = "Android System", text = "USB charging this device", messaging = false, category = "status"),
            scores(human = 0f), null).first)
    }

    @Test
    fun spamSmsAndPersonalEmail() {
        val spam = TestData.snapshot(pkg = "com.google.android.apps.messaging", title = "Messages", text = "You have won a \$500 gift card! Claim your prize now at http://spam.example", category = "msg", messaging = false)
        assertEquals(NotificationType.PROMO, NotificationClassifier.infer(spam, scores(promo = 0.95f, human = 0.02f, urgent = 0.02f), null).first)
        val personalEmail = TestData.snapshot(pkg = "com.google.android.gm", title = "Weekend plans", text = "Are you free for dinner on Saturday? Let me know what works.", messaging = false, category = "email")
        assertEquals(NotificationType.EMAIL, NotificationClassifier.infer(personalEmail, scores(human = 0.85f, promo = 0.0f), null).first)
        val emailPromo = TestData.snapshot(pkg = "com.google.android.gm", title = "Big Summer Sale starts now", text = "Up to 70% off thousands of items. Limited time only — shop now!", messaging = false, category = "email")
        assertEquals(NotificationType.PROMO, NotificationClassifier.infer(emailPromo, scores(promo = 0.9f, human = 0.05f), null).first)
    }

    @Test
    fun unknownFallsBackToOtherOrNeuralScores() {
        val unknown = TestData.snapshot(pkg = "com.weird", title = "Hello", text = "Something happened", messaging = false)
        assertEquals(NotificationType.OTHER, NotificationClassifier.infer(unknown, scores(urgent = 0.1f, important = 0.4f, promo = 0.1f, human = 0.2f, transactional = 0.1f), null).first)
        assertEquals(NotificationType.PROMO, NotificationClassifier.infer(unknown, scores(promo = 0.8f, human = 0.1f, transactional = 0.1f), null).first)
    }

    @Test
    fun groupChatDetectionHeuristics() {
        assertTrue(NotificationClassifier.detectGroupChat(true, true, 1, "hi", "com.whatsapp", "msg"))
        assertTrue(NotificationClassifier.detectGroupChat(true, false, 2, "hi", "com.whatsapp", "msg"))
        assertTrue(NotificationClassifier.detectGroupChat(true, false, 1, "Alice: hello everyone", "com.whatsapp", "msg"))
        assertTrue(NotificationClassifier.detectGroupChat(false, false, 0, "Alice: hello", "com.whatsapp", ""))
        assertFalse(NotificationClassifier.detectGroupChat(false, false, 0, "Alice: hello", "com.example.bank", ""))
        assertFalse(NotificationClassifier.detectGroupChat(true, false, 1, "Hey, how are you?", "com.whatsapp", "msg"))
        assertFalse(NotificationClassifier.detectGroupChat(false, false, 0, "Your code is 1234", "com.google.android.apps.messaging", "msg"))
    }

    @Test
    fun shortCodesAndPromoCodesAreNotOtpType() {
        val short = TestData.snapshot(title = "Uber", text = "Your Uber code is 8842", messaging = false)
        assertEquals(true, FeatureExtractor.extractOtp(short.title, short.body) == "8842")
        val coupon = TestData.snapshot(title = "MEGA SALE", text = "50% off! Use code SAVE50 at checkout.", messaging = false, category = "promo")
        assertEquals(null, FeatureExtractor.extractOtp(coupon.title, coupon.body))
    }
}
