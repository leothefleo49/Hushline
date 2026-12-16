package com.leothefleo49.hushline.core

import java.util.Calendar
import java.util.TimeZone

object TestData {
    fun snapshot(
        pkg: String = "com.example.chat",
        appLabel: String = "Example",
        title: String = "Alice",
        text: String = "Hey, how are you?",
        category: String = "",
        group: Boolean = false,
        messaging: Boolean = true,
        ongoing: Boolean = false,
        channelId: String = "general",
        postTime: Long = 1_700_000_000_000L,
        sender: String = "Alice",
        conversationTitle: String? = null,
        hasRemoteInput: Boolean = false,
        isClearable: Boolean = true,
        key: String = "0|$pkg|1|null|1000",
    ): NotificationSnapshot = NotificationSnapshot(
        key = key,
        pkg = pkg,
        appLabel = appLabel,
        notificationId = 1,
        tag = null,
        userId = 0,
        title = title,
        text = text,
        bigText = null,
        subText = null,
        summaryText = null,
        lines = emptyList(),
        conversationTitle = conversationTitle,
        sender = sender,
        senders = if (sender.isBlank()) emptyList() else listOf(sender),
        messages = emptyList(),
        messagingStyle = messaging,
        isGroupChat = group,
        isGroupSummary = false,
        groupKey = null,
        categoryDeclared = category,
        channelId = channelId,
        template = if (messaging) "android.app.Notification\$MessagingStyle" else "",
        isOngoing = ongoing,
        isBubble = false,
        hasRemoteInput = hasRemoteInput,
        hasFullScreenIntent = false,
        flags = 0,
        priority = 0,
        postTime = postTime,
    )

    fun analysis(
        urgent: Float = 0.1f,
        important: Float = 0.5f,
        promo: Float = 0.05f,
        human: Float = 0.8f,
        transactional: Float = 0.05f,
        type: NotificationType = NotificationType.MESSAGE,
        confidence: Float = 0.9f,
        engagement: Float = 0.6f,
    ): NotificationAnalysis = NotificationAnalysis(
        scores = NeuralScores(urgent, important, promo, human, transactional),
        type = type,
        typeConfidence = confidence,
        otpCode = if (type == NotificationType.OTP) "482913" else null,
        engagement = engagement,
        inferenceNanos = 50_000L,
    )

    fun context(
        now: Long = 1_700_000_000_000L,
        screenOn: Boolean = true,
        charging: Boolean = false,
        headphones: Boolean = false,
        network: NetworkCondition = NetworkCondition.WIFI,
    ): DeviceContext = DeviceContext(now, screenOn, charging, headphones, network)

    fun timestamp(year: Int, month: Int, day: Int, hour: Int, minute: Int, tz: TimeZone = TimeZone.getDefault()): Long =
        Calendar.getInstance(tz).apply {
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
}
