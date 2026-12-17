package com.leothefleo49.hushline.core

data class RuleTemplate(
    val title: String,
    val description: String,
    val rule: Rule,
)

/**
 * Ready-to-edit starting points. Templates always require at least one condition and are never enabled
 * until the user reviews and saves them.
 */
object RuleTemplates {
    val all: List<RuleTemplate> = listOf(
        RuleTemplate(
            title = "Dismiss promos & marketing",
            description = "Uses the neural promo score (≥ 65%) so it catches marketing even when an app doesn't declare itself as a promo. Urgent messages still get through.",
            rule = Rule(
                name = "Dismiss promos & marketing",
                conditions = ConditionSet(minPromo = 0.65f, maxPromo = null),
                action = RuleAction(type = ActionType.DISMISS, urgentBreakthrough = true),
            ),
        ),
        RuleTemplate(
            title = "Group chat cooldown",
            description = "Let the first message in each group alert, then suppress repeats for 15 minutes. Urgent mentions and emergencies break through.",
            rule = Rule(
                name = "Group chat cooldown",
                conditions = ConditionSet(groupChat = Tri.YES),
                action = RuleAction(type = ActionType.COOLDOWN, minutes = 15, mirror = false, urgentBreakthrough = true),
            ),
        ),
        RuleTemplate(
            title = "Silence group chatter, keep urgency",
            description = "Group chats become silent cards in the shade. Anything urgent (mentions, emergencies, calls) still alerts.",
            rule = Rule(
                name = "Quiet group chats unless urgent",
                conditions = ConditionSet(groupChat = Tri.YES),
                action = RuleAction(type = ActionType.MUTE, urgentBreakthrough = true),
            ),
        ),
        RuleTemplate(
            title = "Overnight digest for social & news",
            description = "Hold social, news, and promo notifications between 22:00 and 07:00, then deliver one digest in the morning.",
            rule = Rule(
                name = "Overnight digest",
                conditions = ConditionSet(
                    types = setOf(NotificationType.SOCIAL, NotificationType.NEWS, NotificationType.PROMO),
                    time = TimeCondition(startMinute = 22 * 60, endMinute = 7 * 60, daysMask = 0x7F),
                ),
                action = RuleAction(type = ActionType.DIGEST, minutes = 0, urgentBreakthrough = true),
            ),
        ),
        RuleTemplate(
            title = "Work-hours digest",
            description = "Weekdays 09:00–17:00: batch social, news, and promo alerts into one digest released when the work window ends.",
            rule = Rule(
                name = "Work-hours digest",
                conditions = ConditionSet(
                    types = setOf(NotificationType.SOCIAL, NotificationType.NEWS, NotificationType.PROMO),
                    time = TimeCondition(startMinute = 9 * 60, endMinute = 17 * 60, daysMask = 0x1F),
                ),
                action = RuleAction(type = ActionType.DIGEST, minutes = 0, urgentBreakthrough = true),
            ),
        ),
        RuleTemplate(
            title = "OTP quick cards",
            description = "Pull verification codes into a silent Hushline card with one-tap copy. The original stays untouched. Android 15+ may hide OTP text from all third-party listeners; Hushline labels those \"Hidden by Android\" instead of guessing.",
            rule = Rule(
                name = "OTP quick cards",
                conditions = ConditionSet(types = setOf(NotificationType.OTP)),
                action = RuleAction(type = ActionType.EXTRACT_OTP),
            ),
        ),
        RuleTemplate(
            title = "Remind me for urgent words",
            description = "When a notification contains urgent, emergency, or ASAP, play a high-priority alert and repeat every 5 minutes until you open or dismiss it.",
            rule = Rule(
                name = "Remind me for urgent words",
                conditions = ConditionSet(includeKeywords = listOf("urgent", "emergency", "asap"), keywordMode = KeywordMode.ANY),
                action = RuleAction(type = ActionType.REMIND, minutes = 5, alertSound = "alarm"),
            ),
        ),
        RuleTemplate(
            title = "Snooze emails for an hour",
            description = "Hold incoming email notifications for 60 minutes using Android's native snooze, then let them return naturally.",
            rule = Rule(
                name = "Snooze emails for an hour",
                conditions = ConditionSet(types = setOf(NotificationType.EMAIL)),
                action = RuleAction(type = ActionType.SNOOZE, minutes = 60),
            ),
        ),
        RuleTemplate(
            title = "Overnight digest while charging",
            description = "Between 23:00 and 06:00, batch messages, email, social, news, and promos while the phone is charging. Urgent items never wait.",
            rule = Rule(
                name = "Overnight digest while charging",
                conditions = ConditionSet(
                    types = setOf(
                        NotificationType.MESSAGE, NotificationType.GROUP_CHAT, NotificationType.EMAIL,
                        NotificationType.SOCIAL, NotificationType.NEWS, NotificationType.PROMO
                    ),
                    time = TimeCondition(startMinute = 23 * 60, endMinute = 6 * 60, daysMask = 0x7F),
                    device = DeviceCondition(charging = Tri.YES),
                ),
                action = RuleAction(type = ActionType.DIGEST, minutes = 0, urgentBreakthrough = true),
            ),
        ),
        RuleTemplate(
            title = "Redact sensitive notifications on lock screen substitute",
            description = "For banking and security channels, hide the content in a tap-to-open Hushline card. Keywords are checked anywhere in the notification.",
            rule = Rule(
                name = "Redact banking & security text",
                conditions = ConditionSet(includeKeywords = listOf("balance", "OTP", "verification code", "transaction", "password", "account"), keywordMode = KeywordMode.ANY),
                action = RuleAction(type = ActionType.REDACT, redactTitle = false),
            ),
        ),
        RuleTemplate(
            title = "Driving auto-reply",
            description = "When headphones or car audio are connected, send a quick reply through the notification's own direct-reply action for 1:1 messages. Group chats are skipped. Edit the reply text in the rule editor.",
            rule = Rule(
                name = "Driving auto-reply",
                conditions = ConditionSet(
                    types = setOf(NotificationType.MESSAGE),
                    groupChat = Tri.NO,
                    device = DeviceCondition(headphones = Tri.YES),
                ),
                action = RuleAction(type = ActionType.AUTO_REPLY, replyText = "I'm driving right now — I'll get back to you soon."),
            ),
        ),
        RuleTemplate(
            title = "Live summary group for promos, news & social",
            description = "Moves matching notifications into one silent, live grouped card showing how many and which types arrived. Tap the card to open them in Hushline. Great with a type/promo filter or your own custom conditions.",
            rule = Rule(
                name = "Live summary: promos, news & social",
                conditions = ConditionSet(types = setOf(NotificationType.PROMO, NotificationType.NEWS, NotificationType.SOCIAL)),
                action = RuleAction(type = ActionType.LIVE_SUMMARY, summaryKeepOriginals = false, urgentBreakthrough = true),
            ),
        ),
        RuleTemplate(
            title = "Important-only live overview",
            description = "Leaves originals in your shade and keeps a live overview notification with counts and type breakdown for important notifications (neural importance ≥ 65%). Tap it to open the filtered list in Hushline, then Clear when done.",
            rule = Rule(
                name = "Important-only live overview",
                conditions = ConditionSet(minImportance = 0.65f),
                action = RuleAction(type = ActionType.LIVE_SUMMARY, summaryKeepOriginals = true),
            ),
        ),
        RuleTemplate(
            title = "Quiet on work Wi-Fi",
            description = "When connected to your work Wi-Fi, mute social, news, and promo notifications into silent copies. Change the Wi-Fi name from “Work” to your actual network name in the rule editor; location permission is needed to read the SSID.",
            rule = Rule(
                name = "Quiet on work Wi-Fi",
                conditions = ConditionSet(
                    types = setOf(NotificationType.SOCIAL, NotificationType.NEWS, NotificationType.PROMO),
                    device = DeviceCondition(wifiSsid = "Work"),
                ),
                action = RuleAction(type = ActionType.MUTE, urgentBreakthrough = true),
            ),
        ),
    )
}
