package com.leothefleo49.hushline.core

import java.util.Locale

/**
 * Feature layout shared with model/train_tiny_net.py. Any change here must be mirrored there.
 *   0..159  hashed token + 5-char stem buckets (FNV-1a 32-bit, UTF-8 bytes)
 *   160..176 structured metadata and conversational-density features
 */
object FeatureExtractor {
    const val TEXT_BUCKETS = 160
    const val FEATURE_COUNT = 177
    const val HIDDEN = 24
    const val OUTPUTS = 5

    private val tokenRegex = Regex("[\\p{L}\\p{N}]+")
    private val otpContext = Regex(
        "(?i)\\b(code|otp|pin|passcode|verification|verify|one[- ]time|2fa|two[- ]factor|confirm(?:ation)? code)\\b"
    )
    private val otpDigits = Regex("(?<!\\d)(?:\\d{3}-\\d{3}|\\d{4,8})(?!\\d)")
    private val strongOtpContext = Regex(
        "(?i)\\b(verification|verify|one[- ]time|otp|passcode|security code|login code|sign[- ]in code|" +
            "confirmation code|2fa|two[- ]factor|steam guard(?: code)?|guard code|authentication code|temporary pin)\\b"
    )
    private val promoCodePhrase = Regex("(?i)\\b(promo|coupon|discount|offer|gift|voucher|referral|save|use|enter)\\s+code\\b")
    private val promoSignal = Regex("(?i)\\b(save|discount|deal|deals|sale|coupon|promo|voucher|shop now|order now|off your|%\\s*off|free shipping)\\b")
    private val urlOrEmail = Regex("(?i)https?://\\S+|www\\.\\S+|\\S+@\\S+")
    private val colonSender = Regex("^[^:\\n]{1,32}:\\s+\\S")
    private val urlRegex = Regex("(?i)https?://|www\\.")
    private val moneyRegex = Regex("(?i)[$€£¥₹]\\s?\\d|\\b(?:usd|eur|gbp|inr|rs\\.?)\\s?\\d")
    private val callWords = Regex("(?i)missed call|incoming call|declined call")

    private val commCats = setOf("message", "msg", "social", "email")
    private val promoCats = setOf("promo")
    private val eventCats = setOf("event", "reminder", "alarm")
    private val systemCats = setOf("progress", "status", "service", "system", "navigation", "transport", "error")
    private val callCats = setOf("call", "missed_call")
    private val humanCues = setOf(
        "you", "your", "youre", "we", "us", "our", "hey", "hi", "hello", "thanks", "thank", "please",
        "can", "could", "would", "lets", "how", "what", "want", "free", "still", "tomorrow", "tonight",
        "later", "dinner", "lunch", "coffee", "weekend", "home", "love", "happy", "birthday", "congrats",
        "sorry", "see", "talk", "chat", "meet", "grab", "come", "bring", "doing",
    )

    /** FNV-1a 32-bit over UTF-8 bytes, matching the Python trainer. */
    fun fnv1a(token: String): Int {
        var h = 2166136261u.toInt()
        for (b in token.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toInt() and 0xFF)
            h *= 16777619
        }
        return h
    }

    fun bucket(token: String): Int {
        val unsigned = fnv1a(token).toLong() and 0xFFFFFFFFL
        return (unsigned % TEXT_BUCKETS).toInt()
    }

    fun tokenize(text: String): List<String> =
        tokenRegex.findAll(text.lowercase(Locale.ROOT)).map { it.value }.toList()

    fun extractOtpDigits(title: String, body: String): String? {
        val combined = "$title\n$body"
        if (!otpContext.containsMatchIn(combined)) return null
        // "Use code 1234 to save 20% off" is a coupon, not a verification code.
        if (promoSignal.containsMatchIn(combined) && !strongOtpContext.containsMatchIn(combined)) return null
        return otpDigits.find(combined)?.value
    }

    fun hasOtpContext(text: String): Boolean = otpContext.containsMatchIn(text)

    /**
     * Extract a verification code using context. Numeric 4–8 digit codes (and 3-3 hyphenated codes) work with
     * ordinary code wording. Alphanumeric codes require strong verification wording and must not be part of a
     * promo/coupon phrase, URL, or email address — so "Use code SAVE50" is never mistaken for an OTP.
     */
    fun extractOtp(title: String, body: String): String? {
        extractOtpDigits(title, body)?.let { return it }
        val combined = "$title\n$body"
        if (!strongOtpContext.containsMatchIn(combined)) return null
        val cleaned = urlOrEmail.replace(combined, " ")
        return Regex("[A-Za-z0-9]+").findAll(cleaned)
            .map { it.value }
            .firstOrNull { candidate ->
                candidate.length in 4..8 &&
                    candidate.any { it.isDigit() } && candidate.any { it.isLetter() } &&
                    !candidate.equals("https", true) && !candidate.equals("password", true)
            }
            ?.uppercase(Locale.ROOT)
    }

    fun extract(snapshot: NotificationSnapshot): FloatArray = extract(
        title = snapshot.title,
        body = snapshot.body,
        category = snapshot.categoryDeclared,
        groupChat = snapshot.isGroupChat,
    )

    fun extract(title: String, body: String, category: String, groupChat: Boolean): FloatArray {
        val feat = FloatArray(FEATURE_COUNT)
        val combined = "$title $body"
        val lower = combined.lowercase(Locale.ROOT)
        val tokens = tokenRegex.findAll(lower).map { it.value }.toList()
        val counts = FloatArray(TEXT_BUCKETS)
        for (t in tokens) {
            counts[bucket(t)] += 1f
            // 5-character stem feature (mirrors the trainer) so unseen inflections still share signal.
            if (t.length >= 6) counts[bucket(t.substring(0, 5))] += 0.5f
        }
        for (i in 0 until TEXT_BUCKETS) {
            feat[i] = minOf(counts[i], 3f) * 0.66f
        }

        val cat = category.lowercase(Locale.ROOT).removePrefix("android.category.")
        var upper = 0
        var cased = 0
        for (c in combined) {
            if (c in 'A'..'Z') {
                upper++
                cased++
            } else if (c in 'a'..'z') {
                cased++
            }
        }
        val words = combined.trim().split(Regex("\\s+")).count { it.isNotEmpty() }

        feat[160] = if (groupChat) 1f else 0f
        feat[161] = if (colonSender.containsMatchIn(body)) 1f else 0f
        feat[162] = if (extractOtpDigits(title, body) != null) 1f else 0f
        feat[163] = if (urlRegex.containsMatchIn(combined)) 1f else 0f
        feat[164] = if (moneyRegex.containsMatchIn(combined)) 1f else 0f
        feat[165] = minOf(body.count { it == '!' }, 3) / 3f
        feat[166] = if (body.contains('?')) 1f else 0f
        feat[167] = if (cased >= 3) upper.toFloat() / cased else 0f
        feat[168] = minOf(body.length / 200f, 1f)
        feat[169] = minOf(words / 30f, 1f)
        feat[170] = if (cat in commCats) 1f else 0f
        feat[171] = if (cat in promoCats) 1f else 0f
        feat[172] = if (cat in eventCats) 1f else 0f
        feat[173] = if (cat in systemCats) 1f else 0f
        feat[174] = if (cat in callCats || callWords.containsMatchIn(combined)) 1f else 0f
        feat[175] = if (body.contains('@')) 1f else 0f
        // 176: conversational function-word density, helping unseen short chat lines read as human.
        feat[176] = minOf(1f, tokens.count { it in humanCues } / 4f)
        return feat
    }
}
