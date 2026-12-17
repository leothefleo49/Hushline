package com.leothefleo49.hushline.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentTransaction
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.leothefleo49.hushline.ChangeBus
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.service.DigestManager
import com.leothefleo49.hushline.service.LiveSummaryManager
import com.leothefleo49.hushline.service.MirrorPoster
import com.leothefleo49.hushline.service.NotificationChannels
import com.leothefleo49.hushline.service.ReminderManager

class MainActivity : BaseActivity() {

    private lateinit var bottomNav: BottomNavigationView
    private var currentTab: Int = R.id.nav_today
    private var pendingOpenEvent: Long = 0L

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            android.widget.Toast.makeText(this, "You can still use Hushline, but silent copies, digests and alerts need notification permission.", android.widget.Toast.LENGTH_LONG).show()
        }
        ChangeBus.notifyChanged()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyEdgeToEdge(findViewById(R.id.root))
        runCatching { NotificationChannels.ensure(this) }
        bottomNav = findViewById(R.id.bottom_nav)

        if (savedInstanceState == null) {
            val rules = RulesFragment()
            val log = LogFragment()
            val insights = InsightsFragment()
            val settings = SettingsFragment()
            supportFragmentManager.beginTransaction().setReorderingAllowed(true).apply {
                add(R.id.fragment_container, HomeFragment(), TAG_HOME)
                add(R.id.fragment_container, rules, TAG_RULES).hide(rules)
                add(R.id.fragment_container, log, TAG_LOG).hide(log)
                add(R.id.fragment_container, insights, TAG_INSIGHTS).hide(insights)
                add(R.id.fragment_container, settings, TAG_SETTINGS).hide(settings)
            }.commitNow()
            currentTab = R.id.nav_today
        } else {
            currentTab = savedInstanceState.getInt(KEY_TAB, R.id.nav_today)
        }

        bottomNav.selectedItemId = currentTab
        bottomNav.setOnItemSelectedListener { item ->
            switchTab(item.itemId)
            true
        }
        ensureVisibleFragment()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentTab != R.id.nav_today) {
                    bottomNav.selectedItemId = R.id.nav_today
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun ensureVisibleFragment() {
        val tag = tagFor(currentTab)
        val tx = supportFragmentManager.beginTransaction().setReorderingAllowed(true)
        for (t in ALL_TAGS) {
            val f = supportFragmentManager.findFragmentByTag(t) ?: continue
            if (t == tag) tx.show(f) else tx.hide(f)
        }
        tx.commitAllowingStateLoss()
    }

    private fun tagFor(tabId: Int): String = when (tabId) {
        R.id.nav_rules -> TAG_RULES
        R.id.nav_log -> TAG_LOG
        R.id.nav_insights -> TAG_INSIGHTS
        R.id.nav_settings -> TAG_SETTINGS
        else -> TAG_HOME
    }

    private fun switchTab(tabId: Int) {
        currentTab = tabId
        ensureVisibleFragment()
        (supportFragmentManager.findFragmentByTag(tagFor(tabId)) as? Refreshable)?.refresh()
    }

    fun selectTab(tabId: Int) {
        bottomNav.selectedItemId = tabId
    }

    fun openLogWithChip(chip: String) {
        bottomNav.selectedItemId = R.id.nav_log
        ensureVisibleFragment()
        (supportFragmentManager.findFragmentByTag(TAG_LOG) as? LogFragment)?.setChip(chip)
    }

    fun openLogForPackage(pkg: String, label: String) {
        bottomNav.selectedItemId = R.id.nav_log
        ensureVisibleFragment()
        (supportFragmentManager.findFragmentByTag(TAG_LOG) as? LogFragment)?.setSearch(label)
    }

    fun openSummary(ruleId: Long, ruleName: String) {
        bottomNav.selectedItemId = R.id.nav_log
        ensureVisibleFragment()
        (supportFragmentManager.findFragmentByTag(TAG_LOG) as? LogFragment)?.setSummaryFilter(ruleId, ruleName)
    }

    fun requestPostNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !SystemUi.hasPostPermission(this)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            SystemUi.openAppNotificationSettings(this)
        }
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val eventId = intent.getLongExtra("open_event", 0L)
        if (eventId > 0) {
            intent.removeExtra("open_event")
            startActivity(EventDetailActivity.intent(this, eventId))
            return
        }
        if (intent.getBooleanExtra(com.leothefleo49.hushline.service.UpdateManager.EXTRA_INSTALL_UPDATE, false)) {
            intent.removeExtra(com.leothefleo49.hushline.service.UpdateManager.EXTRA_INSTALL_UPDATE)
            com.leothefleo49.hushline.service.UpdateManager.installDownloaded(this)
            return
        }
        val summaryRule = intent.getLongExtra(MirrorPoster.EXTRA_OPEN_SUMMARY_RULE, 0L)
        if (summaryRule > 0L) {
            val name = intent.getStringExtra(MirrorPoster.EXTRA_OPEN_SUMMARY_NAME) ?: "Live summary"
            intent.removeExtra(MirrorPoster.EXTRA_OPEN_SUMMARY_RULE)
            intent.removeExtra(MirrorPoster.EXTRA_OPEN_SUMMARY_NAME)
            intent.removeExtra(MirrorPoster.EXTRA_OPEN_TAB)
            openSummary(summaryRule, name)
            return
        }
        val tab = intent.getStringExtra(MirrorPoster.EXTRA_OPEN_TAB)
        if (tab == "log") {
            val chip = intent.getStringExtra(MirrorPoster.EXTRA_OPEN_CHIP)
            intent.removeExtra(MirrorPoster.EXTRA_OPEN_TAB)
            intent.removeExtra(MirrorPoster.EXTRA_OPEN_CHIP)
            if (!chip.isNullOrBlank()) openLogWithChip(chip) else selectTab(R.id.nav_log)
        }
    }

    override fun onResume() {
        super.onResume()
        val app = HushApp.get(this)
        app.io.execute {
            runCatching { app.runRetentionIfDue() }
            runCatching { DigestManager.flushDue(app) }
            runCatching { ReminderManager.fireDue(app) }
            runCatching { LiveSummaryManager.refreshAll(app) }
            ChangeBus.notifyChanged()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, currentTab)
    }

    companion object {
        const val TAG_HOME = "home"
        const val TAG_RULES = "rules"
        const val TAG_LOG = "log"
        const val TAG_INSIGHTS = "insights"
        const val TAG_SETTINGS = "settings"
        private val ALL_TAGS = listOf(TAG_HOME, TAG_RULES, TAG_LOG, TAG_INSIGHTS, TAG_SETTINGS)
        private const val KEY_TAB = "current_tab"
    }
}

interface Refreshable {
    fun refresh()
}
