package com.leothefleo49.hushline.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class AppEntry(val pkg: String, val label: String)

/** Cached package labels, icons, and the installed-app list used by the rule editor and suggestions. */
class AppInfoCache(private val context: Context) {
    private val pm: PackageManager = context.packageManager
    private val labels = ConcurrentHashMap<String, String>()
    private val icons = ConcurrentHashMap<String, Drawable>()

    init {
        labels[context.packageName] = "Hushline"
    }

    fun label(pkg: String): String {
        labels[pkg]?.let { return it }
        val resolved = try {
            val ai = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(ai).toString().ifBlank { pkg }
        } catch (_: Exception) {
            pkg.substringAfterLast('.').replaceFirstChar { it.titlecase(Locale.ROOT) }.ifBlank { pkg }
        }
        labels[pkg] = resolved
        return resolved
    }

    fun icon(pkg: String): Drawable? {
        if (pkg == context.packageName) return null
        icons[pkg]?.let { return it }
        return try {
            val d = pm.getApplicationIcon(pkg)
            icons[pkg] = d
            d
        } catch (_: Exception) {
            null
        }
    }

    /** All installed applications, sorted by user-visible label. Includes system notification producers. */
    fun installedApps(includeSystem: Boolean = true): List<AppEntry> {
        val out = mutableListOf<AppEntry>()
        try {
            val apps: List<ApplicationInfo> = pm.getInstalledApplications(0)
            for (ai in apps) {
                if (ai.packageName == context.packageName) continue
                if (!includeSystem && (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
                val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName)
                if (label.isBlank()) continue
                out += AppEntry(ai.packageName, label)
            }
        } catch (_: Exception) {
        }
        return out.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    fun launchIntent(pkg: String): android.content.Intent? =
        runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
}
