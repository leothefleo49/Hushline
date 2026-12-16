package com.leothefleo49.hushline.ui

import android.app.Dialog
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.AppEntry

class AppPickerDialogFragment : DialogFragment() {

    private val allApps = mutableListOf<AppEntry>()
    private val filtered = mutableListOf<AppEntry>()
    private val selected = LinkedHashSet<String>()
    private var adapter: PickAdapter? = null
    private var subtitle: TextView? = null
    private var resultKey: String = "apps_result"

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val app = HushApp.get(ctx)
        val args = requireArguments()
        val title = args.getString(ARG_TITLE) ?: "Choose apps"
        resultKey = args.getString(ARG_RESULT_KEY) ?: "apps_result"
        args.getStringArrayList(ARG_SELECTED)?.let { selected.addAll(it) }

        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_app_picker, null)
        view.findViewById<TextView>(R.id.tv_picker_title).text = title
        subtitle = view.findViewById(R.id.tv_picker_subtitle)
        updateSubtitle()
        val progress = view.findViewById<ProgressBar>(R.id.progress_apps)
        val rv = view.findViewById<RecyclerView>(R.id.rv_apps)
        val search = view.findViewById<EditText>(R.id.edit_app_search)
        val pickAdapter = PickAdapter()
        adapter = pickAdapter
        rv.layoutManager = LinearLayoutManager(ctx)
        rv.adapter = pickAdapter
        rv.itemAnimator = null

        val dialog = MaterialAlertDialogBuilder(ctx).setView(view).create()
        view.findViewById<View>(R.id.btn_picker_cancel).setOnClickListener { dismiss() }
        view.findViewById<View>(R.id.btn_picker_clear).setOnClickListener {
            selected.clear()
            updateSubtitle()
            pickAdapter.notifyDataSetChanged()
        }
        view.findViewById<View>(R.id.btn_picker_apply).setOnClickListener {
            parentFragmentManager.setFragmentResult(
                resultKey,
                bundleOf(KEY_SELECTED to ArrayList(selected))
            )
            dismiss()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                applyFilter(s?.toString().orEmpty())
            }
        })

        Thread {
            val list = runCatching { app.appInfo.installedApps(includeSystem = true) }.getOrDefault(emptyList())
            app.mainHandler.post {
                if (!isAdded) return@post
                allApps.clear()
                allApps.addAll(list)
                progress.visibility = View.GONE
                applyFilter(search.text?.toString().orEmpty())
            }
        }.start()
        return dialog
    }

    private fun applyFilter(query: String) {
        val q = query.trim().lowercase()
        filtered.clear()
        if (q.isBlank()) filtered.addAll(allApps)
        else filtered.addAll(allApps.filter { it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) })
        adapter?.notifyDataSetChanged()
    }

    private fun updateSubtitle() {
        subtitle?.text = "${selected.size} selected · apps with no selection are ignored"
    }

    private inner class PickAdapter : RecyclerView.Adapter<PickAdapter.VH>() {
        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val icon: ImageView = view.findViewById(R.id.iv_pick_icon)
            val label: TextView = view.findViewById(R.id.tv_pick_label)
            val pkg: TextView = view.findViewById(R.id.tv_pick_pkg)
            val check: CheckBox = view.findViewById(R.id.cb_pick)
        }

        override fun getItemCount(): Int = filtered.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_app_pick, parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val entry = filtered[position]
            val app = HushApp.get(holder.itemView.context)
            holder.label.text = entry.label
            holder.pkg.text = entry.pkg
            holder.check.isChecked = entry.pkg in selected
            val d = app.appInfo.icon(entry.pkg)
            if (d != null) holder.icon.setImageDrawable(d) else holder.icon.setImageResource(R.drawable.ic_hush_logo)
            holder.itemView.setOnClickListener {
                if (entry.pkg in selected) selected.remove(entry.pkg) else selected.add(entry.pkg)
                holder.check.isChecked = entry.pkg in selected
                updateSubtitle()
            }
        }
    }

    companion object {
        private const val ARG_TITLE = "title"
        private const val ARG_SELECTED = "selected"
        private const val ARG_RESULT_KEY = "result_key"
        const val KEY_SELECTED = "selected"

        fun newInstance(title: String, selected: List<String>, resultKey: String): AppPickerDialogFragment =
            AppPickerDialogFragment().apply {
                arguments = bundleOf(ARG_TITLE to title, ARG_SELECTED to ArrayList(selected), ARG_RESULT_KEY to resultKey)
            }
    }
}
