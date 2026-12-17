package com.leothefleo49.hushline.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.materialswitch.MaterialSwitch
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.AppInfoCache
import com.leothefleo49.hushline.core.Format
import com.leothefleo49.hushline.core.Rule
import com.leothefleo49.hushline.core.RuleDescriber

class RuleAdapter(
    private val appInfo: AppInfoCache,
    private val onClick: (Rule) -> Unit,
    private val onToggle: (Rule, Boolean) -> Unit,
    private val onDuplicate: (Rule) -> Unit,
    private val onDelete: (Rule) -> Unit,
    private val onMoveUp: (Rule) -> Unit,
    private val onMoveDown: (Rule) -> Unit,
) : RecyclerView.Adapter<RuleAdapter.VH>() {
    private val items = mutableListOf<Rule>()

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.tv_rule_name)
        val summary: TextView = view.findViewById(R.id.tv_rule_summary)
        val action: TextView = view.findViewById(R.id.tv_rule_action)
        val conditions: TextView = view.findViewById(R.id.tv_rule_conditions)
        val triggers: TextView = view.findViewById(R.id.tv_rule_triggers)
        val enabled: MaterialSwitch = view.findViewById(R.id.switch_rule_enabled)
    }

    fun submit(list: List<Rule>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_rule, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val rule = items[position]
        val ctx = holder.itemView.context
        holder.itemView.alpha = if (rule.enabled) 1f else 0.6f
        holder.name.text = rule.name
        holder.summary.text = RuleDescriber.shortSummary(rule) { appInfo.label(it) }
        Chips.style(
            holder.action,
            RuleDescriber.actionLine(rule),
            ctx.color(R.color.brand_primary_container),
            ctx.color(R.color.brand_on_primary_container),
        )
        holder.conditions.text = RuleDescriber.conditionLines(rule) { appInfo.label(it) }.joinToString("  ·  ")
        holder.triggers.text = if (rule.triggerCount == 0L) "Never triggered"
        else "Triggered ${rule.triggerCount}× · last ${Format.relative(rule.lastTriggeredAt)}"

        holder.enabled.setOnCheckedChangeListener(null)
        holder.enabled.isChecked = rule.enabled
        holder.enabled.setOnCheckedChangeListener { _, checked -> onToggle(rule, checked) }

        holder.itemView.setOnClickListener { onClick(rule) }
        holder.itemView.findViewById<View>(R.id.btn_rule_duplicate).setOnClickListener { onDuplicate(rule) }
        holder.itemView.findViewById<View>(R.id.btn_rule_delete).setOnClickListener { onDelete(rule) }
        val up = holder.itemView.findViewById<ImageButton>(R.id.btn_rule_up)
        val down = holder.itemView.findViewById<ImageButton>(R.id.btn_rule_down)
        up.isEnabled = position > 0
        up.alpha = if (position > 0) 1f else 0.25f
        down.isEnabled = position < items.lastIndex
        down.alpha = if (position < items.lastIndex) 1f else 0.25f
        up.setOnClickListener { if (position > 0) onMoveUp(rule) }
        down.setOnClickListener { if (position < items.lastIndex) onMoveDown(rule) }
    }
}
