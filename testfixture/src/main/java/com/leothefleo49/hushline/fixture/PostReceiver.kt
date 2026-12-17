package com.leothefleo49.hushline.fixture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Bundle

/** Test-only notification generator with real channels, styles, categories, and content intents. */
class PostReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannels(context, nm)
        val preset = intent.getStringExtra("preset") ?: "custom"
        val id = intent.getIntExtra("id", (preset.hashCode() and 0xFFFF) + 1000)
        val tag = intent.getStringExtra("tag") ?: "fix_$preset"
        val action = intent.getStringExtra("action")
        if (action == "clear") {
            nm.cancelAll()
            return
        }
        val contentIntent = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val replyAction = replyAction(context, id)
        val n: Notification = when (preset) {
            "urgent_chat" -> {
                val me = Person.Builder().setName("Me").build()
                val mom = Person.Builder().setName("Mom").build()
                val dad = Person.Builder().setName("Dad").build()
                val style = Notification.MessagingStyle(me)
                    .setConversationTitle("Family")
                    .setGroupConversation(true)
                    .addMessage("Can you call me right now? Emergency!", System.currentTimeMillis() - 60_000, mom)
                    .addMessage("We are worried, please pick up.", System.currentTimeMillis() - 20_000, dad)
                Notification.Builder(context, CHAT_HIGH)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setStyle(style)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setContentIntent(contentIntent)
                    .addAction(replyAction)
                    .setAutoCancel(true)
                    .build()
            }
            "direct_chat" -> {
                val me = Person.Builder().setName("Me").build()
                val sarah = Person.Builder().setName("Sarah").build()
                val style = Notification.MessagingStyle(me)
                    .setConversationTitle(null)
                    .setGroupConversation(false)
                    .addMessage("Hey! How are you doing?", System.currentTimeMillis(), sarah)
                Notification.Builder(context, CHAT_HIGH)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setStyle(style)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setContentIntent(contentIntent)
                    .addAction(replyAction)
                    .setAutoCancel(true)
                    .build()
            }
            "group_chatter" -> {
                val me = Person.Builder().setName("Me").build()
                val ben = Person.Builder().setName("Ben").build()
                val lily = Person.Builder().setName("Lily").build()
                val style = Notification.MessagingStyle(me)
                    .setConversationTitle("Hiking crew")
                    .setGroupConversation(true)
                    .addMessage("Anyone bringing snacks for Saturday?", System.currentTimeMillis() - 30_000, ben)
                    .addMessage("I'll bring chips and salsa.", System.currentTimeMillis(), lily)
                Notification.Builder(context, CHAT_HIGH)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setStyle(style)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setContentIntent(contentIntent)
                    .addAction(replyAction)
                    .setAutoCancel(true)
                    .build()
            }
            "silent_chat" -> {
                val me = Person.Builder().setName("Me").build()
                val sarah = Person.Builder().setName("Sarah").build()
                val style = Notification.MessagingStyle(me)
                    .addMessage("Just checking in, no rush.", System.currentTimeMillis(), sarah)
                Notification.Builder(context, CHAT_LOW)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setStyle(style)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setContentIntent(contentIntent)
                    .addAction(replyAction)
                    .setAutoCancel(true)
                    .build()
            }
            "work_mention" -> {
                val me = Person.Builder().setName("Me").build()
                val elena = Person.Builder().setName("Elena").build()
                val style = Notification.MessagingStyle(me)
                    .setConversationTitle("Work chat")
                    .setGroupConversation(true)
                    .addMessage("@you can you jump on the incident bridge? Production is down.", System.currentTimeMillis(), elena)
                Notification.Builder(context, CHAT_HIGH)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setStyle(style)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setContentIntent(contentIntent)
                    .addAction(replyAction)
                    .setAutoCancel(true)
                    .build()
            }
            "promo_high" -> Notification.Builder(context, PROMO_HIGH)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("MEGA SALE")
                .setContentText("FLASH SALE: 50% off everything today only! Shop now before it is gone.")
                .setStyle(Notification.BigTextStyle().bigText("FLASH SALE: 50% off everything today only! Shop now before it is gone. Use code SAVE50."))
                .setCategory(Notification.CATEGORY_PROMO)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            "promo_default" -> Notification.Builder(context, PROMO_DEFAULT)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Weekend deals")
                .setContentText("Up to 40% off clearance styles this weekend only. Shop now.")
                .setCategory(Notification.CATEGORY_PROMO)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            "otp" -> Notification.Builder(context, OTP_HIGH)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("Hushline Bank")
                .setContentText("482913 is your verification code. Do not share it with anyone.")
                .setStyle(Notification.BigTextStyle().bigText("482913 is your verification code. Do not share it with anyone. It expires in 10 minutes."))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            "delivery" -> Notification.Builder(context, UPDATES_LOW)
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle("Amazon")
                .setContentText("Your package is out for delivery and will arrive today between 2 and 4 PM.")
                .setCategory(Notification.CATEGORY_STATUS)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            "news" -> Notification.Builder(context, NEWS_DEFAULT)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("Daily Briefing")
                .setContentText("5 things to know this morning: markets rally, storm warnings, and more.")
                .setCategory(Notification.CATEGORY_RECOMMENDATION)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            "calendar" -> Notification.Builder(context, CALENDAR_HIGH)
                .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
                .setContentTitle("Standup")
                .setContentText("Starts in 10 minutes · 10:00 – 10:15")
                .setCategory(Notification.CATEGORY_EVENT)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            "bank" -> Notification.Builder(context, BANK_HIGH)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle("Chase")
                .setContentText("A $499.00 purchase was made at Best Buy. Was this you?")
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            "system" -> Notification.Builder(context, SYSTEM_LOW)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("Android System")
                .setContentText("Wi-Fi connected to Home")
                .setCategory(Notification.CATEGORY_STATUS)
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            else -> {
                val ch = when (intent.getStringExtra("channel") ?: "high") {
                    "low" -> CHAT_LOW
                    "default" -> PROMO_DEFAULT
                    else -> CUSTOM_HIGH
                }
                Notification.Builder(context, ch)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(intent.getStringExtra("title") ?: "Custom notification")
                    .setContentText(intent.getStringExtra("text") ?: "Custom text for testing Hushline.")
                    .setStyle(Notification.BigTextStyle().bigText(intent.getStringExtra("text") ?: "Custom text for testing Hushline."))
                    .setContentIntent(contentIntent)
                    .setAutoCancel(true)
                    .build()
            }
        }
        try {
            nm.notify(tag, id, n)
        } catch (_: SecurityException) {
        }
    }

    private fun replyAction(context: Context, id: Int): Notification.Action {
        val replyIntent = Intent(context, ReplyReceiver::class.java).apply {
            action = "com.leothefleo49.hushline.fixture.REPLY"
            putExtra("notif_id", id)
        }
        val pi = PendingIntent.getBroadcast(
            context, 9000 + id, replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val remoteInput = RemoteInput.Builder(ReplyReceiver.KEY_REPLY_TEXT)
            .setLabel("Reply")
            .setAllowFreeFormInput(true)
            .build()
        return Notification.Action.Builder(android.R.drawable.ic_menu_send, "Reply", pi)
            .addRemoteInput(remoteInput)
            .build()
    }

    private fun ensureChannels(context: Context, nm: NotificationManager) {
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        fun high(id: String, name: String) = NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(sound, attrs)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 150, 250)
        }
        fun def(id: String, name: String) = NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(sound, attrs)
            enableVibration(true)
        }
        fun low(id: String, name: String) = NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannels(
            listOf(
                high(CHAT_HIGH, "Chats (alerting)"),
                high(PROMO_HIGH, "Deals (alerting)"),
                def(PROMO_DEFAULT, "Deals"),
                high(OTP_HIGH, "Verification codes"),
                low(UPDATES_LOW, "Delivery updates"),
                def(NEWS_DEFAULT, "News"),
                high(CALENDAR_HIGH, "Calendar"),
                high(BANK_HIGH, "Bank alerts"),
                low(CHAT_LOW, "Quiet chats"),
                low(SYSTEM_LOW, "System"),
                high(CUSTOM_HIGH, "Custom alerting"),
            )
        )
    }

    companion object {
        private const val CHAT_HIGH = "chat_high"
        private const val CHAT_LOW = "chat_low"
        private const val PROMO_HIGH = "promo_high"
        private const val PROMO_DEFAULT = "promo_default"
        private const val OTP_HIGH = "otp_high"
        private const val UPDATES_LOW = "updates_low"
        private const val NEWS_DEFAULT = "news_default"
        private const val CALENDAR_HIGH = "calendar_high"
        private const val BANK_HIGH = "bank_high"
        private const val SYSTEM_LOW = "system_low"
        private const val CUSTOM_HIGH = "custom_high"
    }
}
