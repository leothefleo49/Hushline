package com.leothefleo49.hushline.ui

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputLayout
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.ActionType
import com.leothefleo49.hushline.core.ConditionSet
import com.leothefleo49.hushline.core.DeviceCondition
import com.leothefleo49.hushline.core.Format
import com.leothefleo49.hushline.core.KeywordMode
import com.leothefleo49.hushline.core.NetworkCondition
import com.leothefleo49.hushline.core.NotificationType
import com.leothefleo49.hushline.core.OngoingMode
import com.leothefleo49.hushline.core.Rule
import com.leothefleo49.hushline.core.RuleAction
import com.leothefleo49.hushline.core.RuleEngine
import com.leothefleo49.hushline.core.TimeCondition
import com.leothefleo49.hushline.core.Tri
import com.leothefleo49.hushline.core.ruleFromJson
import com.leothefleo49.hushline.core.toJson
import com.leothefleo49.hushline.service.DeviceContextProvider
import org.json.JSONObject
import java.util.Locale

class RuleEditorActivity : BaseActivity() {

    private lateinit var app: HushApp
    private var editingId = 0L
    private var original: Rule? = null
    private var selectedPackages = mutableListOf<String>()
    private var excludedPackages = mutableListOf<String>()
    private val selectedTypes = linkedSetOf<NotificationType>()
    private var startMinute = 22 * 60
    private var endMinute = 7 * 60
    private var currentAction: ActionType = ActionType.MUTE
    private var customSoundUri: String = ""
    private var customSoundName: String = ""
    private var pendingContextFill: String = "wifi"

    private val soundPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = if (Build.VERSION.SDK_INT >= 33) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI) as? Uri
            }
            if (uri != null) {
                customSoundUri = uri.toString()
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                customSoundName = runCatching { RingtoneManager.getRingtone(this, uri)?.getTitle(this) }.getOrNull()
                    ?.toString()?.takeIf { it.isNotBlank() } ?: "Custom sound"
                updateCustomSoundUi()
            } else {
                Toast.makeText(this, "No sound selected — keeping the previous selection", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            Toast.makeText(this, "Location permission is only needed to read the current Wi-Fi name or fill your current location.", Toast.LENGTH_LONG).show()
        } else {
            fillCurrentContext(pendingContextFill)
        }
    }

    private lateinit var etName: EditText
    private lateinit var swEnabled: MaterialSwitch
    private lateinit var tvAppsSummary: TextView
    private lateinit var tvExcludedSummary: TextView
    private lateinit var tvTypesSummary: TextView
    private lateinit var etInclude: EditText
    private lateinit var etExclude: EditText
    private lateinit var etSender: EditText
    private lateinit var etRegex: EditText
    private lateinit var tilRegex: TextInputLayout
    private lateinit var tilMinutes: TextInputLayout
    private lateinit var etMinutes: EditText
    private lateinit var spKeywordMode: Spinner
    private lateinit var spOngoing: Spinner
    private lateinit var spMinUrgency: Spinner
    private lateinit var spMinImportance: Spinner
    private lateinit var spPromo: Spinner
    private lateinit var spMinHuman: Spinner
    private lateinit var spMinTransactional: Spinner
    private lateinit var spScreen: Spinner
    private lateinit var spPower: Spinner
    private lateinit var spHeadphones: Spinner
    private lateinit var spNetwork: Spinner
    private lateinit var spAction: Spinner
    private lateinit var spSound: Spinner
    private lateinit var rgGroup: RadioGroup
    private lateinit var swSchedule: MaterialSwitch
    private lateinit var scheduleFields: View
    private lateinit var btnStartTime: MaterialButton
    private lateinit var btnEndTime: MaterialButton
    private lateinit var tvScheduleError: TextView
    private lateinit var cbRedactTitle: CheckBox
    private lateinit var cbMirror: CheckBox
    private lateinit var cbUrgent: CheckBox
    private lateinit var tvActionBlurb: TextView
    private lateinit var soundWrap: View
    private lateinit var tilReply: TextInputLayout
    private lateinit var etReplyText: EditText
    private lateinit var customSoundRow: View
    private lateinit var tvCustomSound: TextView
    private lateinit var cbSummaryKeep: CheckBox
    private lateinit var etWifiSsid: EditText
    private lateinit var etAudioDevice: EditText
    private lateinit var etLatitude: EditText
    private lateinit var etLongitude: EditText
    private lateinit var etRadius: EditText
    private lateinit var tvWifiHint: TextView
    private lateinit var tvAudioHint: TextView
    private lateinit var daysChips: List<com.google.android.material.chip.Chip>

    private val keywordLabels = listOf("Match any keyword", "Match all keywords")
    private val ongoingLabels = listOf("Skip ongoing notifications (recommended)", "Only ongoing notifications", "Match ongoing too")
    private val urgencyLabels = listOf("Any urgency", "Urgency ≥ 30%", "Urgency ≥ 55%", "Urgency ≥ 75%")
    private val urgencyValues = listOf<Float?>(null, 0.30f, 0.55f, 0.75f)
    private val importanceLabels = listOf("Any importance", "Importance ≥ 40%", "Importance ≥ 65%", "Importance ≥ 80%")
    private val importanceValues = listOf<Float?>(null, 0.40f, 0.65f, 0.80f)
    private val promoLabels = listOf("Any promo level", "Promo ≥ 60% (marketing)", "Low promo ≤ 35%")
    private val humanLabels = listOf("Any human signal", "Human ≥ 60%", "Human ≥ 80%")
    private val humanValues = listOf<Float?>(null, 0.60f, 0.80f)
    private val transactionalLabels = listOf("Any transactional signal", "Transactional ≥ 60%", "Transactional ≥ 80%")
    private val transactionalValues = listOf<Float?>(null, 0.60f, 0.80f)
    private val triLabels = listOf("Any", "Yes", "No")
    private val screenLabels = listOf("Any", "Screen on", "Screen off")
    private val powerLabels = listOf("Any", "Charging", "On battery")
    private val headphoneLabels = listOf("Any", "Connected", "Not connected")
    private val networkLabels = listOf("Any network", "Wi-Fi", "Cellular", "Offline", "Other (Ethernet/VPN)")
    private val soundLabels = listOf("Alarm tone", "Notification chime", "Silent popup", "Custom sound")
    private val soundValues = listOf("alarm", "chime", "silent", "custom")
    private val actionLabels = listOf(
        "Block instantly", "Auto-dismiss", "Mute (silent copy)", "Redact content",
        "Snooze", "Compress & batch digest", "Cooldown repeats",
        "Custom alert", "Remind me repeatedly", "Auto-reply (quick reply)",
        "Live summary group (counts & types)", "Extract verification code",
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_rule_editor)
        applyEdgeToEdge(findViewById(R.id.root), handleIme = true)
        app = HushApp.get(this)
        bindViews()

        editingId = intent.getLongExtra(EXTRA_RULE_ID, 0L)
        val prefill = intent.getStringExtra(EXTRA_PREFILL)
        val rule: Rule = when {
            editingId > 0L -> app.ruleStore.rules.firstOrNull { it.id == editingId }
                ?: app.db.getRule(editingId)
                ?: Rule(name = "", createdAt = 0L)
            !prefill.isNullOrBlank() -> runCatching { ruleFromJson(JSONObject(prefill)) }.getOrDefault(Rule(name = ""))
            else -> Rule(name = "", enabled = true, conditions = ConditionSet(), action = RuleAction(type = ActionType.MUTE, minutes = 60))
        }
        original = rule.takeIf { it.id > 0L }

        findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar).apply {
            title = if (editingId > 0L) "Edit rule" else "New rule"
            setNavigationOnClickListener { finish() }
        }

        supportFragmentManager.setFragmentResultListener("apps_result", this) { _, bundle: Bundle ->
            selectedPackages = (bundle.getStringArrayList(AppPickerDialogFragment.KEY_SELECTED) ?: arrayListOf()).toMutableList()
            updateSummaries()
        }
        supportFragmentManager.setFragmentResultListener("excluded_result", this) { _, bundle: Bundle ->
            excludedPackages = (bundle.getStringArrayList(AppPickerDialogFragment.KEY_SELECTED) ?: arrayListOf()).toMutableList()
            updateSummaries()
        }

        setupSpinners()
        wireListeners()
        populate(rule)
    }

    private fun bindViews() {
        etName = findViewById(R.id.et_name)
        swEnabled = findViewById(R.id.sw_enabled)
        tvAppsSummary = findViewById(R.id.tv_apps_summary)
        tvExcludedSummary = findViewById(R.id.tv_excluded_summary)
        tvTypesSummary = findViewById(R.id.tv_types_summary)
        etInclude = findViewById(R.id.et_include)
        etExclude = findViewById(R.id.et_exclude)
        etSender = findViewById(R.id.et_sender)
        etRegex = findViewById(R.id.et_regex)
        tilRegex = findViewById(R.id.til_regex)
        tilMinutes = findViewById(R.id.til_minutes)
        etMinutes = findViewById(R.id.et_minutes)
        spKeywordMode = findViewById(R.id.sp_keyword_mode)
        spOngoing = findViewById(R.id.sp_ongoing)
        spMinUrgency = findViewById(R.id.sp_min_urgency)
        spMinImportance = findViewById(R.id.sp_min_importance)
        spPromo = findViewById(R.id.sp_promo)
        spMinHuman = findViewById(R.id.sp_min_human)
        spMinTransactional = findViewById(R.id.sp_min_transactional)
        spScreen = findViewById(R.id.sp_screen)
        spPower = findViewById(R.id.sp_power)
        spHeadphones = findViewById(R.id.sp_headphones)
        spNetwork = findViewById(R.id.sp_network)
        spAction = findViewById(R.id.sp_action)
        spSound = findViewById(R.id.sp_sound)
        rgGroup = findViewById(R.id.rg_group)
        swSchedule = findViewById(R.id.sw_schedule)
        scheduleFields = findViewById(R.id.schedule_fields)
        btnStartTime = findViewById(R.id.btn_start_time)
        btnEndTime = findViewById(R.id.btn_end_time)
        tvScheduleError = findViewById(R.id.tv_schedule_error)
        cbRedactTitle = findViewById(R.id.cb_redact_title)
        cbMirror = findViewById(R.id.cb_mirror)
        cbUrgent = findViewById(R.id.cb_urgent)
        tvActionBlurb = findViewById(R.id.tv_action_blurb)
        soundWrap = findViewById(R.id.sound_wrap)
        tilReply = findViewById(R.id.til_reply)
        etReplyText = findViewById(R.id.et_reply_text)
        customSoundRow = findViewById(R.id.custom_sound_row)
        tvCustomSound = findViewById(R.id.tv_custom_sound)
        cbSummaryKeep = findViewById(R.id.cb_summary_keep)
        etWifiSsid = findViewById(R.id.et_wifi_ssid)
        etAudioDevice = findViewById(R.id.et_audio_device)
        etLatitude = findViewById(R.id.et_latitude)
        etLongitude = findViewById(R.id.et_longitude)
        etRadius = findViewById(R.id.et_radius)
        tvWifiHint = findViewById(R.id.tv_wifi_hint)
        tvAudioHint = findViewById(R.id.tv_audio_hint)
        daysChips = listOf(
            R.id.chip_mon, R.id.chip_tue, R.id.chip_wed, R.id.chip_thu,
            R.id.chip_fri, R.id.chip_sat, R.id.chip_sun,
        ).map { findViewById(it) }
    }

    private fun setupSpinners() {
        SpinnerUtil.setup(spKeywordMode, keywordLabels, 0)
        SpinnerUtil.setup(spOngoing, ongoingLabels, 0)
        SpinnerUtil.setup(spMinUrgency, urgencyLabels, 0)
        SpinnerUtil.setup(spMinImportance, importanceLabels, 0)
        SpinnerUtil.setup(spPromo, promoLabels, 0)
        SpinnerUtil.setup(spMinHuman, humanLabels, 0)
        SpinnerUtil.setup(spMinTransactional, transactionalLabels, 0)
        SpinnerUtil.setup(spScreen, screenLabels, 0)
        SpinnerUtil.setup(spPower, powerLabels, 0)
        SpinnerUtil.setup(spHeadphones, headphoneLabels, 0)
        SpinnerUtil.setup(spNetwork, networkLabels, 0)
        SpinnerUtil.setup(spSound, soundLabels, 0) { updateCustomSoundUi() }
        SpinnerUtil.setup(spAction, actionLabels, ActionType.entries.indexOf(ActionType.MUTE)) { pos ->
            val newAction = ActionType.entries.getOrElse(pos) { ActionType.MUTE }
            if (newAction != currentAction) {
                currentAction = newAction
                if (needsMinutes(newAction)) etMinutes.setText(defaultMinutes(newAction).toString())
                updateActionUi()
            }
        }
    }

    private fun wireListeners() {
        findViewById<View>(R.id.btn_pick_apps).setOnClickListener {
            AppPickerDialogFragment.newInstance("Apps to watch", selectedPackages, "apps_result")
                .show(supportFragmentManager, "app_picker_apps")
        }
        findViewById<View>(R.id.btn_pick_excluded).setOnClickListener {
            AppPickerDialogFragment.newInstance("Apps to never match", excludedPackages, "excluded_result")
                .show(supportFragmentManager, "app_picker_excluded")
        }
        findViewById<View>(R.id.btn_pick_types).setOnClickListener { pickTypes() }

        findViewById<View>(R.id.btn_pick_sound).setOnClickListener {
            val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Pick an alert sound")
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false)
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                val existing = customSoundUri.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existing)
            }
            runCatching { soundPicker.launch(intent) }.onFailure {
                Toast.makeText(this, "No system sound picker is available on this device", Toast.LENGTH_LONG).show()
            }
        }
        cbSummaryKeep.setOnCheckedChangeListener { _, _ -> updateActionUi() }
        findViewById<View>(R.id.btn_use_wifi).setOnClickListener { ensureLocationPermission("wifi") }
        findViewById<View>(R.id.btn_use_location).setOnClickListener { ensureLocationPermission("location") }
        findViewById<View>(R.id.btn_use_audio).setOnClickListener { fillCurrentAudio() }

        swSchedule.setOnCheckedChangeListener { _, checked ->
            scheduleFields.visibility = if (checked) View.VISIBLE else View.GONE
            updateActionUi()
        }
        btnStartTime.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                startMinute = h * 60 + m
                updateTimeButtons()
            }, startMinute / 60, startMinute % 60, true).show()
        }
        btnEndTime.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                endMinute = h * 60 + m
                updateTimeButtons()
            }, endMinute / 60, endMinute % 60, true).show()
        }
        findViewById<View>(R.id.btn_save).setOnClickListener { saveRule() }
        findViewById<View>(R.id.btn_delete).setOnClickListener { confirmDelete() }
    }

    private fun populate(rule: Rule) {
        val c = rule.conditions
        etName.setText(rule.name)
        swEnabled.isChecked = rule.enabled
        selectedPackages = c.packages.toMutableList()
        excludedPackages = c.excludePackages.toMutableList()
        selectedTypes.clear()
        selectedTypes.addAll(c.types)
        etInclude.setText(c.includeKeywords.joinToString(", "))
        etExclude.setText(c.excludeKeywords.joinToString(", "))
        etSender.setText(c.senderText)
        etRegex.setText(c.regex)
        spKeywordMode.setSelection(if (c.keywordMode == KeywordMode.ALL) 1 else 0, false)
        spOngoing.setSelection(c.ongoing.ordinal.coerceIn(0, ongoingLabels.lastIndex), false)
        spMinUrgency.setSelection(closestIndex(urgencyValues, c.minUrgency), false)
        spMinImportance.setSelection(closestIndex(importanceValues, c.minImportance), false)
        spPromo.setSelection(if (c.minPromo != null) 1 else if (c.maxPromo != null) 2 else 0, false)
        spMinHuman.setSelection(closestIndex(humanValues, c.minHuman), false)
        spMinTransactional.setSelection(closestIndex(transactionalValues, c.minTransactional), false)
        spScreen.setSelection(c.device.screenOn.ordinal.coerceIn(0, 2), false)
        spPower.setSelection(c.device.charging.ordinal.coerceIn(0, 2), false)
        spHeadphones.setSelection(c.device.headphones.ordinal.coerceIn(0, 2), false)
        spNetwork.setSelection(c.device.network.ordinal.coerceIn(0, networkLabels.lastIndex), false)
        etWifiSsid.setText(c.device.wifiSsid)
        etAudioDevice.setText(c.device.audioDeviceName)
        etLatitude.setText(c.device.latitude?.toString() ?: "")
        etLongitude.setText(c.device.longitude?.toString() ?: "")
        etRadius.setText(c.device.radiusMeters.toString())

        val tc = c.time
        swSchedule.isChecked = tc != null && tc.enabled
        scheduleFields.visibility = if (swSchedule.isChecked) View.VISIBLE else View.GONE
        if (tc != null) {
            startMinute = tc.startMinute
            endMinute = tc.endMinute
            daysChips.forEachIndexed { i, chip -> chip.isChecked = (tc.daysMask and (1 shl i)) != 0 }
        } else {
            daysChips.forEach { it.isChecked = true }
        }
        updateTimeButtons()

        when (c.groupChat) {
            Tri.YES -> rgGroup.check(R.id.rb_group_only)
            Tri.NO -> rgGroup.check(R.id.rb_group_not)
            Tri.ANY -> rgGroup.check(R.id.rb_group_any)
        }

        currentAction = rule.action.type
        spAction.setSelection(ActionType.entries.indexOf(currentAction).coerceAtLeast(0), false)
        customSoundUri = ""
        customSoundName = ""
        val soundValue = rule.action.alertSound
        if (soundValue.startsWith("custom:")) {
            customSoundUri = soundValue.removePrefix("custom:")
            customSoundName = runCatching {
                RingtoneManager.getRingtone(this, Uri.parse(customSoundUri))?.getTitle(this)?.toString()
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Custom sound"
            spSound.setSelection(3, false)
        } else {
            spSound.setSelection(soundValues.indexOf(soundValue).coerceIn(0, 2), false)
        }
        tilReply.error = null
        etReplyText.setText(rule.action.replyText)
        cbRedactTitle.isChecked = rule.action.redactTitle
        cbMirror.isChecked = rule.action.mirror
        cbUrgent.isChecked = rule.action.urgentBreakthrough
        cbSummaryKeep.isChecked = rule.action.summaryKeepOriginals
        etMinutes.setText(if (needsMinutes(currentAction)) rule.action.minutes.toString() else "")
        updateActionUi()
        updateCustomSoundUi()
        updateSummaries()

        findViewById<View>(R.id.btn_delete).visibility = if (editingId > 0L) View.VISIBLE else View.GONE
    }

    private fun updateSummaries() {
        tvAppsSummary.text = if (selectedPackages.isEmpty()) "Any app" else selectedPackages.joinToString(", ") { app.appInfo.label(it) }
        tvExcludedSummary.text = if (excludedPackages.isEmpty()) "No excluded apps" else "Never from: " + excludedPackages.joinToString(", ") { app.appInfo.label(it) }
        tvTypesSummary.text = if (selectedTypes.isEmpty()) "Any type" else selectedTypes.joinToString(", ") { it.label }
    }

    private fun updateTimeButtons() {
        btnStartTime.text = "Start ${Format.timeLabel(startMinute)}"
        btnEndTime.text = "End ${Format.timeLabel(endMinute)}"
    }

    private fun needsMinutes(type: ActionType): Boolean =
        type in setOf(ActionType.SNOOZE, ActionType.DIGEST, ActionType.COOLDOWN, ActionType.REMIND)

    private fun defaultMinutes(type: ActionType): Int = when (type) {
        ActionType.COOLDOWN -> 15
        ActionType.REMIND -> 5
        else -> 60
    }

    private fun updateActionUi() {
        val type = currentAction
        tvActionBlurb.text = when (type) {
            ActionType.BLOCK -> "Remove instantly. Nothing is shown in the shade; the event stays restorable in history."
            ActionType.DISMISS -> "Auto-dismiss quietly. Nothing is shown; the event stays restorable in history."
            ActionType.MUTE -> "Remove the alerting original and leave a silent copy in the shade. Tapping the copy opens the app and teaches your model."
            ActionType.REDACT -> "Remove the original and leave a silent copy with the content hidden. Choose below whether the title is hidden too."
            ActionType.SNOOZE -> "Hide it now and let Android bring the original notification back after a delay."
            ActionType.COOLDOWN -> "Let the first notification in each app/chat alert, then suppress repeats for the window. Choose below whether repeats leave silent copies."
            ActionType.DIGEST -> "Hold matching notifications and deliver one batched summary digest. " +
                if (swSchedule.isChecked) "Set minutes to 0 to release when the schedule window ends." else "Minutes after the first held item; 0 falls back to 60 minutes because no schedule is enabled."
            ActionType.ALERT -> "Post a high-priority Hushline alert with the chosen sound. The original notification is left untouched."
            ActionType.REMIND -> "Post a high-priority Hushline alert and repeat it until you open or dismiss the alert, or the original notification is opened or swiped."
            ActionType.AUTO_REPLY -> "Send your reply through the source app's own direct-reply action (RemoteInput). No SMS permission is used and the original notification stays in your shade. If a notification has no direct-reply action, nothing is sent and the log says so. Test it on a trusted contact first."
            ActionType.LIVE_SUMMARY -> "Collect matching notifications into one silent, live grouped card that shows how many arrived, when, and which types. Tap the card to open the filtered list in Hushline, where you can read each item or Clear the summary. Narrow it down with any type, importance, app, keyword, schedule, or context conditions above."
            ActionType.EXTRACT_OTP -> "Leave the original alone and post a silent Hushline card with the verification code. Tap the card to copy the code. Codes are never written to the log."
        }
        val showMinutes = needsMinutes(type)
        tilMinutes.visibility = if (showMinutes) View.VISIBLE else View.GONE
        tilMinutes.hint = when (type) {
            ActionType.SNOOZE -> "Snooze for minutes (1–10080)"
            ActionType.DIGEST -> "Digest delay in minutes (0–10080; 0 = schedule end)"
            ActionType.COOLDOWN -> "Cooldown window in minutes (1–10080)"
            ActionType.REMIND -> "Repeat every minutes (1–1440)"
            else -> "Minutes"
        }
        soundWrap.visibility = if (type == ActionType.ALERT || type == ActionType.REMIND) View.VISIBLE else View.GONE
        tilReply.visibility = if (type == ActionType.AUTO_REPLY) View.VISIBLE else View.GONE
        cbSummaryKeep.visibility = if (type == ActionType.LIVE_SUMMARY) View.VISIBLE else View.GONE
        cbRedactTitle.visibility = if (type == ActionType.REDACT) View.VISIBLE else View.GONE
        cbMirror.visibility = if (type == ActionType.COOLDOWN) View.VISIBLE else View.GONE
        cbUrgent.visibility = if (ActionType.isSuppress(type) || (type == ActionType.LIVE_SUMMARY && !cbSummaryKeep.isChecked)) View.VISIBLE else View.GONE
        updateCustomSoundUi()
    }

    private fun updateCustomSoundUi() {
        val alerting = currentAction == ActionType.ALERT || currentAction == ActionType.REMIND
        val custom = alerting && spSound.selectedItemPosition == 3
        customSoundRow.visibility = if (custom) View.VISIBLE else View.GONE
        tvCustomSound.text = if (customSoundUri.isBlank()) "No sound picked yet"
        else "Picked: ${customSoundName.ifBlank { "Custom sound" }}"
    }

    private fun ensureLocationPermission(fill: String) {
        pendingContextFill = fill
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) {
            fillCurrentContext(fill)
        } else {
            val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.NEARBY_WIFI_DEVICES
            locationPermissionLauncher.launch(perms.toTypedArray())
        }
    }

    private fun fillCurrentContext(kind: String) {
        val ctx = DeviceContextProvider.readExtendedNow(this)
        when (kind) {
            "wifi" -> {
                if (ctx.wifiSsid.isNotBlank()) {
                    etWifiSsid.setText(ctx.wifiSsid)
                    tvWifiHint.text = "Current Wi-Fi: ${ctx.wifiSsid}"
                } else {
                    tvWifiHint.text = "Wi-Fi name unavailable. Make sure Wi-Fi is connected and location services are on."
                    Toast.makeText(this, "Couldn't read the current Wi-Fi name. On Android 13+, nearby Wi-Fi permission may also be required.", Toast.LENGTH_LONG).show()
                }
            }
            "location" -> {
                if (ctx.latitude != null && ctx.longitude != null) {
                    etLatitude.setText(String.format(Locale.US, "%.6f", ctx.latitude))
                    etLongitude.setText(String.format(Locale.US, "%.6f", ctx.longitude))
                    if (etRadius.text.isNullOrBlank()) etRadius.setText("200")
                    Toast.makeText(this, "Captured current location (based on the latest system fix)", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "No recent location fix. Open Maps or a location app once, then try again.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun fillCurrentAudio() {
        val ctx = DeviceContextProvider.readExtendedNow(this)
        val names = ctx.audioDeviceName
        if (names.isBlank()) {
            tvAudioHint.text = "No headphones, headset, or Bluetooth audio output currently connected."
            Toast.makeText(this, "No connected headphones or audio output found", Toast.LENGTH_SHORT).show()
        } else {
            val first = names.split(" | ").firstOrNull()?.trim().orEmpty()
            if (first.isNotBlank()) etAudioDevice.setText(first)
            tvAudioHint.text = "Connected: $names"
        }
    }

    private fun pickTypes() {
        val types = NotificationType.entries
        val labels = types.map { it.label }.toTypedArray()
        val checked = BooleanArray(types.size) { types[it] in selectedTypes }
        MaterialAlertDialogBuilder(this)
            .setTitle("Notification types")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                if (isChecked) selectedTypes.add(types[which]) else selectedTypes.remove(types[which])
            }
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Clear") { _, _ ->
                selectedTypes.clear()
                updateSummaries()
            }
            .setPositiveButton("Apply") { _, _ -> updateSummaries() }
            .show()
    }

    private fun closestIndex(values: List<Float?>, value: Float?): Int {
        if (value == null) return 0
        var best = 0
        var bestDiff = Float.MAX_VALUE
        values.forEachIndexed { i, v ->
            if (v != null) {
                val d = kotlin.math.abs(v - value)
                if (d < bestDiff) { bestDiff = d; best = i }
            }
        }
        return best
    }

    private fun selectedTri(spinner: Spinner): Tri = when (spinner.selectedItemPosition) {
        1 -> Tri.YES
        2 -> Tri.NO
        else -> Tri.ANY
    }

    private fun saveRule() {
        tilRegex.error = null
        val name = etName.text.toString().trim()
        if (name.isBlank()) {
            findViewById<TextInputLayout>(R.id.til_name).error = "Give this rule a name"
            Toast.makeText(this, "Give this rule a name first", Toast.LENGTH_SHORT).show()
            return
        }
        findViewById<TextInputLayout>(R.id.til_name).error = null

        val regex = etRegex.text.toString().trim()
        if (regex.isNotBlank()) {
            val compiled = runCatching { Regex(regex) }
            if (compiled.isFailure) {
                tilRegex.error = "Invalid regular expression: ${compiled.exceptionOrNull()?.message?.take(80) ?: "syntax error"}"
                return
            }
        }

        val time: TimeCondition? = if (swSchedule.isChecked) {
            var mask = 0
            daysChips.forEachIndexed { i, chip -> if (chip.isChecked) mask = mask or (1 shl i) }
            if (mask == 0) {
                tvScheduleError.visibility = View.VISIBLE
                Toast.makeText(this, "Pick at least one day for the schedule", Toast.LENGTH_SHORT).show()
                return
            }
            tvScheduleError.visibility = View.GONE
            TimeCondition(enabled = true, startMinute = startMinute, endMinute = endMinute, daysMask = mask)
        } else null

        val promoMin: Float?
        val promoMax: Float?
        when (spPromo.selectedItemPosition) {
            1 -> { promoMin = 0.60f; promoMax = null }
            2 -> { promoMin = null; promoMax = 0.35f }
            else -> { promoMin = null; promoMax = null }
        }

        val latText = etLatitude.text.toString().trim()
        val lonText = etLongitude.text.toString().trim()
        var latitude: Double? = null
        var longitude: Double? = null
        if (latText.isNotBlank() || lonText.isNotBlank()) {
            val lat = latText.toDoubleOrNull()
            val lon = lonText.toDoubleOrNull()
            if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                Toast.makeText(this, "Enter both latitude (−90 to 90) and longitude (−180 to 180), or clear both to ignore location.", Toast.LENGTH_LONG).show()
                return
            }
            latitude = lat
            longitude = lon
        }
        val radius = (etRadius.text.toString().trim().toIntOrNull() ?: 200).coerceIn(20, 50_000)

        val conditions = ConditionSet(
            packages = selectedPackages.distinct(),
            excludePackages = excludedPackages.distinct(),
            includeKeywords = RuleEngine.splitCsv(etInclude.text.toString()),
            keywordMode = if (spKeywordMode.selectedItemPosition == 1) KeywordMode.ALL else KeywordMode.ANY,
            excludeKeywords = RuleEngine.splitCsv(etExclude.text.toString()),
            senderText = etSender.text.toString().trim(),
            regex = regex,
            types = selectedTypes.toSet(),
            groupChat = when (rgGroup.checkedRadioButtonId) {
                R.id.rb_group_only -> Tri.YES
                R.id.rb_group_not -> Tri.NO
                else -> Tri.ANY
            },
            ongoing = OngoingMode.entries.getOrElse(spOngoing.selectedItemPosition) { OngoingMode.SKIP },
            minUrgency = urgencyValues.getOrElse(spMinUrgency.selectedItemPosition) { null },
            minImportance = importanceValues.getOrElse(spMinImportance.selectedItemPosition) { null },
            minPromo = promoMin,
            maxPromo = promoMax,
            minHuman = humanValues.getOrElse(spMinHuman.selectedItemPosition) { null },
            minTransactional = transactionalValues.getOrElse(spMinTransactional.selectedItemPosition) { null },
            time = time,
            device = DeviceCondition(
                screenOn = selectedTri(spScreen),
                charging = selectedTri(spPower),
                headphones = selectedTri(spHeadphones),
                network = NetworkCondition.entries.getOrElse(spNetwork.selectedItemPosition) { NetworkCondition.ANY },
                wifiSsid = etWifiSsid.text.toString().trim(),
                audioDeviceName = etAudioDevice.text.toString().trim(),
                latitude = latitude,
                longitude = longitude,
                radiusMeters = radius,
            ),
        )
        if (conditions.isEmpty) {
            Toast.makeText(this, "Add at least one condition (app, keyword, type, group, smart filter, schedule, or context) so this rule doesn't match every notification.", Toast.LENGTH_LONG).show()
            return
        }

        val minutesText = etMinutes.text.toString().trim()
        val parsedMinutes = minutesText.toIntOrNull()
        val type = currentAction
        var minutes = 60
        if (needsMinutes(type)) {
            if (parsedMinutes == null) {
                if (minutesText.isNotBlank()) {
                    tilMinutes.error = "Enter a whole number of minutes"
                    return
                }
                minutes = defaultMinutes(type)
            } else {
                minutes = parsedMinutes
            }
            minutes = when (type) {
                ActionType.DIGEST -> minutes.coerceIn(0, 10080)
                ActionType.REMIND -> minutes.coerceIn(1, 1440)
                else -> minutes.coerceIn(1, 10080)
            }
            tilMinutes.error = null
        }

        var reply = ""
        tilReply.error = null
        if (type == ActionType.AUTO_REPLY) {
            reply = etReplyText.text.toString().trim()
            if (reply.isBlank()) {
                tilReply.error = "Write the quick reply text to send"
                Toast.makeText(this, "Enter the auto-reply text first", Toast.LENGTH_SHORT).show()
                return
            }
        }

        val alerting = type == ActionType.ALERT || type == ActionType.REMIND
        val soundChoice = if (alerting) soundValues.getOrElse(spSound.selectedItemPosition) { "alarm" } else "alarm"
        val sound = if (soundChoice == "custom") {
            if (customSoundUri.isBlank()) {
                Toast.makeText(this, "Pick a custom sound, or choose Alarm tone / Chime / Silent popup.", Toast.LENGTH_LONG).show()
                return
            }
            "custom:$customSoundUri"
        } else soundChoice

        val action = RuleAction(
            type = type,
            minutes = minutes,
            mirror = if (type == ActionType.COOLDOWN) cbMirror.isChecked else false,
            redactTitle = type == ActionType.REDACT && cbRedactTitle.isChecked,
            urgentBreakthrough = ActionType.isSuppress(type) && cbUrgent.isChecked,
            alertSound = sound,
            replyText = if (type == ActionType.AUTO_REPLY) reply else "",
            summaryKeepOriginals = type == ActionType.LIVE_SUMMARY && cbSummaryKeep.isChecked,
        )
        val base = original
        val saved = Rule(
            id = editingId,
            name = name,
            enabled = swEnabled.isChecked,
            conditions = conditions,
            action = action,
            createdAt = base?.createdAt ?: 0L,
            triggerCount = base?.triggerCount ?: 0L,
            lastTriggeredAt = base?.lastTriggeredAt ?: 0L,
            priority = base?.priority ?: 0,
        )
        runCatching { app.ruleStore.save(saved) }
            .onSuccess {
                Toast.makeText(this, if (editingId > 0L) "Rule updated" else "Rule saved", Toast.LENGTH_SHORT).show()
                finish()
            }
            .onFailure { Toast.makeText(this, "Could not save rule: ${it.message ?: "database error"}", Toast.LENGTH_LONG).show() }
    }

    private fun confirmDelete() {
        if (editingId <= 0L) return
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete this rule?")
            .setMessage("It will stop running immediately. Your notification log is kept.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                app.ruleStore.delete(editingId)
                Toast.makeText(this, "Rule deleted", Toast.LENGTH_SHORT).show()
                finish()
            }
            .show()
    }

    companion object {
        const val EXTRA_RULE_ID = "rule_id"
        const val EXTRA_PREFILL = "prefill_rule"

        fun newRuleIntent(context: Context): Intent = Intent(context, RuleEditorActivity::class.java)

        fun editIntent(context: Context, ruleId: Long): Intent =
            Intent(context, RuleEditorActivity::class.java).putExtra(EXTRA_RULE_ID, ruleId)

        fun prefillIntent(context: Context, rule: Rule): Intent =
            Intent(context, RuleEditorActivity::class.java).putExtra(EXTRA_PREFILL, rule.toJson().toString())
    }
}
