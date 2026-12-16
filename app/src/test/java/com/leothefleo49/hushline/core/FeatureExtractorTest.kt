package com.leothefleo49.hushline.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureExtractorTest {

    @Test
    fun fnvBucketsMatchReferenceValues() {
        assertEquals(16, FeatureExtractor.bucket("urgent"))
        assertEquals(30, FeatureExtractor.bucket("verification"))
        assertEquals(20, FeatureExtractor.bucket("code"))
        assertEquals(43, FeatureExtractor.bucket("hello"))
        assertEquals(96, FeatureExtractor.bucket("482913"))
        assertEquals(147, FeatureExtractor.bucket("mega"))
        assertEquals(158, FeatureExtractor.bucket("sale"))
    }

    @Test
    fun unknownWordLandsInItsBucket() {
        val f = FeatureExtractor.extract("hello", "", "", false)
        assertEquals(0.66f, f[43], 0.0001f)
        assertEquals(0f, f[44], 0.0001f)
    }

    @Test
    fun repeatedTokensAreCappedAtThree() {
        val f = FeatureExtractor.extract("urgent urgent urgent urgent urgent", "", "", false)
        assertEquals(1.98f, f[16], 0.0001f)
    }

    @Test
    fun structuredFeaturesDescribeDirectMessageMetadata() {
        val urgent = FeatureExtractor.extract("Mom", "Can you call me right now? Emergency!", "msg", false)
        assertEquals(0f, urgent[160], 0f) // direct chat
        assertEquals(0f, urgent[161], 0f) // no "Sender: text" prefix in the body
        assertEquals(1f, urgent[166], 0f) // question mark
        assertEquals(1f, urgent[170], 0f) // messaging category
        assertEquals(0f, urgent[171], 0f) // not a promo category
    }

    @Test
    fun structuredFeatureColonGroupAndPunctuation() {
        val f = FeatureExtractor.extract(
            "Family",
            "Mom: Can you call me right now? Emergency!!!",
            "msg",
            true,
        )
        assertEquals(1f, f[160], 0f) // group chat
        assertEquals(1f, f[161], 0f) // colon sender
        assertEquals(0f, f[162], 0f) // not an OTP
        assertEquals(0f, f[163], 0f) // no URL
        assertEquals(0f, f[164], 0f) // no money
        assertEquals(1f, f[165], 0.001f) // 3 exclamation marks capped
        assertEquals(1f, f[166], 0f) // question mark
        assertEquals(1f, f[170], 0f) // message category
        assertEquals(0f, f[174], 0f) // no call signal
        assertEquals(0f, f[175], 0f) // no @
    }

    @Test
    fun structuredFeaturesMoneyUrlOtpCapsAndCategory() {
        val f = FeatureExtractor.extract(
            "Chase",
            "Your verification code 482913 was used for a \$25.00 purchase at https://example.com",
            "promo",
            false,
        )
        assertEquals(1f, f[162], 0f) // otp digits with context
        assertEquals(1f, f[163], 0f) // URL
        assertEquals(1f, f[164], 0f) // money
        assertEquals(1f, f[171], 0f) // promo category only
        assertEquals(0f, f[170], 0f)
        assertTrue(f[167] > 0f) // some uppercase letters in title
        assertTrue(f[168] > 0f) // length feature
        assertTrue(f[169] > 0f) // word count
    }

    @Test
    fun humanCueDensityFeature() {
        val chat = FeatureExtractor.extract("Sarah", "Hey! How are you doing? Want to grab coffee next week?", "", false)
        // hey, how, are, you, doing, want, grab, coffee = 8 cues -> capped at 1.0
        assertEquals(1f, chat[176], 0.001f)
        val promo = FeatureExtractor.extract("Members-only deal", "40% off your entire order until Sunday. Claim your offer now!", "promo", false)
        // "your" appears twice, so 2/4 = 0.5
        assertEquals(0.5f, promo[176], 0.001f)
        val none = FeatureExtractor.extract("UPS", "Package delivered", "", false)
        assertEquals(0f, none[176], 0.001f)
        assertEquals(177, chat.size)
    }

    @Test
    fun stemsShareSignalForUnseenInflections() {
        val a = FeatureExtractor.extract("", "immediately", "", false)
        val b = FeatureExtractor.extract("", "immediate", "", false)
        // Both words contribute a 5-char stem ("immed"); "immediate" also maps its whole token to that
        // bucket only if its hash collides, so compare the stem contribution directly.
        val stemBucket = FeatureExtractor.bucket("immed")
        assertEquals(0.33f, a[stemBucket], 0.001f)
        val expectedBStem = 0.66f * (minOf(1f, (if (FeatureExtractor.bucket("immediate") == stemBucket) 1f else 0f) + 0.5f))
        assertEquals(expectedBStem, b[stemBucket], 0.001f)
        assertTrue(b[FeatureExtractor.bucket("immediate")] > 0f)
        assertEquals(0f, a[FeatureExtractor.bucket("immediate")], 0.001f)
    }

    @Test
    fun categoryMappingMatchesTrainer() {
        val call = FeatureExtractor.extract("Unknown", "Missed call", "missed_call", false)
        assertEquals(1f, call[174], 0f)
        val alarm = FeatureExtractor.extract("Wake up", "Alarm 7:00", "alarm", false)
        assertEquals(1f, alarm[172], 0f)
        val system = FeatureExtractor.extract("Android", "USB charging", "status", false)
        assertEquals(1f, system[173], 0f)
        val recommendation = FeatureExtractor.extract("Daily Briefing", "5 things to know", "recommendation", false)
        assertEquals(0f, recommendation[171], 0f) // recommendations are not treated as declared promos
    }

    @Test
    fun tokenizationIsUnicodeFriendlyAndCaseFolded() {
        assertEquals(listOf("café", "привет", "123"), FeatureExtractor.tokenize("Café, ПРИВЕТ! 123"))
        assertEquals(listOf("hello", "world"), FeatureExtractor.tokenize("Hello_world"))
    }

    @Test
    fun numericOtpExtraction() {
        assertEquals("482913", FeatureExtractor.extractOtp("Bank", "482913 is your verification code. Do not share it."))
        assertEquals("482913", FeatureExtractor.extractOtp("Messages", "Your code is 482913"))
        assertEquals("614-882", FeatureExtractor.extractOtp("WhatsApp", "Your code is 614-882. Enter it to verify."))
        assertEquals("739204", FeatureExtractor.extractOtp("Google", "G-739204 is your Google verification code."))
        assertNull(FeatureExtractor.extractOtp("Mom", "Can you call me at 555-1234?"))
    }

    @Test
    fun promoAndCouponCodesAreNeverTreatedAsOtp() {
        assertNull(FeatureExtractor.extractOtp("MEGA SALE", "FLASH SALE 50% off! Use code SAVE50 at checkout."))
        assertNull(FeatureExtractor.extractOtp("Weekend deals", "Use code 1234 to save 20% off your next order, shop now!"))
        assertNull(FeatureExtractor.extractOtp("Coupon", "Enter promo code 5555 for free shipping."))
        assertNull(FeatureExtractor.extractOtp("Newsletter", "Your discount code is 8842. Save today."))
        // A real verification message with strong verification wording still yields the numeric code.
        assertEquals("482913", FeatureExtractor.extractOtp("Bank", "Verification code 482913 — save 10% on your next purchase"))
    }

    @Test
    fun alphanumericOtpExtractionRequiresStrongVerificationContext() {
        assertEquals("J4K9Q", FeatureExtractor.extractOtp("Steam", "Steam Guard code: J4K9Q"))
        assertEquals("G7K2M9", FeatureExtractor.extractOtp("Acme", "Your verification code is G7K2M9 at acme.com"))
        assertNull(FeatureExtractor.extractOtp("Shop", "Use code SAVE50 at checkout"))
        assertNull(FeatureExtractor.extractOtp("Acme", "Verify your account at https://acme.com/x7k2p9"))
        assertNull(FeatureExtractor.extractOtp("Acme", "Your verification link: https://acme.com/a1b2c3"))
    }

    @Test
    fun isRedactedBySystemDetectsAndroid15RedactionPhrase() {
        val hidden = TestData.snapshot(title = "Hushline Bank", text = "Sensitive notification content hidden", messaging = false)
        assertTrue(NotificationClassifier.isRedactedBySystem(hidden))
        val normal = TestData.snapshot(title = "Mom", text = "Dinner is ready", messaging = false)
        assertFalse(NotificationClassifier.isRedactedBySystem(normal))
    }
}
