package com.leothefleo49.hushline.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.leothefleo49.hushline.ChangeBus
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.LogEvent
import com.leothefleo49.hushline.data.LogChips
import com.leothefleo49.hushline.data.LogFilter
import com.leothefleo49.hushline.service.LiveSummaryManager

class LogFragment : Fragment(R.layout.fragment_log), Refreshable {

    private var adapter: EventAdapter? = null
    private var chipGroup: ChipGroup? = null
    private var chipFilter: String = "all"
    private var search: String = ""
    private var loading: Boolean = false
    private var hasMore: Boolean = true
    private var offset: Int = 0
    private var generation: Int = 0
    private val pageSize = 150
    private val handler = Handler(Looper.getMainLooper())
    private val listener: () -> Unit = { reload() }
    private var searchRunnable: Runnable? = null
    private var list: RecyclerView? = null
    private var summaryRuleId: Long? = null
    private var summaryRuleName: String = ""

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        val app = HushApp.get(ctx)

        val rv = view.findViewById<RecyclerView>(R.id.log_list)
        list = rv
        val eventAdapter = EventAdapter(app.appInfo) { event: LogEvent ->
            startActivity(EventDetailActivity.intent(requireContext(), event.id))
        }
        adapter = eventAdapter
        rv.layoutManager = LinearLayoutManager(ctx)
        rv.adapter = eventAdapter
        rv.itemAnimator = null
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return
                val last = lm.findLastVisibleItemPosition()
                val count = eventAdapter.itemCount
                if (!loading && hasMore && count > 0 && last >= count - 6) loadMore()
            }
        })
        ViewCompat.setAccessibilityDelegate(rv, null)

        val cg = view.findViewById<ChipGroup>(R.id.chip_group)
        chipGroup = cg
        val checkedBg = ctx.color(R.color.brand_primary_container)
        val uncheckedBg = ctx.color(R.color.surface_variant)
        val checkedFg = ctx.color(R.color.brand_on_primary_container)
        val uncheckedFg = ctx.color(R.color.text_primary)
        val bgStates = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(checkedBg, uncheckedBg))
        val fgStates = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(checkedFg, uncheckedFg))
        for ((key, label) in LogChips.entries) {
            val c = Chip(ctx)
            c.id = View.generateViewId()
            c.text = label
            c.isCheckable = true
            c.isCheckedIconVisible = false
            c.chipStrokeWidth = 0f
            c.chipMinHeight = ctx.dp(34).toFloat()
            c.chipBackgroundColor = bgStates
            c.setTextColor(fgStates)
            c.textSize = 13f
            c.tag = key
            cg.addView(c)
            if (key == chipFilter) c.isChecked = true
        }
        cg.setOnCheckedStateChangeListener { group, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val c = group.findViewById<Chip>(id) ?: return@setOnCheckedStateChangeListener
            val key = c.tag as? String ?: return@setOnCheckedStateChangeListener
            if (key != chipFilter) {
                chipFilter = key
                reload()
            }
        }

        val searchEdit = view.findViewById<EditText>(R.id.edit_search)
        val clearSearch = view.findViewById<View>(R.id.btn_clear_search)
        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val txt = s?.toString().orEmpty()
                clearSearch.visibility = if (txt.isBlank()) View.GONE else View.VISIBLE
                searchRunnable?.let { handler.removeCallbacks(it) }
                val run = Runnable {
                    if (search != txt.trim()) {
                        search = txt.trim()
                        reload()
                    }
                }
                searchRunnable = run
                handler.postDelayed(run, 280L)
            }
        })
        searchEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                searchRunnable?.let { handler.removeCallbacks(it) }
                search = searchEdit.text.toString().trim()
                reload()
                true
            } else false
        }
        clearSearch.setOnClickListener { searchEdit.setText("") }

        view.findViewById<View>(R.id.btn_export).setOnClickListener {
            ExportDialogFragment.show(parentFragmentManager)
        }
        view.findViewById<View>(R.id.btn_summary_exit).setOnClickListener {
            summaryRuleId = null
            summaryRuleName = ""
            reload()
        }
        view.findViewById<View>(R.id.btn_summary_clear).setOnClickListener {
            val rid = summaryRuleId ?: return@setOnClickListener
            val app = HushApp.get(requireContext().applicationContext)
            app.io.execute {
                runCatching { LiveSummaryManager.clear(app, rid) }
                app.mainHandler.post {
                    if (!isAdded) return@post
                    Toast.makeText(requireContext(), "Live summary cleared", Toast.LENGTH_SHORT).show()
                    summaryRuleId = null
                    summaryRuleName = ""
                    reload()
                }
            }
        }
        reload()
    }

    fun setSummaryFilter(ruleId: Long, ruleName: String) {
        summaryRuleId = ruleId
        summaryRuleName = ruleName
        search = ""
        view?.findViewById<EditText>(R.id.edit_search)?.setText("")
        val cg = chipGroup
        if (cg != null) {
            for (i in 0 until cg.childCount) {
                val c = cg.getChildAt(i) as? Chip ?: continue
                if (c.tag == "all" && !c.isChecked) {
                    chipFilter = "all"
                    c.isChecked = true
                    break
                }
            }
        }
        reload()
    }

    fun setChip(chip: String) {
        chipFilter = chip
        val cg = chipGroup ?: return
        for (i in 0 until cg.childCount) {
            val c = cg.getChildAt(i) as? Chip ?: continue
            if (c.tag == chip) {
                if (c.isChecked) reload() else c.isChecked = true
                return
            }
        }
        reload()
    }

    fun setSearch(text: String) {
        val edit = view?.findViewById<EditText>(R.id.edit_search)
        if (edit != null) {
            edit.setText(text)
            edit.setSelection(edit.text.length)
        }
        search = text.trim()
        reload()
    }

    override fun onResume() {
        super.onResume()
        ChangeBus.add(listener)
        reload()
    }

    override fun onPause() {
        ChangeBus.remove(listener)
        super.onPause()
    }

    override fun onDestroyView() {
        searchRunnable?.let { handler.removeCallbacks(it) }
        super.onDestroyView()
    }

    override fun refresh() {
        reload()
    }

    private fun reload() {
        val ctx = context?.applicationContext ?: return
        val app = HushApp.get(ctx)
        generation++
        val gen = generation
        loading = true
        hasMore = true
        offset = 0
        val summaryId = summaryRuleId
        val filter = LogFilter(search = search, chip = chipFilter, limit = pageSize, offset = 0, summaryRuleId = summaryId)
        app.io.execute {
            val rows = runCatching { app.db.queryEvents(filter) }.getOrDefault(emptyList())
            val total = runCatching { app.db.countEventsFiltered(filter) }.getOrDefault(0)
            val filtering = chipFilter != "all" || search.isNotBlank()
            app.mainHandler.post {
                if (!isAdded || gen != generation) return@post
                loading = false
                val v = view ?: return@post
                adapter?.submit(rows)
                offset = rows.size
                hasMore = rows.size < total
                val bar = v.findViewById<View>(R.id.summary_bar)
                bar.visibility = if (summaryId != null) View.VISIBLE else View.GONE
                if (summaryId != null) {
                    v.findViewById<TextView>(R.id.tv_summary_title).text = "Live summary · $summaryRuleName"
                    v.findViewById<TextView>(R.id.tv_summary_sub).text =
                        "$total active item${if (total == 1) "" else "s"} · tap an item for its audit · Clear removes the summary card"
                }
                v.findViewById<TextView>(R.id.tv_log_count).text = when {
                    summaryId != null -> "$total active in live summary"
                    total == 0 && !filtering -> "Every decision, auditable and exportable."
                    total == 0 -> "No events match this filter"
                    filtering -> "$total matching event${if (total == 1) "" else "s"} · newest first"
                    else -> "$total logged event${if (total == 1) "" else "s"} · newest first"
                }
                val empty = v.findViewById<View>(R.id.log_empty)
                val rv = v.findViewById<View>(R.id.log_list)
                empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
                rv.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
                if (rows.isEmpty()) {
                    v.findViewById<TextView>(R.id.tv_log_empty_title).text = when {
                        summaryId != null && !filtering -> "This live summary is empty"
                        filtering -> "Nothing matches this filter"
                        else -> "No notifications logged yet"
                    }
                    v.findViewById<TextView>(R.id.tv_log_empty_body).text = when {
                        summaryId != null && !filtering -> "New notifications matching this rule will appear here and the live summary card will update automatically."
                        filtering -> "Try a different search, chip, or clear the filter to see all logged notifications."
                        else -> "Once notification access is enabled, every notification Hushline sees will be logged here with its type, neural scores, decision, and removal outcome."
                    }
                }
            }
        }
    }

    private fun loadMore() {
        if (loading || !hasMore) return
        val ctx = context?.applicationContext ?: return
        val app = HushApp.get(ctx)
        val gen = generation
        val nextOffset = offset
        loading = true
        val filter = LogFilter(search = search, chip = chipFilter, limit = pageSize, offset = nextOffset, summaryRuleId = summaryRuleId)
        app.io.execute {
            val rows = runCatching { app.db.queryEvents(filter) }.getOrDefault(emptyList())
            val total = runCatching { app.db.countEventsFiltered(filter) }.getOrDefault(0)
            app.mainHandler.post {
                if (!isAdded || gen != generation) return@post
                loading = false
                if (rows.isNotEmpty()) {
                    adapter?.append(rows)
                    offset = nextOffset + rows.size
                }
                hasMore = rows.isNotEmpty() && offset < total
            }
        }
    }
}
