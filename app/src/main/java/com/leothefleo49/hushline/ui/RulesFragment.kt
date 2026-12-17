package com.leothefleo49.hushline.ui

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.leothefleo49.hushline.ChangeBus
import com.leothefleo49.hushline.HushApp
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.Rule
import com.leothefleo49.hushline.core.RuleTemplates

class RulesFragment : Fragment(R.layout.fragment_rules), Refreshable {

    private var adapter: RuleAdapter? = null
    private val listener: () -> Unit = { refresh() }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext()
        val app = HushApp.get(ctx)
        val list = view.findViewById<RecyclerView>(R.id.rules_list)
        val ruleAdapter = RuleAdapter(
            appInfo = app.appInfo,
            onClick = { rule -> startActivity(RuleEditorActivity.editIntent(ctx, rule.id)) },
            onToggle = { rule, checked ->
                app.ruleStore.setEnabled(rule.id, checked)
                refresh()
            },
            onDuplicate = { rule ->
                app.ruleStore.save(
                    rule.copy(
                        id = 0L, name = "${rule.name} (copy)", enabled = true,
                        triggerCount = 0L, lastTriggeredAt = 0L, createdAt = 0L, updatedAt = 0L,
                    )
                )
                Toast.makeText(ctx, "Rule duplicated", Toast.LENGTH_SHORT).show()
                refresh()
            },
            onDelete = { rule -> confirmDelete(rule) },
            onMoveUp = { rule ->
                app.ruleStore.move(rule.id, up = true)
                refresh()
            },
            onMoveDown = { rule ->
                app.ruleStore.move(rule.id, up = false)
                refresh()
            },
        )
        adapter = ruleAdapter
        list.layoutManager = LinearLayoutManager(ctx)
        list.adapter = ruleAdapter
        list.itemAnimator = null

        view.findViewById<View>(R.id.fab_add).setOnClickListener { startActivity(RuleEditorActivity.newRuleIntent(ctx)) }
        view.findViewById<View>(R.id.btn_templates).setOnClickListener { showTemplates() }
        view.findViewById<View>(R.id.btn_empty_templates).setOnClickListener { showTemplates() }
        view.findViewById<View>(R.id.btn_empty_create).setOnClickListener { startActivity(RuleEditorActivity.newRuleIntent(ctx)) }
    }

    private fun confirmDelete(rule: Rule) {
        val ctx = requireContext()
        MaterialAlertDialogBuilder(ctx)
            .setTitle("Delete “${rule.name}”?")
            .setMessage("This removes the rule immediately. Your notification log is not affected.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                HushApp.get(ctx).ruleStore.delete(rule.id)
                Toast.makeText(ctx, "Rule deleted", Toast.LENGTH_SHORT).show()
                refresh()
            }
            .show()
    }

    private fun showTemplates() {
        val ctx = requireContext()
        val templates = RuleTemplates.all
        val labels = templates.map { "${it.title}\n${it.description}" }.toTypedArray()
        MaterialAlertDialogBuilder(ctx)
            .setTitle("Start from a template")
            .setItems(labels) { _, which ->
                startActivity(RuleEditorActivity.prefillIntent(ctx, templates[which].rule))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        ChangeBus.add(listener)
        refresh()
    }

    override fun onPause() {
        ChangeBus.remove(listener)
        super.onPause()
    }

    override fun refresh() {
        val v = view ?: return
        val app = HushApp.get(requireContext())
        val rules = app.ruleStore.rules
        adapter?.submit(rules)
        v.findViewById<View>(R.id.rules_empty).visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.rules_list).visibility = if (rules.isEmpty()) View.GONE else View.VISIBLE
    }
}
