package com.leothefleo49.hushline.core

/**
 * Pure formatting for the LIVE_SUMMARY action's grouped notification. Kept free of Android types so
 * counts/breakdown/line formatting are covered by JVM tests.
 */
object LiveSummaryFormat {
    const val MAX_ITEMS_IN_CARD = 10

    /** Counts by inferred type, highest count first, then enum order for stable output. */
    fun breakdown(events: List<LogEvent>): List<Pair<NotificationType, Int>> {
        val counts = LinkedHashMap<NotificationType, Int>()
        for (e in events) {
            val t = NotificationType.fromName(e.typeInferred)
            counts[t] = (counts[t] ?: 0) + 1
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<NotificationType, Int>> { it.value }.thenBy { it.key.ordinal })
            .map { it.key to it.value }
    }

    fun shortBreakdown(events: List<LogEvent>, maxTypes: Int = 3): String {
        val all = breakdown(events)
        if (all.isEmpty()) return "No notifications"
        val head = all.take(maxTypes).joinToString(" \u00B7 ") { "${it.second}\u00D7 ${it.first.label}" }
        return if (all.size > maxTypes) "$head +${all.size - maxTypes} more type${if (all.size - maxTypes == 1) "" else "s"}" else head
    }

    fun fullBreakdown(events: List<LogEvent>): String =
        breakdown(events).joinToString(" \u00B7 ") { "${it.second} \u00D7 ${it.first.label}" }.ifEmpty { "No notifications" }

    fun title(count: Int): String = "Hushline summary \u00B7 $count notification${if (count == 1) "" else "s"}"

    /** Expanded card body: type breakdown + newest items with arrival time, app, title and preview. */
    fun lines(events: List<LogEvent>, maxItems: Int = MAX_ITEMS_IN_CARD): String {
        val newest = events.takeLast(maxItems).reversed()
        return buildString {
            append(fullBreakdown(events))
            if (newest.isNotEmpty()) {
                append("\n\n")
                append(newest.joinToString("\n") { e ->
                    val at = if (e.postedAt > 0) e.postedAt else e.loggedAt
                    val whenLabel = if (at > 0) Format.clock(at) else "--:--"
                    val title = e.title.replace('\n', ' ').take(60).ifBlank { e.appLabel }
                    val body = e.displayBody.replace('\n', ' ').take(80)
                    val app = e.appLabel.ifBlank { e.pkg }
                    "\u2022 $whenLabel \u00B7 $app: $title" + if (body.isNotBlank()) " \u2014 $body" else ""
                })
                if (events.size > newest.size) append("\n+ ${events.size - newest.size} older in Hushline")
            }
        }
    }
}
