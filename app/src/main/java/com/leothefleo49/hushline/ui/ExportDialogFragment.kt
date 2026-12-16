package com.leothefleo49.hushline.ui

import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.EventExporter
import com.leothefleo49.hushline.core.ExportFormat
import java.io.File
import java.io.OutputStream

class ExportDialogFragment : DialogFragment() {

    private var format: ExportFormat = ExportFormat.JSONL
    private var since: Long = 0L
    private var countView: TextView? = null

    private val createDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val ctx = context?.applicationContext ?: return@registerForActivityResult
        val app = HushApp.get(ctx)
        val fmt = format
        val rangeSince = since
        Toast.makeText(ctx, "Exporting…", Toast.LENGTH_SHORT).show()
        app.io.execute {
            val result = runCatching {
                val events = app.db.getEventsForExport(rangeSince)
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    writeExport(ctx, fmt, events, out)
                } ?: error("Could not open the chosen file")
                events.size
            }
            app.mainHandler.post {
                result.onSuccess { n ->
                    app.prefs.lastExportAt = System.currentTimeMillis()
                    Toast.makeText(ctx, "Exported $n notification${if (n == 1) "" else "s"} as ${fmt.label}", Toast.LENGTH_LONG).show()
                    dismissAllowingStateLoss()
                }.onFailure { e ->
                    Toast.makeText(ctx, "Export failed: ${e.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val app = HushApp.get(ctx)
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_export, null)
        val rgFormat = view.findViewById<RadioGroup>(R.id.rg_format)
        val rgRange = view.findViewById<RadioGroup>(R.id.rg_range)
        val hint = view.findViewById<TextView>(R.id.tv_format_hint)
        val count = view.findViewById<TextView>(R.id.tv_export_count)
        countView = count
        val counts = HashMap<Int, Long>()

        fun rangeSince(): Long {
            val now = System.currentTimeMillis()
            return when (rgRange.checkedRadioButtonId) {
                R.id.rb_range_24h -> now - 24 * 60 * 60_000L
                R.id.rb_range_7d -> now - 7 * 24 * 60 * 60_000L
                R.id.rb_range_30d -> now - 30 * 24 * 60 * 60_000L
                else -> 0L
            }
        }

        fun currentFormat(): ExportFormat = when (rgFormat.checkedRadioButtonId) {
            R.id.rb_format_json -> ExportFormat.JSON
            R.id.rb_format_csv -> ExportFormat.CSV
            else -> ExportFormat.JSONL
        }

        fun refreshCount() {
            since = rangeSince()
            val s = since
            val key = rgRange.checkedRadioButtonId
            val c = counts[key]
            if (c != null) {
                count.text = "$c notification${if (c == 1L) "" else "s"} in this range"
            } else {
                count.text = "Counting events…"
                app.io.execute {
                    val n = runCatching { app.db.countEventsSince(s) }.getOrDefault(0L)
                    app.mainHandler.post {
                        counts[key] = n
                        if (isAdded && since == s) {
                            count.text = "$n notification${if (n == 1L) "" else "s"} in this range"
                        }
                    }
                }
            }
        }

        rgFormat.setOnCheckedChangeListener { _, _ ->
            format = currentFormat()
            hint.text = format.hint
        }
        rgRange.setOnCheckedChangeListener { _, _ -> refreshCount() }
        format = currentFormat()
        hint.text = format.hint
        refreshCount()

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setView(view)
            .create()
        view.findViewById<View>(R.id.btn_export_save).setOnClickListener {
            format = currentFormat()
            since = rangeSince()
            createDocument.launch(EventExporter.suggestedFilename(format))
        }
        view.findViewById<View>(R.id.btn_export_share).setOnClickListener {
            format = currentFormat()
            since = rangeSince()
            shareExport(app, format, since)
        }
        return dialog
    }

    private fun shareExport(app: HushApp, fmt: ExportFormat, rangeSince: Long) {
        val ctx = app
        app.io.execute {
            val result = runCatching {
                val events = app.db.getEventsForExport(rangeSince)
                val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
                val file = File(dir, EventExporter.suggestedFilename(fmt))
                file.outputStream().use { out -> writeExport(ctx, fmt, events, out) }
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                file to (uri to events.size)
            }
            app.mainHandler.post {
                result.onSuccess { (file, pair) ->
                    val (uri, n) = pair
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = fmt.mime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "Hushline notification export (${file.name})")
                        putExtra(Intent.EXTRA_TEXT, "$n notification event${if (n == 1) "" else "s"} exported from Hushline in ${fmt.label} format.")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(send, "Send Hushline export").apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { startActivity(chooser) }.onFailure {
                        Toast.makeText(ctx, "No app available to share the export", Toast.LENGTH_LONG).show()
                    }
                    app.prefs.lastExportAt = System.currentTimeMillis()
                    dismissAllowingStateLoss()
                }.onFailure { e ->
                    Toast.makeText(ctx, "Could not prepare export: ${e.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun writeExport(ctx: android.content.Context, fmt: ExportFormat, events: List<com.leothefleo49.hushline.core.LogEvent>, out: OutputStream) {
        val app = HushApp.get(ctx)
        when (fmt) {
            ExportFormat.JSONL -> EventExporter.eventsJsonlStream(events.asSequence(), out)
            ExportFormat.JSON -> EventExporter.eventsJsonStream(events, out, appVersion = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "1.0.0")
            ExportFormat.CSV -> EventExporter.eventsCsvStream(events.asSequence(), out)
        }
    }

    companion object {
        fun show(fragmentManager: androidx.fragment.app.FragmentManager) {
            if (fragmentManager.findFragmentByTag("export_dialog") != null) return
            ExportDialogFragment().show(fragmentManager, "export_dialog")
        }
    }
}
