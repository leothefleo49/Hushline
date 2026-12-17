package com.leothefleo49.hushline.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class ExporterTest {

    private fun sampleEvent(id: Long = 7L, decision: String = Decisions.MUTED, outcome: String = Outcomes.CONFIRMED): LogEvent = LogEvent(
        id = id,
        postedAt = 1_700_000_000_000L,
        loggedAt = 1_700_000_000_050L,
        pkg = "com.whatsapp",
        appLabel = "WhatsApp",
        key = "0|com.whatsapp|42|null|10123",
        notificationId = 42,
        tag = "chat",
        title = "Family, \"urgent\" update",
        text = "Mom: Call me\nIt's important",
        bigText = "Mom: Call me\nIt's important",
        conversationTitle = "Family",
        sender = "Mom",
        senders = "Mom, Dad",
        categoryDeclared = "msg",
        typeInferred = NotificationType.GROUP_CHAT.name,
        typeConfidence = 0.95f,
        isGroupChat = true,
        isOngoing = false,
        isClearable = true,
        channelId = "chat_high",
        channelName = "Chats",
        channelImportance = 4,
        alertSound = true,
        alertVibrate = true,
        alertPopup = true,
        alertFullscreen = false,
        alertRequested = true,
        neuralUrgent = 0.925f,
        neuralImportant = 0.88f,
        neuralPromo = 0.01f,
        neuralHuman = 0.91f,
        neuralTransactional = 0.02f,
        engagementScore = 0.73f,
        decision = decision,
        ruleId = 3L,
        ruleName = "Group cooldown",
        outcome = outcome,
        suppressionConfirmed = 1,
        cancelLatencyMs = 9L,
        postLagMs = 42L,
        timingVerdict = TimingVerdict.MUTED_IN_TIME.name,
        detail = "Suppressed repeat, inside cooldown",
        snoozeUntil = 1_700_003_600_000L,
        batchId = "dig-abc",
        userAction = UserActions.NONE,
        feedback = Feedback.IMPORTANT,
    )

    @Test
    fun repliedEventSerializesAutoReplyFields() {
        val e = sampleEvent(decision = Decisions.REPLIED, outcome = Outcomes.SENT).copy(suppressionConfirmed = null, timingVerdict = TimingVerdict.NOT_APPLICABLE.name, detail = "Quick reply sent via “Reply”: “On my way!”")
        val j = EventExporter.eventToJson(e)
        assertEquals("REPLIED", j.getString("decision"))
        assertEquals("Auto-replied", j.getString("decisionLabel"))
        assertEquals("SENT", j.getString("outcome"))
        assertEquals("Reply sent", j.getString("outcomeLabel"))
        assertTrue(j.isNull("suppressionConfirmed"))
        val row = EventExporter.eventToCsvRow(e)
        assertEquals(EventExporter.csvColumns.size, row.size)
        assertEquals("REPLIED", row[EventExporter.csvColumns.indexOf("decision")])
    }

    @Test
    fun csvColumnsMatchRowWidth() {
        val row = EventExporter.eventToCsvRow(sampleEvent())
        assertEquals("CSV header and row must stay in lockstep", EventExporter.csvColumns.size, row.size)
        assertTrue("Export should be rich enough for monitoring (>= 50 fields)", EventExporter.csvColumns.size >= 50)
        assertEquals(EventExporter.csvColumns.distinct().size, EventExporter.csvColumns.size)
    }

    @Test
    fun eventJsonContainsAuditFields() {
        val j = EventExporter.eventToJson(sampleEvent())
        assertEquals("com.whatsapp", j.getString("package"))
        assertEquals("WhatsApp", j.getString("app"))
        assertEquals("GROUP_CHAT", j.getString("typeInferred"))
        assertEquals("Group chat", j.getString("typeLabel"))
        assertEquals("MUTED", j.getString("decision"))
        assertEquals("Muted", j.getString("decisionLabel"))
        assertEquals("CONFIRMED", j.getString("outcome"))
        assertEquals("Removal confirmed", j.getString("outcomeLabel"))
        assertEquals(1, j.getInt("suppressionConfirmed"))
        assertEquals(true, j.getBoolean("alertRequested"))
        assertEquals("sound + vibration + popup", j.getString("alertSummary"))
        assertEquals("MUTED_IN_TIME", j.getString("timingVerdict"))
        assertEquals("Interrupted in time", j.getString("timingLabel"))
        assertEquals(9L, j.getLong("cancelLatencyMs"))
        assertEquals(42L, j.getLong("postLagMs"))
        assertEquals("2023-11-14T22:13:20.050Z", j.getString("loggedAtIso"))
        assertEquals("2023-11-14T22:13:20Z", j.getString("postedAtIso"))
        assertEquals(2, j.getJSONArray("senders").length())
        assertEquals("Mom", j.getJSONArray("senders").getString(0))
        assertEquals("Dad", j.getJSONArray("senders").getString(1))
        assertEquals("Family, \"urgent\" update", j.getString("title"))
        assertEquals("Mom: Call me\nIt's important", j.getString("text"))
        assertEquals(0.95, j.getDouble("typeConfidence"), 0.001)
        assertEquals(3L, j.getLong("ruleId"))
        assertEquals("IMPORTANT", j.getString("feedback"))
        assertEquals(-1, j.getInt("removalReason"))
        assertEquals(false, j.getBoolean("restored"))
    }

    @Test
    fun nullFieldsAreSerializedAsJsonNull() {
        val e = sampleEvent(decision = Decisions.ALLOWED, outcome = Outcomes.VISIBLE).copy(ruleId = null, suppressionConfirmed = null, snoozeUntil = 0, batchId = "")
        val j = EventExporter.eventToJson(e)
        assertTrue(j.isNull("ruleId"))
        assertTrue(j.isNull("suppressionConfirmed"))
        assertTrue(j.isNull("snoozeUntilMs"))
        assertEquals("", j.getString("snoozeUntilIso"))
        assertEquals("Delivered", j.getString("outcomeLabel"))
    }

    @Test
    fun csvEscapingHandlesCommasQuotesAndNewlines() {
        assertEquals("plain", EventExporter.csvEscape("plain"))
        assertEquals("\"a,b\"", EventExporter.csvEscape("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", EventExporter.csvEscape("say \"hi\""))
        assertEquals("\"line1\nline2\"", EventExporter.csvEscape("line1\nline2"))
        val row = EventExporter.eventToCsvRow(sampleEvent())
        val idxTitle = EventExporter.csvColumns.indexOf("title")
        val idxText = EventExporter.csvColumns.indexOf("text")
        assertTrue(EventExporter.csvEscape(row[idxTitle]).startsWith("\""))
        assertTrue(EventExporter.csvEscape(row[idxText]).contains("\"\"").not())
        assertTrue(EventExporter.csvEscape(row[idxText]).startsWith("\"") && EventExporter.csvEscape(row[idxText]).endsWith("\""))
    }

    @Test
    fun jsonlProducesOneObjectPerLine() {
        val events = listOf(sampleEvent(1), sampleEvent(2, Decisions.DISMISSED, Outcomes.CONFIRMED), sampleEvent(3, Decisions.ALLOWED, Outcomes.VISIBLE).copy(suppressionConfirmed = null, timingVerdict = TimingVerdict.NOT_APPLICABLE.name))
        val out = ByteArrayOutputStream()
        EventExporter.eventsJsonlStream(events.asSequence(), out)
        val lines = out.toString(Charsets.UTF_8.name()).trim().lines()
        assertEquals(3, lines.size)
        lines.forEachIndexed { i, line ->
            val obj = JSONObject(line)
            assertEquals((i + 1).toLong(), obj.getLong("id"))
            assertFalse(obj.has("schema")) // pure event stream, no wrapper lines
        }
    }

    @Test
    fun jsonDocumentHasMetadataAndAllEvents() {
        val events = listOf(sampleEvent(1), sampleEvent(2, Decisions.DISMISSED, Outcomes.CONFIRMED))
        val out = ByteArrayOutputStream()
        EventExporter.eventsJsonStream(events, out, exportedAt = 1_700_000_100_000L, appVersion = "1.2.3")
        val root = JSONObject(out.toString(Charsets.UTF_8.name()))
        assertEquals("hushline.notifications.v1", root.getString("schema"))
        assertEquals("Hushline", root.getString("app"))
        assertEquals("1.2.3", root.getString("appVersion"))
        assertEquals(2, root.getInt("count"))
        assertEquals(1_700_000_100_000L, root.getLong("exportedAtMs"))
        assertEquals(2, root.getJSONArray("events").length())
        assertEquals(1, root.getJSONObject("countsByDecision").getInt("MUTED"))
        assertEquals(1, root.getJSONObject("countsByDecision").getInt("DISMISSED"))
        assertEquals("DISMISSED", root.getJSONArray("events").getJSONObject(1).getString("decision"))
    }

    @Test
    fun csvStreamHasHeaderAndEscapedRows() {
        val out = ByteArrayOutputStream()
        EventExporter.eventsCsvStream(listOf(sampleEvent()).asSequence(), out)
        val text = out.toString(Charsets.UTF_8.name())
        val lines = text.trimEnd('\n').lines()
        assertEquals(EventExporter.csvColumns.joinToString(","), lines[0])
        assertTrue(text.contains("\"Family, \"\"urgent\"\" update\""))
        // Parse with a tiny quote-aware CSV reader to verify width and newline handling.
        val parsed = parseCsv(text)
        assertEquals(2, parsed.size)
        assertEquals(EventExporter.csvColumns.size, parsed[0].size)
        assertEquals(EventExporter.csvColumns.size, parsed[1].size)
        assertEquals(EventExporter.csvColumns.indexOf("text").let { parsed[1][it] }, "Mom: Call me\nIt's important")
    }

    @Test
    fun rulesBackupRoundTrip() {
        val rules = listOf(
            Rule(id = 0, name = "Promo purge", conditions = ConditionSet(minPromo = 0.65f), action = RuleAction(type = ActionType.DISMISS, urgentBreakthrough = true)),
            Rule(id = 0, name = "Quiet groups", conditions = ConditionSet(groupChat = Tri.YES, packages = listOf("com.whatsapp")), action = RuleAction(type = ActionType.MUTE, urgentBreakthrough = true)),
        )
        val out = ByteArrayOutputStream()
        EventExporter.rulesJsonStream(rules, out)
        val root = JSONObject(out.toString(Charsets.UTF_8.name()))
        assertEquals("hushline.rules.v1", root.getString("schema"))
        assertEquals(2, root.getInt("count"))
        val parsed = EventExporter.parseRulesJson(out.toString(Charsets.UTF_8.name()))
        assertEquals(2, parsed.size)
        assertEquals("Promo purge", parsed[0].name)
        assertEquals(0.65f, parsed[0].conditions.minPromo!!, 0.0001f)
        assertEquals(ActionType.MUTE, parsed[1].action.type)
        assertEquals(listOf("com.whatsapp"), parsed[1].conditions.packages)
        parsed.forEach { assertEquals(0L, it.id) }
    }

    @Test
    fun suggestedFilenameUsesFormatExtension() {
        val ts = 1_700_000_000_000L
        for (f in ExportFormat.entries) {
            val name = EventExporter.suggestedFilename(f, ts)
            assertTrue(name.startsWith("hushline-notifications-"))
            assertTrue(name.endsWith(".${f.extension}"))
        }
        assertNotNull(ExportFormat.JSONL.hint)
    }

    private fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"'); i++
                    } else inQuotes = false
                } else field.append(c)
            } else when (c) {
                '"' -> inQuotes = true
                ',' -> { row.add(field.toString()); field.setLength(0) }
                '\n' -> { row.add(field.toString()); field.setLength(0); rows.add(row); row = mutableListOf() }
                '\r' -> Unit
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
        return rows
    }
}
