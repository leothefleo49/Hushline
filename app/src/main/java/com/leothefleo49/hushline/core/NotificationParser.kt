package com.leothefleo49.hushline.core

import android.app.Notification
import android.app.NotificationChannel
import android.os.Build
import android.service.notification.StatusBarNotification

/**
 * Extracts a compact, JSON-friendly snapshot from a StatusBarNotification, including
 * MessagingStyle messages, group-chat signals, sender names and channel metadata.
 */
object NotificationParser {

    @Suppress("DEPRECATION")
    fun parse(sbn: StatusBarNotification, appLabel: String): NotificationSnapshot {
        val n = sbn.notification
        val extras = n.extras ?: android.os.Bundle.EMPTY
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        val category = n.category.orEmpty()
        val pkg = sbn.packageName

        val title = firstNonBlank(
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString(),
        )
        var text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } } ?: emptyList()

        val messages = mutableListOf<ChatMessage>()
        val rawMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (rawMessages != null) {
            runCatching {
                val parsed = Notification.MessagingStyle.Message.getMessagesFromBundleArray(rawMessages)
                parsed?.forEach { m ->
                    val senderName = m.senderPerson?.name?.toString()
                        ?: m.sender?.toString()
                        ?: ""
                    val body = m.text?.toString().orEmpty()
                    if (body.isNotBlank() || senderName.isNotBlank()) {
                        messages += ChatMessage(senderName, body, m.timestamp)
                    }
                }
            }
        }
        val messagingStyle = template.contains("MessagingStyle") || messages.isNotEmpty()
        if (messages.size > 1) {
            // MessagingStyle keeps a short stack of current messages; EXTRA_TEXT is only the latest one on many apps.
            // Use the stack (max 5) so rules, search, and the neural model understand the whole burst.
            text = messages.takeLast(5).joinToString("\n") { m ->
                if (m.sender.isNotBlank() && !m.text.startsWith("${m.sender}:")) "${m.sender}: ${m.text}" else m.text
            }
        } else if (text.isBlank() && messages.isNotEmpty()) {
            text = messages.last().let { m -> if (m.sender.isNotBlank()) "${m.sender}: ${m.text}" else m.text }
        }

        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?.takeIf { it.isNotBlank() }
        val explicitGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val senders = messages.map { it.sender }.filter { it.isNotBlank() }.distinct()
        val lastSender = messages.lastOrNull { it.sender.isNotBlank() }?.sender.orEmpty()
        val isGroup = NotificationClassifier.detectGroupChat(
            messagingStyle = messagingStyle,
            explicitGroupConversation = explicitGroup,
            distinctSenders = senders.size,
            body = bigText?.takeIf { it.isNotBlank() } ?: text,
            pkg = pkg,
            categoryDeclared = category,
        )
        val sender = when {
            messagingStyle && isGroup -> lastSender
            messagingStyle -> lastSender.ifBlank { title }
            else -> ""
        }
        val flags = n.flags
        val isGroupSummary = flags and Notification.FLAG_GROUP_SUMMARY != 0
        val isOngoing = flags and Notification.FLAG_ONGOING_EVENT != 0 ||
            flags and Notification.FLAG_FOREGROUND_SERVICE != 0
        val hasRemoteInput = n.actions?.any { action -> action.remoteInputs?.isNotEmpty() == true } == true

        return NotificationSnapshot(
            key = sbn.key,
            pkg = pkg,
            appLabel = appLabel,
            notificationId = sbn.id,
            tag = sbn.tag,
            userId = sbn.userId,
            title = title,
            text = text,
            bigText = bigText,
            subText = subText,
            summaryText = summaryText,
            lines = lines,
            conversationTitle = conversationTitle,
            sender = sender,
            senders = senders,
            messages = messages,
            messagingStyle = messagingStyle,
            isGroupChat = isGroup,
            isGroupSummary = isGroupSummary,
            groupKey = sbn.groupKey,
            categoryDeclared = category,
            channelId = n.channelId.orEmpty(),
            template = template,
            isOngoing = isOngoing,
            isBubble = flags and Notification.FLAG_BUBBLE != 0,
            hasRemoteInput = hasRemoteInput,
            hasFullScreenIntent = n.fullScreenIntent != null,
            flags = flags,
            priority = n.priority,
            postTime = sbn.postTime,
        )
    }

    @Suppress("DEPRECATION")
    fun alertProfile(n: Notification, channel: NotificationChannel?): AlertProfile {
        val fullScreen = n.fullScreenIntent != null
        if (channel != null) {
            val importance = channel.importance
            val alerting = importance >= NotificationManagerImportance.DEFAULT
            val sound = alerting && channel.sound != null
            val vibration = alerting && channel.shouldVibrate()
            val popup = importance >= NotificationManagerImportance.HIGH
            return AlertProfile(
                channelId = channel.id,
                channelName = channel.name?.toString().orEmpty(),
                channelImportance = importance,
                sound = sound,
                vibration = vibration,
                popup = popup,
                fullScreen = fullScreen,
            )
        }
        // Fallback when channel lookup fails or the channel was just removed.
        val defaults = n.defaults
        val sound = n.sound != null || (defaults and Notification.DEFAULT_SOUND) != 0
        val vibration = n.vibrate != null || (defaults and Notification.DEFAULT_VIBRATE) != 0
        val popup = n.priority >= Notification.PRIORITY_HIGH || fullScreen
        return AlertProfile(
            channelId = n.channelId.orEmpty(),
            channelName = "",
            channelImportance = -1,
            sound = sound,
            vibration = vibration,
            popup = popup,
            fullScreen = fullScreen,
        )
    }

    fun alertProfile(n: Notification, channels: List<NotificationChannel>?): AlertProfile {
        val channel = channels?.firstOrNull { it.id == n.channelId }
        return alertProfile(n, channel)
    }

    private fun firstNonBlank(vararg values: String?): String =
        values.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
}

/** Numeric copies of NotificationManager importance constants (kept local to avoid API-level noise). */
object NotificationManagerImportance {
    const val NONE = 0
    const val MIN = 1
    const val LOW = 2
    const val DEFAULT = 3
    const val HIGH = 4
}
