package com.leothefleo49.hushline.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.HourBucket
import com.leothefleo49.hushline.core.Outcomes
import com.leothefleo49.hushline.core.TimingVerdict

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
fun Context.color(id: Int): Int = ContextCompat.getColor(this, id)

fun Context.themedColor(attr: Int): Int {
    val tv = android.util.TypedValue()
    theme.resolveAttribute(attr, tv, true)
    return tv.data
}

abstract class BaseActivity : AppCompatActivity() {
    protected fun applyEdgeToEdge(root: View, handleIme: Boolean = false) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
        val pLeft = root.paddingLeft
        val pRight = root.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val imeBottom = if (handleIme) insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
            v.setPadding(pLeft + bars.left, bars.top, pRight + bars.right, maxOf(bars.bottom, imeBottom))
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }
}

object SystemUi {
    fun hasNotificationAccess(context: Context): Boolean =
        runCatching { NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName) }.getOrDefault(false)

    fun hasPostPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true

    fun canPostNotifications(context: Context): Boolean =
        runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)

    fun openNotificationAccess(context: Context) {
        val intents = listOf(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
            Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
    }

    fun openAppNotificationSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
            } catch (_: Exception) {
            }
        }
    }

    fun openBatterySettings(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
            }
        }
    }
}

object Chips {
    fun style(view: TextView, text: String, bgColor: Int, textColor: Int) {
        view.text = text
        view.setTextColor(textColor)
        val d = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * view.resources.displayMetrics.density
            setColor(bgColor)
        }
        view.background = d
    }

    fun bg(context: Context, colorRes: Int): Int = ContextCompat.getColor(context, colorRes)
}

object SpinnerUtil {
    fun setup(spinner: Spinner, items: List<String>, selected: Int, onSelect: ((Int) -> Unit)? = null) {
        val ctx = spinner.context
        val adapter = ArrayAdapter(ctx, R.layout.spinner_item, items)
        adapter.setDropDownViewResource(R.layout.spinner_dropdown_item)
        spinner.adapter = adapter
        spinner.setSelection(selected.coerceIn(0, maxOf(0, items.lastIndex)), false)
        if (onSelect != null) {
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    onSelect(position)
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
    }
}

class HourChartView @JvmOverloads constructor(context: Context, attrs: android.util.AttributeSet? = null, defStyleAttr: Int = 0) : View(context, attrs, defStyleAttr) {
    private var buckets: List<HourBucket> = emptyList()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_secondary)
        textSize = 10f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val primary = ContextCompat.getColor(context, R.color.brand_primary)
    private val secondary = ContextCompat.getColor(context, R.color.brand_secondary)
    private val track = ContextCompat.getColor(context, R.color.surface_variant)

    fun setData(data: List<HourBucket>) {
        buckets = data
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val padBottom = 20f * resources.displayMetrics.density
        val padTop = 6f * resources.displayMetrics.density
        val chartH = h - padBottom - padTop
        val maxVal = (buckets.maxOfOrNull { it.total } ?: 0L).coerceAtLeast(1L)
        val byHour = IntArray(24)
        for (b in buckets) if (b.hour in 0..23) byHour[b.hour] = b.total.toInt()
        val gap = 3f * resources.displayMetrics.density
        val barW = (w - gap * 23f) / 24f
        val radius = 3f * resources.displayMetrics.density
        if (buckets.isEmpty() || buckets.all { it.total == 0L }) {
            paint.color = track
            canvas.drawRoundRect(RectF(0f, padTop + chartH - 4f * resources.displayMetrics.density, w, padTop + chartH), radius, radius, paint)
            val msg = "No notification history yet"
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(msg, w / 2f, padTop + chartH / 2f, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
            return
        }
        for (i in 0 until 24) {
            val left = i * (barW + gap)
            var bottomY = padTop + chartH
            val baseline = padTop + chartH
            val totalH = (byHour[i] / maxVal.toFloat()) * chartH
            // Track background
            paint.color = track
            canvas.drawRoundRect(RectF(left, padTop + 2f, left + barW, baseline), radius, radius, paint)
            if (byHour[i] > 0) {
                val suppressed = buckets.firstOrNull { it.hour == i }?.suppressed ?: 0L
                val quietH = (suppressed / maxVal.toFloat()) * chartH
                val deliveredH = (totalH - quietH).coerceAtLeast(2f * resources.displayMetrics.density)
                // Delivered segment at the bottom
                paint.color = primary
                canvas.drawRoundRect(RectF(left, baseline - deliveredH, left + barW, baseline), radius, radius, paint)
                // Quieted segment stacked on top
                if (quietH > 0f) {
                    paint.color = secondary
                    canvas.drawRoundRect(RectF(left, (baseline - deliveredH - quietH).coerceAtLeast(padTop), left + barW, baseline - deliveredH + 1f), radius, radius, paint)
                }
            }
        }
        val labels = listOf(0 to "0", 6 to "6", 12 to "12", 18 to "18", 23 to "23")
        textPaint.textAlign = Paint.Align.CENTER
        for ((hour, label) in labels) {
            val cx = hour * (barW + gap) + barW / 2f
            val adjusted = cx.coerceIn(12f * resources.displayMetrics.density, w - 12f * resources.displayMetrics.density)
            canvas.drawText(label, adjusted, h - 4f * resources.displayMetrics.density, textPaint)
        }
        textPaint.textAlign = Paint.Align.LEFT
    }
}

object EventChipLogic {
    fun decisionColors(context: Context, decision: String): Pair<Int, Int> {
        val bg: Int
        val fg: Int
        when (decision) {
            "ALLOWED", "RESUMED" -> { bg = R.color.status_neutral_bg; fg = R.color.status_info }
            "BREAKTHROUGH", "COOLDOWN_STARTED", "OTP_EXTRACTED", "REPLIED", "LIVE_SUMMARY" -> { bg = R.color.status_info_bg; fg = R.color.status_info }
            "BLOCKED" -> { bg = R.color.status_bad_bg; fg = R.color.status_bad }
            "DISMISSED" -> { bg = R.color.status_neutral_bg; fg = R.color.status_neutral }
            "MUTED", "REDACTED", "AUTOPILOT" -> { bg = R.color.brand_primary_container; fg = R.color.brand_on_primary_container }
            "COOLDOWN_HELD" -> { bg = R.color.status_violet_bg; fg = R.color.status_violet }
            "SNOOZED", "COMPRESSED" -> { bg = R.color.status_violet_bg; fg = R.color.status_violet }
            "ALERTED", "REMINDING" -> { bg = R.color.status_warn_bg; fg = R.color.status_warn }
            else -> { bg = R.color.status_neutral_bg; fg = R.color.status_neutral }
        }
        return ContextCompat.getColor(context, bg) to ContextCompat.getColor(context, fg)
    }

    /** Result chip shown on cards: verdict for suppressed items, outcome label otherwise. */
    fun resultChip(context: Context, event: com.leothefleo49.hushline.core.LogEvent): Triple<String, Int, Int> {
        if (event.decision == "REPLIED") {
            return when (event.outcome) {
                Outcomes.SENT -> Triple("Reply sent", ContextCompat.getColor(context, R.color.status_ok_bg), ContextCompat.getColor(context, R.color.status_ok))
                Outcomes.FAILED -> Triple("Reply failed", ContextCompat.getColor(context, R.color.status_bad_bg), ContextCompat.getColor(context, R.color.status_bad))
                else -> Triple("Sending reply…", ContextCompat.getColor(context, R.color.status_neutral_bg), ContextCompat.getColor(context, R.color.status_neutral))
            }
        }
        if (event.decision == "LIVE_SUMMARY") {
            if (event.outcome == Outcomes.FAILED) {
                return Triple("Live summary failed", ContextCompat.getColor(context, R.color.status_bad_bg), ContextCompat.getColor(context, R.color.status_bad))
            }
            if (event.outcome == Outcomes.REQUESTED) {
                return Triple("Grouping…", ContextCompat.getColor(context, R.color.status_neutral_bg), ContextCompat.getColor(context, R.color.status_neutral))
            }
            return Triple("In live summary", ContextCompat.getColor(context, R.color.status_info_bg), ContextCompat.getColor(context, R.color.status_info))
        }
        if (event.outcome == Outcomes.FAILED) {
            return Triple("Suppression failed", ContextCompat.getColor(context, R.color.status_bad_bg), ContextCompat.getColor(context, R.color.status_bad))
        }
        if (event.outcome == Outcomes.REQUESTED) {
            return Triple("Removing…", ContextCompat.getColor(context, R.color.status_neutral_bg), ContextCompat.getColor(context, R.color.status_neutral))
        }
        if (event.suppressed) {
            val v = event.verdict
            val bg: Int
            val fg: Int
            when (v.severity) {
                0 -> { bg = R.color.status_ok_bg; fg = R.color.status_ok }
                1 -> { bg = R.color.status_warn_bg; fg = R.color.status_warn }
                else -> { bg = R.color.status_bad_bg; fg = R.color.status_bad }
            }
            val label = when (v) {
                TimingVerdict.NOT_APPLICABLE -> Outcomes.label(event.outcome, event.decision)
                else -> v.label
            }
            return Triple(label, ContextCompat.getColor(context, bg), ContextCompat.getColor(context, fg))
        }
        val text = when (event.outcome) {
            Outcomes.ACTIVE -> "Reminding"
            Outcomes.STOPPED -> "Reminder stopped"
            Outcomes.EXTRACTED -> "Code card posted"
            Outcomes.NO_CODE -> "No code found"
            else -> when (event.decision) {
                "BREAKTHROUGH" -> "Delivered urgently"
                "COOLDOWN_STARTED" -> "First one allowed"
                "ALERTED" -> "Alert posted"
                else -> if (event.userAction == "OPENED") "Opened" else if (event.userAction == "DISMISSED") "Dismissed by you" else "Delivered"
            }
        }
        val bg = if (event.outcome == Outcomes.VISIBLE || event.outcome == Outcomes.EXTRACTED || event.outcome == Outcomes.ACTIVE) {
            R.color.status_info_bg
        } else R.color.status_neutral_bg
        val fg = if (bg == R.color.status_info_bg) R.color.status_info else R.color.status_neutral
        return Triple(text, ContextCompat.getColor(context, bg), ContextCompat.getColor(context, fg))
    }
}

fun TextView.setTextColorRes(colorRes: Int) = setTextColor(ContextCompat.getColor(context, colorRes))
