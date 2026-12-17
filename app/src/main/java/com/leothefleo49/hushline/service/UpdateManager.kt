package com.leothefleo49.hushline.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.leothefleo49.hushline.BuildConfig
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.ReleaseInfo
import com.leothefleo49.hushline.core.UpdateLogic
import com.leothefleo49.hushline.ui.MainActivity
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Checks GitHub Releases for a newer Hushline build, downloads it on a dedicated thread (never the
 * listener's single IO thread), verifies SHA-256 + signing certificate + versionCode/versionName,
 * then posts an "update ready" notification. Installing still shows Android's own confirmation
 * dialog because a normal sideloaded app cannot silently replace itself.
 */
object UpdateManager {
    const val EXTRA_INSTALL_UPDATE = "install_update"
    const val UPDATE_NOTIFICATION_ID = 710001
    private const val UPDATE_DIR = "updates"
    private const val MAX_API_BYTES = 1024 * 1024
    private const val APP_CHECK_THROTTLE_MS = 5 * 60 * 1000L

    enum class State { UP_TO_DATE, UPDATE_READY, ERROR }

    data class Result(val state: State, val message: String, val release: ReleaseInfo? = null)

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hushline-update").apply { isDaemon = true }
    }
    private val lock = Any()
    private var running = false

    private fun deliver(app: HushApp, result: Result, cb: ((Result) -> Unit)?) {
        if (cb == null) return
        app.mainHandler.post { cb(result) }
    }

    fun currentSummary(app: HushApp): Result {
        val pending = pendingApk(app)
        val pendingVersion = app.prefs.pendingUpdateVersion
        if (pending != null && pendingVersion.isNotBlank()) {
            return Result(State.UPDATE_READY, "Update $pendingVersion is downloaded and verified — tap Install update")
        }
        val saved = app.prefs.lastUpdateStatus
        if (saved.isBlank()) return Result(State.UP_TO_DATE, "Not checked yet")
        return Result(if (app.prefs.lastUpdateError.isNotBlank()) State.ERROR else State.UP_TO_DATE, saved)
    }

    /** Called on startup / after an update: clears stale pending-update state for a version already installed. */
    fun reconcileAfterUpdate(app: HushApp) {
        val pendingVersion = app.prefs.pendingUpdateVersion
        val pendingCode = app.prefs.pendingUpdateVersionCode
        if (pendingVersion.isNotBlank() &&
            (UpdateLogic.compareVersions(pendingVersion, BuildConfig.VERSION_NAME) <= 0 ||
                (pendingCode > 0 && BuildConfig.VERSION_CODE >= pendingCode))
        ) {
            pendingApk(app)?.delete()
            clearPending(app)
            runCatching { app.getSystemService(NotificationManager::class.java)?.cancel(UPDATE_NOTIFICATION_ID) }
        }
        if (app.prefs.lastUpdateError.isBlank()) {
            val upToDate = "Up to date \u00B7 Hushline ${BuildConfig.VERSION_NAME} is installed"
            if (app.prefs.pendingUpdateVersion.isBlank() &&
                (app.prefs.lastUpdateStatus.isBlank() || app.prefs.lastUpdateStatus.startsWith("Update "))
            ) {
                app.prefs.lastUpdateStatus = upToDate
            }
        }
    }

    private fun clearPending(app: HushApp) {
        app.prefs.pendingUpdatePath = ""
        app.prefs.pendingUpdateVersion = ""
        app.prefs.pendingUpdateTag = ""
        app.prefs.pendingUpdateVersionCode = 0
    }

    /** Runs the check on a dedicated executor; [onComplete] is always delivered on the main thread. */
    fun checkInBackground(app: HushApp, manual: Boolean, onComplete: ((Result) -> Unit)? = null) {
        if (!manual && !app.prefs.autoUpdateEnabled) {
            deliver(app, Result(State.UP_TO_DATE, "Automatic updates are off"), onComplete)
            return
        }
        val now = System.currentTimeMillis()
        if (!manual && app.prefs.lastUpdateCheckAt > 0 && now - app.prefs.lastUpdateCheckAt in 0 until APP_CHECK_THROTTLE_MS) {
            deliver(app, currentSummary(app), onComplete)
            return
        }
        synchronized(lock) {
            if (running) {
                deliver(app, currentSummary(app), onComplete)
                return
            }
            running = true
        }
        executor.execute {
            val result = runCatching { checkAndDownload(app) }.getOrElse { e ->
                Result(State.ERROR, "Update check failed: ${e.message ?: "network error"}")
            }
            app.prefs.lastUpdateCheckAt = System.currentTimeMillis()
            app.prefs.lastUpdateStatus = result.message
            app.prefs.lastUpdateError = if (result.state == State.ERROR) result.message else ""
            synchronized(lock) { running = false }
            deliver(app, result, onComplete)
        }
    }

    private fun checkAndDownload(app: HushApp): Result {
        val release = UpdateLogic.parseLatestRelease(httpGetText(UpdateLogic.API_LATEST_URL, MAX_API_BYTES))
            ?: return Result(State.ERROR, "GitHub's latest release has no downloadable Hushline APK")
        val currentName = BuildConfig.VERSION_NAME
        val currentCode = BuildConfig.VERSION_CODE

        // A verified download for this exact release may already be waiting.
        val existingTag = app.prefs.pendingUpdateTag
        if (existingTag == release.tag) {
            val existing = pendingApk(app)
            if (existing != null && verifyApk(app, existing, release, currentCode, currentName) == null) {
                postUpdateNotification(app, release)
                return Result(State.UPDATE_READY, "Update ${release.versionName} is downloaded and verified \u2014 tap Install update", release)
            }
        }

        if (!UpdateLogic.isNewer(release.versionName, null, currentName, currentCode)) {
            val staleVersion = app.prefs.pendingUpdateVersion
            if (staleVersion.isNotBlank() && UpdateLogic.compareVersions(staleVersion, currentName) <= 0) {
                pendingApk(app)?.delete()
                clearPending(app)
                runCatching { app.getSystemService(NotificationManager::class.java)?.cancel(UPDATE_NOTIFICATION_ID) }
            }
            val compare = UpdateLogic.compareVersions(release.versionName, currentName)
            val relation = if (compare == 0) "is the latest release" else "is newer than GitHub's latest release (${release.versionName})"
            return Result(State.UP_TO_DATE, "Up to date \u00B7 Hushline $currentName $relation", release)
        }
        if (!UpdateLogic.isTrustedApkUrl(release.apkUrl)) {
            return Result(State.ERROR, "Update check refused an unexpected download URL", release)
        }
        if (release.sizeBytes > UpdateLogic.MAX_APK_BYTES) {
            return Result(State.ERROR, "Release asset is unexpectedly large (${release.sizeBytes} bytes)", release)
        }

        val dir = File(app.filesDir, UPDATE_DIR).apply { mkdirs() }
        val tmp = File(dir, "download-${System.currentTimeMillis()}.tmp")
        val (actualSha, bytes) = try {
            downloadToFile(release.apkUrl, tmp)
        } catch (e: Exception) {
            tmp.delete()
            return Result(State.ERROR, "Update download failed: ${e.message ?: "network error"}", release)
        }
        if (bytes <= 0L || bytes > UpdateLogic.MAX_APK_BYTES) {
            tmp.delete()
            return Result(State.ERROR, "Update download had an unexpected size", release)
        }
        if (release.sha256 != null && actualSha != release.sha256) {
            tmp.delete()
            return Result(State.ERROR, "Update verification failed: SHA-256 does not match GitHub's release digest", release)
        }

        val signerError = checkArchiveAgainstInstalled(app, tmp, release, actualSha, currentCode, currentName)
        if (signerError != null) {
            tmp.delete()
            return Result(State.ERROR, "Update verification failed: $signerError", release)
        }

        val safeTag = release.tag.replace(Regex("[^A-Za-z0-9._-]"), "-")
        val finalFile = File(dir, "Hushline-$safeTag.apk")
        if (finalFile.exists()) finalFile.delete()
        if (!tmp.renameTo(finalFile)) {
            // Fall back to copy + delete when rename fails on odd filesystems.
            runCatching { tmp.copyTo(finalFile, overwrite = true) }
            tmp.delete()
        }
        if (!finalFile.exists()) {
            return Result(State.ERROR, "Could not save the downloaded update", release)
        }
        // Keep only the newest verified APK in the private updates folder.
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name != finalFile.name) runCatching { f.delete() }
        }
        val verifiedInfo = archiveInfo(app, finalFile.absolutePath)
        val verifiedCode = when {
            verifiedInfo == null -> 0
            Build.VERSION.SDK_INT >= 28 -> verifiedInfo.longVersionCode.toInt()
            else -> @Suppress("DEPRECATION") verifiedInfo.versionCode
        }
        app.prefs.pendingUpdatePath = finalFile.absolutePath
        app.prefs.pendingUpdateVersion = release.versionName
        app.prefs.pendingUpdateTag = release.tag
        app.prefs.pendingUpdateVersionCode = verifiedCode
        postUpdateNotification(app, release)
        return Result(State.UPDATE_READY, "Update ${release.versionName} downloaded and verified \u2014 tap Install update", release)
    }

    private fun httpGetText(url: String, maxBytes: Int): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Hushline/${BuildConfig.VERSION_NAME} (Android)")
        }
        try {
            val code = conn.responseCode
            if (code != 200) {
                val hint = if (code == 403 || code == 429) " (GitHub rate limit or access error)" else ""
                throw IllegalStateException("GitHub API returned HTTP $code$hint")
            }
            val length = conn.contentLengthLong
            if (length > maxBytes) throw IllegalStateException("GitHub API response too large")
            val bytes = conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw IllegalStateException("GitHub API response too large")
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }

    private fun isAllowedDownloadHost(url: URL): Boolean {
        if (!url.protocol.equals("https", ignoreCase = true)) return false
        val host = url.host.lowercase()
        return host == "github.com" || host == "api.github.com" ||
            host == "objects.githubusercontent.com" || host == "release-assets.githubusercontent.com" ||
            host == "github-releases.githubusercontent.com" || host.endsWith(".githubusercontent.com")
    }

    /** Streams the APK to [dest] while hashing; returns SHA-256 hex + byte count. */
    private fun downloadToFile(url: String, dest: File): Pair<String, Long> {
        var current = URL(url)
        if (!UpdateLogic.isTrustedApkUrl(url)) throw IllegalStateException("Untrusted download URL")
        var attempts = 0
        while (true) {
            if (attempts++ > 6) throw IllegalStateException("Too many redirects")
            if (!isAllowedDownloadHost(current)) throw IllegalStateException("Untrusted redirect host")
            val conn = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream")
                setRequestProperty("User-Agent", "Hushline/${BuildConfig.VERSION_NAME} (Android)")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399 && code != 304) {
                    val loc = conn.getHeaderField("Location") ?: throw IllegalStateException("Redirect without Location")
                    val next = URL(current, loc)
                    if (!isAllowedDownloadHost(next)) throw IllegalStateException("Untrusted redirect host")
                    current = next
                    continue
                }
                if (code != 200) throw IllegalStateException("HTTP $code")
                val declared = conn.contentLengthLong
                if (declared > UpdateLogic.MAX_APK_BYTES) throw IllegalStateException("APK too large")
                val md = MessageDigest.getInstance("SHA-256")
                var total = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(dest).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > UpdateLogic.MAX_APK_BYTES) throw IllegalStateException("APK too large")
                            output.write(buf, 0, n)
                            md.update(buf, 0, n)
                        }
                        output.flush()
                    }
                }
                return md.digest().joinToString("") { "%02x".format(it) } to total
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun archiveInfo(context: Context, path: String): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val info = context.packageManager.getPackageArchiveInfo(path, flags) ?: return null
        @Suppress("DEPRECATION")
        info.applicationInfo?.sourceDir = path
        return info
    }

    private fun signerDigest(pm: PackageManager, info: PackageInfo): String? = runCatching {
        val cert: ByteArray = if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo ?: return null
            val certs = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            (certs?.lastOrNull() ?: return null).toByteArray()
        } else {
            @Suppress("DEPRECATION")
            (info.signatures?.lastOrNull() ?: return null).toByteArray()
        }
        MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun verifyApk(app: HushApp, apk: File, release: ReleaseInfo, currentCode: Int, currentName: String): String? {
        val actualSha = sha256File(apk) ?: return "Could not read downloaded APK"
        return checkArchiveAgainstInstalled(app, apk, release, actualSha, currentCode, currentName)
    }

    private fun checkArchiveAgainstInstalled(
        app: HushApp,
        apk: File,
        release: ReleaseInfo,
        actualSha: String,
        currentCode: Int,
        currentName: String,
    ): String? {
        val archive = archiveInfo(app, apk.absolutePath) ?: return "Downloaded file is not a valid APK"
        if (archive.packageName != app.packageName) return "Downloaded APK has a different package name"
        val installedFlags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val installed = runCatching { app.packageManager.getPackageInfo(app.packageName, installedFlags) }.getOrNull()
            ?: return "Could not read the installed app signature"
        val archiveSigner = signerDigest(app.packageManager, archive) ?: return "Downloaded APK has no signing certificate"
        val installedSigner = signerDigest(app.packageManager, installed) ?: return "Could not read the installed signing certificate"
        if (archiveSigner != installedSigner) return "Downloaded APK is signed by a different key"
        val archiveCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode.toInt() else @Suppress("DEPRECATION") archive.versionCode
        val archiveName = archive.versionName ?: ""
        return UpdateLogic.validateDownload(
            expectedVersionName = release.versionName,
            expectedSha256 = release.sha256,
            actualSha256 = actualSha,
            archiveVersionCode = archiveCode,
            archiveVersionName = archiveName,
            currentVersionCode = currentCode,
            currentVersionName = currentName,
        )
    }

    private fun sha256File(file: File): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun postUpdateNotification(app: HushApp, release: ReleaseInfo) {
        runCatching { NotificationChannels.ensure(app) }
        val open = Intent(app, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_INSTALL_UPDATE, true)
        }
        val pi = PendingIntent.getActivity(
            app, 7701, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = "Downloaded and verified. Tap to install \u2014 your rules, logs, and settings are kept."
        val expanded = buildString {
            append(text)
            append("\n\nDownloaded from github.com/${UpdateLogic.REPO_OWNER}/${UpdateLogic.REPO_NAME} \u00B7 ${release.tag}")
            if (release.sha256 != null) append("\nSHA-256 verified")
            append(" \u00B7 signature verified")
            if (release.notes.isNotBlank()) append("\n\n").append(release.notes.take(700))
            append("\n\nAndroid will ask you to confirm the installation.")
        }
        val builder = Notification.Builder(app, NotificationChannels.UPDATES)
            .setSmallIcon(R.drawable.ic_stat_hush)
            .setContentTitle("Hushline ${release.versionName} ready to install")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(expanded))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(pi)
            .addAction(0, "Install update", pi)
        runCatching {
            app.getSystemService(NotificationManager::class.java)?.notify(UPDATE_NOTIFICATION_ID, builder.build())
        }
    }

    fun pendingApk(context: Context): File? {
        val path = HushApp.get(context).prefs.pendingUpdatePath
        if (path.isBlank()) return null
        return File(path).takeIf { it.exists() && it.isFile && it.length() > 0L }
    }

    /**
     * Launches Android's package installer for the downloaded, verified update. Data is preserved
     * because the APK is a same-package, same-signing-key, higher-versionCode upgrade.
     * Returns true if the installer was opened, false if install permission/settings were opened or no file exists.
     */
    fun installDownloaded(context: Context): Boolean {
        val app = HushApp.get(context)
        val file = pendingApk(app)
        if (file == null) {
            Toast.makeText(context, "No update is downloaded yet. Tap Check for updates first.", Toast.LENGTH_LONG).show()
            return false
        }
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(context, "Allow Hushline to install unknown apps, then tap Install update again.", Toast.LENGTH_LONG).show()
            runCatching {
                val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(i)
            }
            return false
        }
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val install = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(UPDATE_NOTIFICATION_ID) }
            context.startActivity(install)
            true
        }.getOrElse {
            Toast.makeText(context, "Could not open the installer: ${it.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
            false
        }
    }
}

/** Schedules the 15-minute periodic GitHub update check (minimum period allowed by JobScheduler). */
object UpdateScheduler {
    const val JOB_ID = 71001
    private const val PERIOD_MS = 15 * 60 * 1000L

    fun sync(context: Context) {
        val js = context.getSystemService(JobScheduler::class.java) ?: return
        val app = HushApp.get(context)
        if (!app.prefs.autoUpdateEnabled) {
            runCatching { js.cancel(JOB_ID) }
            return
        }
        if (js.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, UpdateJobService::class.java))
            .setPeriodic(PERIOD_MS)
            .setPersisted(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        runCatching { js.schedule(job) }
    }
}

class UpdateJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = HushApp.get(this)
        if (!app.prefs.autoUpdateEnabled) return false
        UpdateManager.checkInBackground(app, manual = false) { _ ->
            runCatching { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
