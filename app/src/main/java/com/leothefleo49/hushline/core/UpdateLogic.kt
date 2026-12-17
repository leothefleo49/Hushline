package com.leothefleo49.hushline.core

import org.json.JSONObject

data class ReleaseInfo(
    val tag: String,
    val versionName: String,
    val apkName: String,
    val apkUrl: String,
    val sha256: String?,
    val sizeBytes: Long,
    val notes: String,
    val htmlUrl: String,
)

/** Pure updater rules (parsing, version comparison, digest validation) so they run in JVM tests. */
object UpdateLogic {
    const val REPO_OWNER = "leothefleo49"
    const val REPO_NAME = "Hushline"
    const val API_LATEST_URL = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val RELEASES_PAGE = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"
    const val PREFERRED_ASSET = "Hushline.apk"
    const val MAX_APK_BYTES = 40L * 1024L * 1024L

    fun normalizeTag(tag: String): String = tag.trim().removePrefix("v").removePrefix("V")

    fun parseSemver(version: String): List<Int>? {
        val m = Regex("^(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?").find(normalizeTag(version)) ?: return null
        return listOf(
            m.groupValues[1].toIntOrNull() ?: return null,
            m.groupValues[2].toIntOrNull() ?: 0,
            m.groupValues[3].toIntOrNull() ?: 0,
        )
    }

    /** Positive when [a] is newer than [b], negative when older, 0 when equal/unparseable. */
    fun compareVersions(a: String, b: String): Int {
        val pa = parseSemver(a) ?: return 0
        val pb = parseSemver(b) ?: return 0
        for (i in 0..2) {
            if (pa[i] != pb[i]) return pa[i].compareTo(pb[i])
        }
        return 0
    }

    /** Latest release is newer than the installed build (prefers manifest versionCode when supplied). */
    fun isNewer(latestVersionName: String, latestVersionCode: Int?, currentVersionName: String, currentVersionCode: Int): Boolean {
        if (latestVersionCode != null && latestVersionCode != currentVersionCode) {
            val byName = compareVersions(latestVersionName, currentVersionName)
            if (byName != 0) return byName > 0
            return latestVersionCode > currentVersionCode
        }
        return compareVersions(latestVersionName, currentVersionName) > 0
    }

    private fun validSha256(value: String?): String? {
        val v = value?.trim()?.lowercase() ?: return null
        return v.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /** Parses GitHub's GET /repos/{owner}/{repo}/releases/latest payload. Returns null when no usable APK asset is present. */
    fun parseLatestRelease(jsonText: String): ReleaseInfo? {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) return null
        val tag = root.optString("tag_name").trim().ifEmpty { return null }
        val assets = root.optJSONArray("assets") ?: return null
        var picked: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (a.optString("name") == PREFERRED_ASSET) {
                picked = a
                break
            }
        }
        if (picked == null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                    picked = a
                    break
                }
            }
        }
        val asset = picked ?: return null
        val url = asset.optString("browser_download_url").trim()
        if (!url.startsWith("https://", ignoreCase = true)) return null
        val rawDigest = asset.optString("digest").trim()
        val sha = if (rawDigest.startsWith("sha256:", ignoreCase = true)) validSha256(rawDigest.substringAfter(':')) else null
        return ReleaseInfo(
            tag = tag,
            versionName = normalizeTag(tag),
            apkName = asset.optString("name"),
            apkUrl = url,
            sha256 = sha,
            sizeBytes = asset.optLong("size", 0L),
            notes = root.optString("body", ""),
            htmlUrl = root.optString("html_url", RELEASES_PAGE),
        )
    }

    /** Only allow HTTPS downloads from the project's own GitHub release URLs. */
    fun isTrustedApkUrl(url: String): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        val rest = url.substring("https://".length)
        val host = rest.substringBefore('/').lowercase()
        val path = rest.substringAfter('/', "")
        if (host != "github.com") return false
        return path.startsWith("$REPO_OWNER/$REPO_NAME/releases/", ignoreCase = true) ||
            path.startsWith("$REPO_OWNER/$REPO_NAME/releases/download/", ignoreCase = true)
    }

    /** Returns null when a downloaded APK passes hash/version checks, otherwise a human-readable failure reason. */
    fun validateDownload(
        expectedVersionName: String,
        expectedSha256: String?,
        actualSha256: String,
        archiveVersionCode: Int,
        archiveVersionName: String,
        currentVersionCode: Int,
        currentVersionName: String,
    ): String? {
        val expected = validSha256(expectedSha256)
        if (expected != null && expected != actualSha256.lowercase()) return "SHA-256 mismatch"
        if (archiveVersionCode <= currentVersionCode && compareVersions(archiveVersionName, currentVersionName) <= 0) {
            return "Downloaded build is not newer than the installed app"
        }
        if (compareVersions(archiveVersionName, expectedVersionName) != 0) {
            return "Downloaded build version does not match the release tag"
        }
        return null
    }
}
