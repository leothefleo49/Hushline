package com.leothefleo49.hushline.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.leothefleo49.hushline.HushApp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local data-safety snapshots. Hushline never drops or rewrites user tables during an upgrade
 * (migrations are additive only); on top of that this helper writes a raw copy of the SQLite files
 * (main database plus WAL/SHM sidecars) before any schema migration and once per day afterwards.
 *
 * Snapshots live in app-private files/backups/ and are never pruned by the app. Android's in-place
 * package update (and Hushline's own signed updater) keeps app data intact.
 */
object DataSafety {
    const val BACKUP_DIR_NAME = "backups"
    private const val DB_NAME = HushDatabase.DB_NAME

    fun backupRoot(context: Context): File = File(context.filesDir, BACKUP_DIR_NAME)

    fun listSnapshots(context: Context): List<File> =
        backupRoot(context).listFiles()?.filter { it.isDirectory && File(it, "hushline.db").exists() }?.sortedByDescending { it.lastModified() }
            ?: emptyList()

    fun totalBackupBytes(context: Context): Long =
        listSnapshots(context).sumOf { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    /** Reads PRAGMA user_version of the raw database without opening HushDatabase (no migration runs). */
    private fun rawDbVersion(dbFile: File): Int? = runCatching {
        val raw = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            raw.version
        } finally {
            raw.close()
        }
    }.getOrNull()

    /**
     * Must run BEFORE HushDatabase's first writableDatabase access. If the on-disk schema is older
     * than the installed app's schema, copy the raw DB files into backups/pre-migration-vX-to-vY/.
     */
    @Synchronized
    fun backupBeforeMigrationIfNeeded(context: Context, targetVersion: Int) {
        val dbFile = context.getDatabasePath(DB_NAME)
        if (!dbFile.exists()) return
        val version = rawDbVersion(dbFile) ?: return
        if (version <= 0 || version >= targetVersion) return
        val dest = File(backupRoot(context), "pre-migration-v$version-to-v$targetVersion")
        if (File(dest, "COMPLETE").exists() && File(dest, "hushline.db").exists()) return
        copyDbSnapshot(context, dest, "pre-migration v$version -> v$targetVersion (db schema $version, app expects $targetVersion)")
    }

    /** Creates an additional timestamped raw snapshot. Returns the snapshot folder, or null on failure. */
    @Synchronized
    fun createSnapshot(context: Context, label: String): File? {
        val safe = label.replace(Regex("[^A-Za-z0-9._-]"), "-").take(60)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        var dest = File(backupRoot(context), "$safe-$stamp")
        var n = 1
        while (dest.exists()) {
            dest = File(backupRoot(context), "$safe-$stamp-${n++}")
        }
        return copyDbSnapshot(context, dest, label)
    }

    /** Once per calendar day (on app open / listener connect / boot), keep a raw snapshot forever. */
    @Synchronized
    fun autoBackupIfDue(app: HushApp): File? {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val dest = File(backupRoot(app), "daily-$day")
        if (File(dest, "COMPLETE").exists() && File(dest, "hushline.db").exists()) {
            if (app.prefs.lastAutoBackupDay != day) {
                app.prefs.lastAutoBackupDay = day
                app.prefs.lastAutoBackupAt = File(dest, "hushline.db").lastModified()
            }
            return dest
        }
        val copied = copyDbSnapshot(app, dest, "automatic daily snapshot ($day)") ?: return null
        app.prefs.lastAutoBackupDay = day
        app.prefs.lastAutoBackupAt = copied.lastModified()
        return copied
    }

    private fun copyDbSnapshot(context: Context, dest: File, meta: String): File? {
        val dbFile = context.getDatabasePath(DB_NAME)
        if (!dbFile.exists() || dbFile.length() == 0L) return null
        return runCatching {
            if (dest.exists() && !File(dest, "COMPLETE").exists()) {
                // Partial folder from an interrupted copy: rebuild it cleanly.
                dest.deleteRecursively()
            }
            if (!dest.exists() && !dest.mkdirs()) error("Could not create backup directory")
            // Copy main DB plus WAL/SHM/journal sidecars so a WAL-mode snapshot is complete.
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                val src = File(dbFile.absolutePath + suffix)
                if (src.exists()) {
                    val out = File(dest, DB_NAME + suffix)
                    src.inputStream().use { input -> out.outputStream().use { output -> input.copyTo(output) } }
                }
            }
            val copy = File(dest, DB_NAME)
            if (!copy.exists() || copy.length() == 0L) error("Snapshot copy missing")
            // Keep a copy of settings/ranker/VIP/pause state alongside the database.
            val prefsFile = File(context.applicationInfo.dataDir, "shared_prefs/hushline.xml")
            if (prefsFile.exists()) {
                runCatching { prefsFile.copyTo(File(dest, "hushline-prefs.xml"), overwrite = true) }
            }
            val now = System.currentTimeMillis()
            File(dest, "meta.txt").writeText(
                "createdAtMs=$now\ncreatedAt=${Date(now)}\nnote=$meta\nappVersion=${com.leothefleo49.hushline.BuildConfig.VERSION_NAME}\n" +
                    "schemaVersion=${HushDatabase.DB_VERSION}\nfiles=${dest.list()?.sorted()?.joinToString(",") ?: ""}\n"
            )
            File(dest, "COMPLETE").writeText("ok\n")
            dest.setLastModified(now)
            dest
        }.getOrNull()
    }
}
