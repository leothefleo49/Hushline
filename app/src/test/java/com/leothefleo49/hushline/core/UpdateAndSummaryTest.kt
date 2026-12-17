package com.leothefleo49.hushline.core

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

class UpdateAndSummaryTest {
    private lateinit var originalZone: TimeZone

    @Before
    fun useUtc() {
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreZone() {
        TimeZone.setDefault(originalZone)
    }

    private val releaseJson = """
        {
          "tag_name": "v1.2.0",
          "html_url": "https://github.com/leothefleo49/Hushline/releases/tag/v1.2.0",
          "body": "Release notes",
          "draft": false,
          "prerelease": false,
          "assets": [
            {"name": "source.zip", "browser_download_url": "https://github.com/leothefleo49/Hushline/releases/download/v1.2.0/source.zip", "size": 100, "digest": null},
            {"name": "Hushline.apk", "browser_download_url": "https://github.com/leothefleo49/Hushline/releases/download/v1.2.0/Hushline.apk", "size": 123456, "digest": "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"}
          ]
        }
    """.trimIndent()

    // ------------------------------------------------------------ updater logic

    @Test
    fun parsesLatestReleaseAndPrefersStableApkAsset() {
        val r = UpdateLogic.parseLatestRelease(releaseJson)
        assertNotNull(r)
        r!!
        assertEquals("v1.2.0", r.tag)
        assertEquals("1.2.0", r.versionName)
        assertEquals("Hushline.apk", r.apkName)
        assertEquals("https://github.com/leothefleo49/Hushline/releases/download/v1.2.0/Hushline.apk", r.apkUrl)
        assertEquals("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", r.sha256)
        assertEquals(123456L, r.sizeBytes)
    }

    @Test
    fun releaseParserRejectsDraftsPrereleasesHttpAndNonApkAssets() {
        assertNull(UpdateLogic.parseLatestRelease(releaseJson.replace("\"draft\": false", "\"draft\": true")))
        assertNull(UpdateLogic.parseLatestRelease(releaseJson.replace("\"prerelease\": false", "\"prerelease\": true")))
        assertNull(UpdateLogic.parseLatestRelease(releaseJson.replace("https://github.com/leothefleo49/Hushline/releases/download/v1.2.0/Hushline.apk", "http://example.com/Hushline.apk")))
        assertNull(UpdateLogic.parseLatestRelease(releaseJson.replace("Hushline.apk", "notes.txt")))
        assertNull(UpdateLogic.parseLatestRelease("not json"))
    }

    @Test
    fun versionComparisonHandlesTagsAndMultiDigitParts() {
        assertEquals("1.2.0", UpdateLogic.normalizeTag(" V1.2.0 "))
        assertTrue(UpdateLogic.isNewer("1.2.0", null, "1.1.0", 2))
        assertTrue(UpdateLogic.isNewer("v1.10.0", null, "1.9.0", 9))
        assertFalse(UpdateLogic.isNewer("1.2.0", null, "1.2.0", 3))
        assertFalse(UpdateLogic.isNewer("1.1.9", null, "1.2.0", 3))
        assertTrue(UpdateLogic.isNewer("1.2.0", 4, "1.2.0", 3))
        assertTrue(UpdateLogic.compareVersions("2.0", "1.99.99") > 0)
        assertEquals(0, UpdateLogic.compareVersions("1.2", "1.2.0"))
    }

    @Test
    fun onlyProjectGitHubHttpsReleaseUrlsAreTrusted() {
        val good = "https://github.com/leothefleo49/Hushline/releases/download/v1.2.0/Hushline.apk"
        assertTrue(UpdateLogic.isTrustedApkUrl(good))
        assertFalse(UpdateLogic.isTrustedApkUrl(good.replace("https://", "http://")))
        assertFalse(UpdateLogic.isTrustedApkUrl("https://github.com/someoneelse/Hushline/releases/download/v1/Hushline.apk"))
        assertFalse(UpdateLogic.isTrustedApkUrl("https://github.com/leothefleo49/Hushline/archive/refs/heads/main.zip"))
        assertFalse(UpdateLogic.isTrustedApkUrl("https://evil.example/github.com/leothefleo49/Hushline/releases/x.apk"))
    }

    @Test
    fun downloadValidationChecksDigestVersionAndTag() {
        val sha = "a".repeat(64)
        assertNull(
            UpdateLogic.validateDownload(
                expectedVersionName = "1.2.0", expectedSha256 = sha, actualSha256 = sha,
                archiveVersionCode = 3, archiveVersionName = "1.2.0",
                currentVersionCode = 2, currentVersionName = "1.1.0",
            )
        )
        assertNotNull(
            UpdateLogic.validateDownload("1.2.0", sha, "b".repeat(64), 3, "1.2.0", 2, "1.1.0")
        )
        assertNotNull(
            UpdateLogic.validateDownload("1.2.0", sha, sha, 2, "1.1.0", 2, "1.1.0")
        )
        assertNotNull(
            UpdateLogic.validateDownload("1.2.0", sha, sha, 3, "1.1.5", 2, "1.1.0")
        )
        // A release without a GitHub digest is allowed here; signature + version checks still apply.
        assertNull(
            UpdateLogic.validateDownload("1.3.0", null, "c".repeat(64), 4, "1.3.0", 3, "1.2.0")
        )
    }

    // ------------------------------------------------------ live summary logic

    private fun event(id: Long, type: NotificationType, app: String = "App", title: String = "Title", text: String = "Body", at: Long = 1_700_000_000_000L) =
        LogEvent(id = id, postedAt = at, loggedAt = at, pkg = "pkg.$app", appLabel = app, title = title, text = text, typeInferred = type.name)

    @Test
    fun liveSummaryCountsTypesAndOrdersByFrequency() {
        val events = listOf(
            event(1, NotificationType.MESSAGE, "Chats", "Alice", "Hi"),
            event(2, NotificationType.PROMO, "Shop", "Sale", "50% off"),
            event(3, NotificationType.PROMO, "Deals", "Flash", "Now"),
            event(4, NotificationType.PROMO, "Store", "Coupon", "Save"),
            event(5, NotificationType.NEWS, "News", "Update", "Today"),
        )
        val b = LiveSummaryFormat.breakdown(events)
        assertEquals(NotificationType.PROMO to 3, b[0])
        assertEquals(5, b.sumOf { it.second })
        assertEquals(3, b.size)
        assertTrue(LiveSummaryFormat.shortBreakdown(events).startsWith("3\u00D7 Promo"))
        assertTrue(LiveSummaryFormat.fullBreakdown(events).contains("1 \u00D7 Message"))
        assertEquals("Hushline summary \u00B7 5 notifications", LiveSummaryFormat.title(5))
        assertEquals("Hushline summary \u00B7 1 notification", LiveSummaryFormat.title(1))
    }

    @Test
    fun liveSummaryBodyShowsWhenAppTitleAndPreviewForNewest() {
        val events = listOf(
            event(1, NotificationType.MESSAGE, "Chats", "Old", "old body", at = 1_700_000_060_000L),
            event(2, NotificationType.PROMO, "Shop", "New\nline", "new body", at = 1_700_000_000_000L),
        )
        val lines = LiveSummaryFormat.lines(events)
        // 2023-11-14 22:13:20 UTC for the newest item (events are ordered oldest -> newest).
        assertTrue(lines.contains("22:13"))
        assertTrue(lines.contains("Shop: New line \u2014 new body"))
        assertTrue(lines.indexOf("Shop") < lines.indexOf("Chats"))
        assertEquals("No notifications", LiveSummaryFormat.fullBreakdown(emptyList()))
    }

    @Test
    fun liveSummaryTruncatesLongListsWithOlderCount() {
        val events = (1..14).map { event(it.toLong(), NotificationType.SOCIAL, "Social", "Item $it", "Body $it") }
        val lines = LiveSummaryFormat.lines(events)
        assertTrue(lines.contains("+ 4 older in Hushline"))
        assertTrue(lines.contains("Item 14"))
        assertFalse(lines.contains("Item 4"))
    }

    // ------------------------------------------------- rule + model behavior

    @Test
    fun ruleEnginePlansLiveSummaryForMatchingTypesAndImportance() {
        val snap = TestData.snapshot(pkg = "com.shop", title = "Weekend sale", text = "50% off everything", messaging = false)
        val analysis = TestData.analysis(type = NotificationType.PROMO, promo = 0.9f, important = 0.2f)
        val ctx = TestData.context(now = 1_700_000_000_000L)
        val rule = Rule(
            id = 9, name = "Promo roundup",
            conditions = ConditionSet(types = setOf(NotificationType.PROMO), maxPromo = 1f),
            action = RuleAction(type = ActionType.LIVE_SUMMARY, summaryKeepOriginals = false),
        )
        val plan = RuleEngine.evaluate(snap, analysis, listOf(rule), ctx)
        assertTrue(plan is PlannedAction.Summary)
        val s = plan as PlannedAction.Summary
        assertEquals(9L, s.ruleId)
        assertFalse(s.keepOriginals)

        val keep = rule.copy(action = rule.action.copy(summaryKeepOriginals = true))
        assertTrue((RuleEngine.evaluate(snap, analysis, listOf(keep), ctx) as PlannedAction.Summary).keepOriginals)

        val otherType = rule.copy(conditions = ConditionSet(types = setOf(NotificationType.MESSAGE)))
        assertTrue(RuleEngine.evaluate(snap, analysis, listOf(otherType), ctx) is PlannedAction.Allow)
    }

    @Test
    fun liveSummaryHonorsUrgentBreakthroughOnlyWhenMovingOriginals() {
        val snap = TestData.snapshot(pkg = "com.news", title = "Alert", text = "URGENT: evacuation", messaging = false)
        val analysis = TestData.analysis(type = NotificationType.PROMO, promo = 0.1f, urgent = 0.2f)
        val ctx = TestData.context(now = 1_700_000_000_000L)
        val base = Rule(
            id = 3, name = "Summary",
            conditions = ConditionSet(types = setOf(NotificationType.PROMO)),
            action = RuleAction(type = ActionType.LIVE_SUMMARY, urgentBreakthrough = true, summaryKeepOriginals = false),
        )
        val moved = RuleEngine.evaluate(snap, analysis, listOf(base), ctx)
        assertTrue(moved is PlannedAction.Allow)
        assertEquals(Decisions.BREAKTHROUGH, (moved as PlannedAction.Allow).decision)

        // When originals stay in the shade nothing is suppressed, so urgent breakthrough does not divert it.
        val overview = RuleEngine.evaluate(snap, analysis, listOf(base.copy(action = base.action.copy(summaryKeepOriginals = true))), ctx)
        assertTrue(overview is PlannedAction.Summary)
    }

    @Test
    fun summaryActionRoundTripsAndDefaultsFalseForLegacyJson() {
        val a = RuleAction(type = ActionType.LIVE_SUMMARY, summaryKeepOriginals = true)
        val json = a.toJson()
        assertEquals(ActionType.LIVE_SUMMARY.name, json.getString("type"))
        assertTrue(json.getBoolean("summaryKeepOriginals"))
        assertTrue(ruleActionFromJson(json).summaryKeepOriginals)
        assertFalse(ruleActionFromJson(JSONObject().put("type", "MUTE")).summaryKeepOriginals)
        assertEquals("Live summary", Decisions.label(Decisions.LIVE_SUMMARY))
        assertEquals("In live summary", Outcomes.label(Outcomes.GROUPED, Decisions.LIVE_SUMMARY))
    }
}
