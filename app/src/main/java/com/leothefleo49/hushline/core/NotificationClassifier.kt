package com.leothefleo49.hushline.core

import java.util.Locale

/**
 * Hybrid notification understanding: declared metadata first, then domain heuristics,
 * then the tiny neural network's semantic scores as a fallback. Also detects group chats
 * using MessagingStyle metadata plus conservative sender-prefix heuristics.
 */
object NotificationClassifier {

    private val chatPackages = listOf(
        "com.whatsapp", "org.telegram.messenger", "org.thoughtcrime.securesms",
        "com.facebook.orca", "com.facebook.messenger", "com.discord", "com.slack",
        "com.microsoft.teams", "com.google.android.apps.messaging", "com.samsung.android.messaging",
        "com.android.mms", "com.viber.voip", "jp.naver.line.android", "com.kakao.talk",
        "com.tencent.mm", "com.google.android.apps.dynamite", "com.linkedin.android.messaging",
        "com.google.android.apps.messaging.debug"
    )
    private val emailPackages = listOf(
        "com.google.android.gm", "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail",
        "ch.protonmail.android", "me.proton.android.mail", "com.readdle.android.spark", "com.boxer.email",
        "com.samsung.android.email.provider", "com.android.email", "org.k9.mail", "com.fsck.k9"
    )
    private val systemPackages = listOf(
        "android", "com.android.systemui", "com.android.settings", "com.google.android.gms",
        "com.android.vending", "com.google.android.gms.persistent", "com.android.bluetooth",
        "com.android.providers.downloads", "com.android.documentsui", "com.android.deskclock"
    )
    private val healthPackages = listOf(
        "com.fitbit.fitbit", "com.google.android.apps.fitness", "com.samsung.android.app.shealth",
        "com.whoop.android", "com.myfitnesspal.android", "com.garmin.android.apps.connectmobile",
        "com.google.android.apps.healthdata", "com.apple.android.health"
    )
    private val navPackages = listOf(
        "com.google.android.apps.maps", "com.waze", "com.here.app.maps", "com.mapbox.navigation"
    )
    private val alarmPackages = listOf(
        "com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage",
        "com.coloros.alarmclock", "com.oneplus.deskclock"
    )

    private val colonSender = Regex("^[^:\\n]{1,32}:\\s+\\S")
    private val missedCall = Regex("(?i)missed call")
    private val alarmText = Regex("(?i)^\\s*alarm\\b|timer finished|timer expired|alarm is ringing")
    private val socialEngage = Regex(
        "(?i)\\b(liked|reacted to|commented on|replied to|shared|mentioned|tagged|followed|added you|" +
            "friend request|friend suggestion|people you may know|new match|viewed your|viewing your|" +
            "profile views|search appearances|suggested for you)\\b"
    )
    private val delivery = Regex(
        "(?i)\\b(out for delivery|has been delivered|was delivered|delivered|arriving today|arriving tomorrow|" +
            "arriving now|on its way|on the way|stops away|heading to you|heading your way|shipment|" +
            "shipped|dispatched|package|parcel|courier|dasher|delivery driver|your driver|your rider|" +
            "rider is|tracking number|local sorting center|shopper is|delivery is nearby|nearby)\\b"
    )
    private val travel = Regex(
        "(?i)\\b(flight|boarding pass|boarding|gate change|departure gate|terminal \\d|airline|airport|hotel|" +
            "check-in|check in|itinerary|trip|train|reservation at|your stay|vacation rental|car rental|" +
            "baggage|layover)\\b"
    )
    private val security = Regex(
        "(?i)\\b(password|passcode changed|sign-in|sign in|signed in|login|log in|log-in|unrecognized device|" +
            "unrecognised device|new device|suspicious|security alert|two-factor|2-step|verification needed|" +
            "account locked|unusual activity|unauthorized|new payee|passkey|recovery email)\\b"
    )
    private val health = Regex(
        "(?i)\\b(lab results|test results|heart rate|workout|steps|stand up|stretch|medication|take your pill|" +
            "appointment with dr|prescription|blood pressure|sleep score|calorie|cycle|period|symptom|" +
            "vaccination|vaccine|dentist|doctor'?s? (office|appointment))\\b"
    )
    private val transaction = Regex(
        "(?i)\\b(order\\s*#|order (confirmed|update|is confirmed|details|summary)|receipt|invoice|payment|" +
            "paid you|you paid|you sent|charged|purchase|transaction|debited|credited|balance|payout|" +
            "refund|subscription|was renewed|direct deposit|bank account|transferred|booking|reservation|" +
            "confirmed for|confirmation code|tickets? (are|is) ready|your table|reservation|booking|" +
            "appointment (is )?confirmed|packed|on your card|ending in \\d{4}|statement is ready)\\b"
    )
    private val news = Regex(
        "(?i)\\b(breaking( news)?|headline|daily briefing|morning briefing|evening roundup|top stories|" +
            "things to know|newsletter|the verge|city herald|tech daily|weather (service|alert)|" +
            "flash flood warning|severe weather|earthquake (alert|detected|warning)|storm warning|" +
            "just uploaded|new video from|premieres?|box office|match report)\\b"
    )
    private val promo = Regex(
        "(?i)(\\b(flash sale|mega sale|clearance|black friday|cyber monday|doorbuster|limited time|" +
            "ends (today|tonight|soon|at midnight)|last chance|shop now|buy now|order now|subscribe now|" +
            "free trial|free shipping|exclusive offer|special (offer|discount|invitation)|deal of the day|" +
            "save (up to|big|\\d+%)|\\d+% off|up to \\d+%|promo code|coupon|discount|best deals|" +
            "just dropped|back in stock|you'?ve won|claim (your|now)|gift card|bonus points|" +
            "pre-approved|redeem now|don'?t miss (out|these)|limited offer|prices slashed|" +
            "new arrivals|members get|exclusive rewards|tailored for you|just for you)\\b)"
    )
    private val navigation = Regex(
        "(?i)\\b(turn (left|right)|keep (left|right)|exit (at|in)|speed camera|speed trap|" +
            "route (updated|recalculated)|arrive at|destination is|merge onto|take the (exit|ramp)|" +
            "hazard ahead|police reported|in \\d+ (feet|meters|miles|km))\\b"
    )
    private val download = Regex("(?i)\\b(download(ing|ed)?|upload(ing|ed)?|export(ed)?|file (saved|received)|saving file)\\b")
    private val reminder = Regex("(?i)\\b(reminder|don'?t forget|remember to|due (today|tomorrow|soon)|deadline|is due)\\b")
    private val calendar = Regex("(?i)\\b(starts in \\d+|starts at|starts (now|soon)|is starting|happening now|join the (video )?call|meeting|standup|stand-up|sync starts)\\b")

    fun normalizeCategory(raw: String): String {
        val c = raw.lowercase(Locale.ROOT).removePrefix("android.category.")
        return if (c == "message") "msg" else c
    }

    fun isChatPackage(pkg: String): Boolean = chatPackages.any { pkg.equals(it, true) || pkg.startsWith("$it.") }
    fun isEmailPackage(pkg: String): Boolean = emailPackages.any { pkg.equals(it, true) || pkg.startsWith("$it.") }
    private fun inList(pkg: String, list: List<String>) = list.any { pkg.equals(it, true) || pkg.startsWith("$it.") }

    /**
     * Group-chat decision. Relies on MessagingStyle's explicit group flag, multiple distinct senders,
     * or a "Sender: message" prefix inside a chat context.
     */
    fun detectGroupChat(
        messagingStyle: Boolean,
        explicitGroupConversation: Boolean,
        distinctSenders: Int,
        body: String,
        pkg: String,
        categoryDeclared: String,
    ): Boolean {
        if (explicitGroupConversation) return true
        if (messagingStyle && distinctSenders >= 2) return true
        val cat = normalizeCategory(categoryDeclared)
        val chatContext = messagingStyle || isChatPackage(pkg) || cat == "msg"
        return chatContext && colonSender.containsMatchIn(body)
    }

    /** Android 15+ replaces notification content with this message for untrusted listeners (mostly OTP codes). */
    fun isRedactedBySystem(snapshot: NotificationSnapshot): Boolean {
        val body = snapshot.body.trim()
        if (body.isEmpty()) return false
        return body.equals("Sensitive notification content hidden", ignoreCase = true) ||
            body.contains("Sensitive notification content hidden", ignoreCase = true) ||
            (body.equals("Notification content hidden", ignoreCase = true) && snapshot.title.equals(snapshot.appLabel, ignoreCase = true))
    }

    fun infer(snapshot: NotificationSnapshot, scores: NeuralScores, otpCode: String?): Pair<NotificationType, Float> {
        val pkg = snapshot.pkg
        val cat = normalizeCategory(snapshot.categoryDeclared)
        val lowerPkg = pkg.lowercase(Locale.ROOT)
        val text = (snapshot.title + "\n" + snapshot.body).lowercase(Locale.ROOT)
        val template = snapshot.template
        val hasRemoteInput = snapshot.hasRemoteInput

        fun ok(type: NotificationType, confidence: Float) = type to confidence

        // 0. Android 15+ redacts sensitive content before it reaches third-party listeners.
        if (isRedactedBySystem(snapshot)) return ok(NotificationType.SENSITIVE, 0.99f)

        // 1. Hard metadata and high-precision patterns.
        if (cat == "missed_call" || missedCall.containsMatchIn(snapshot.body)) return ok(NotificationType.MISSED_CALL, 0.92f)
        if (cat == "call" || template.contains("CallStyle")) return ok(NotificationType.CALL, 0.96f)
        if (otpCode != null) return ok(NotificationType.OTP, 0.95f)
        if (cat == "alarm" || inList(lowerPkg, alarmPackages) && (alarmText.containsMatchIn(text) || cat == "alarm")) {
            return ok(NotificationType.ALARM, 0.92f)
        }
        if (alarmText.containsMatchIn(text)) return ok(NotificationType.ALARM, 0.82f)

        // Declared promo is a very strong signal, except when the classifier is overwhelmingly sure it is human/transactional.
        if (cat == "promo" && scores.human < 0.55f) return ok(NotificationType.PROMO, 0.94f)
        if (scores.promo >= 0.74f && scores.transactional < 0.55f && scores.human < 0.4f &&
            !snapshot.messagingStyle && cat != "event" && cat != "alarm"
        ) {
            return ok(NotificationType.PROMO, 0.86f)
        }

        // 2. MessagingStyle is authoritative for human conversations.
        if (snapshot.messagingStyle) {
            if (scores.promo >= 0.70f && scores.human < 0.5f && !snapshot.isGroupChat) return ok(NotificationType.PROMO, 0.76f)
            return ok(if (snapshot.isGroupChat) NotificationType.GROUP_CHAT else NotificationType.MESSAGE, 0.95f)
        }

        // 3. Domain heuristics in deliberate precedence order.
        if (socialEngage.containsMatchIn(text)) return ok(NotificationType.SOCIAL, 0.85f)
        if (cat == "event" || calendar.containsMatchIn(text) && (cat == "event" || cat == "reminder")) {
            return ok(NotificationType.CALENDAR, 0.91f)
        }
        if (cat == "reminder" || reminder.containsMatchIn(text)) return ok(NotificationType.REMINDER, 0.85f)
        if (delivery.containsMatchIn(text) && scores.promo < 0.65f) return ok(NotificationType.DELIVERY, 0.83f)
        if (travel.containsMatchIn(text)) return ok(NotificationType.TRAVEL, 0.82f)
        if (security.containsMatchIn(text)) return ok(NotificationType.SECURITY, 0.86f)
        if (health.containsMatchIn(text) || inList(lowerPkg, healthPackages)) return ok(NotificationType.HEALTH, 0.8f)
        if (transaction.containsMatchIn(text)) return ok(NotificationType.TRANSACTION, 0.82f)
        if (news.containsMatchIn(text)) return ok(NotificationType.NEWS, 0.8f)
        if (promo.containsMatchIn(text) && (scores.promo >= 0.3f || cat == "promo")) {
            return ok(NotificationType.PROMO, 0.82f)
        }
        if (cat == "navigation" || (inList(lowerPkg, navPackages) && navigation.containsMatchIn(text))) {
            return ok(NotificationType.NAVIGATION, 0.88f)
        }
        if (template.contains("MediaStyle") || lowerPkg.contains("spotify") || lowerPkg.contains("music")) {
            return ok(NotificationType.MEDIA, 0.86f)
        }
        if (download.containsMatchIn(text)) return ok(NotificationType.DOWNLOAD, 0.85f)
        if (cat == "email" || isEmailPackage(lowerPkg)) return ok(NotificationType.EMAIL, 0.9f)
        if (cat == "msg") {
            if (scores.promo >= 0.7f && scores.human < 0.4f) return ok(NotificationType.PROMO, 0.78f)
            return ok(if (snapshot.isGroupChat) NotificationType.GROUP_CHAT else NotificationType.MESSAGE, 0.88f)
        }
        if (isChatPackage(lowerPkg)) {
            return when {
                scores.promo >= 0.7f && scores.human < 0.4f -> ok(NotificationType.PROMO, 0.76f)
                scores.transactional >= 0.72f && scores.human < 0.35f -> ok(NotificationType.TRANSACTION, 0.72f)
                else -> ok(if (snapshot.isGroupChat) NotificationType.GROUP_CHAT else NotificationType.MESSAGE, 0.86f)
            }
        }
        if (cat in setOf("progress", "status", "service", "system", "error") || inList(lowerPkg, systemPackages)) {
            return ok(NotificationType.SYSTEM, 0.85f)
        }
        if (hasRemoteInput && scores.human >= 0.45f) {
            return ok(if (snapshot.isGroupChat) NotificationType.GROUP_CHAT else NotificationType.MESSAGE, 0.76f)
        }
        if (cat == "social" && socialEngage.containsMatchIn(text)) return ok(NotificationType.SOCIAL, 0.8f)

        // 4. Neural fallback.
        return when {
            scores.human >= 0.55f -> ok(if (snapshot.isGroupChat) NotificationType.GROUP_CHAT else NotificationType.MESSAGE, 0.62f)
            scores.transactional >= 0.55f -> ok(NotificationType.TRANSACTION, 0.58f)
            scores.promo >= 0.55f -> ok(NotificationType.PROMO, 0.6f)
            scores.human >= 0.4f && scores.urgent >= 0.4f -> ok(NotificationType.MESSAGE, 0.5f)
            else -> ok(NotificationType.OTHER, 0.45f)
        }
    }

    fun catIsMessage(categoryDeclared: String): Boolean = normalizeCategory(categoryDeclared) == "msg"
}
