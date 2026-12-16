package com.leothefleo49.hushline.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.leothefleo49.hushline.R
import com.leothefleo49.hushline.core.AppInfoCache
import com.leothefleo49.hushline.core.Decisions
import com.leothefleo49.hushline.core.Format
import com.leothefleo49.hushline.core.LogEvent

object EventBinder {
    fun inflate(parent: ViewGroup): View =
        LayoutInflater.from(parent.context).inflate(R.layout.item_event, parent, false)

    fun bind(view: View, event: LogEvent, appInfo: AppInfoCache, onClick: (LogEvent) -> Unit) {
        val ctx = view.context
        val icon = view.findViewById<ImageView>(R.id.iv_event_icon)
        val drawable = appInfo.icon(event.pkg)
        if (drawable != null) {
            icon.imageTintList = null
            icon.setImageDrawable(drawable)
        } else {
            icon.setImageResource(R.drawable.ic_hush_logo)
            icon.imageTintList = ColorStateList.valueOf(ctx.themedColor(androidx.appcompat.R.attr.colorPrimary))
        }
        view.findViewById<TextView>(R.id.tv_event_app).text = event.appLabel.ifBlank { event.pkg }
        view.findViewById<TextView>(R.id.tv_event_time).text = Format.relative(if (event.postedAt > 0) event.postedAt else event.loggedAt)

        val decisionView = view.findViewById<TextView>(R.id.tv_event_decision)
        val (dbg, dfg) = EventChipLogic.decisionColors(ctx, event.decision)
        Chips.style(decisionView, Decisions.label(event.decision), dbg, dfg)

        view.findViewById<TextView>(R.id.tv_event_title).text = event.title.ifBlank { event.appLabel.ifBlank { "Notification" } }
        view.findViewById<TextView>(R.id.tv_event_body).text = event.displayBody.ifBlank { event.bigText }.ifBlank { "No text content" }

        val typeText = buildString {
            append(event.type.label)
            if (event.isGroupChat) append(" · group")
            append(" · ")
            append(Format.score(event.typeConfidence))
        }
        view.findViewById<TextView>(R.id.tv_event_type).text = typeText

        val resultView = view.findViewById<TextView>(R.id.tv_event_result)
        val (text, bg, fg) = EventChipLogic.resultChip(ctx, event)
        Chips.style(resultView, text, bg, fg)
        view.setOnClickListener { onClick(event) }
    }
}

class EventAdapter(
    private val appInfo: AppInfoCache,
    private val onClick: (LogEvent) -> Unit,
) : RecyclerView.Adapter<EventAdapter.VH>() {
    private val items = mutableListOf<LogEvent>()

    class VH(view: View) : RecyclerView.ViewHolder(view)

    fun submit(list: List<LogEvent>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun append(more: List<LogEvent>) {
        val start = items.size
        items.addAll(more)
        notifyItemRangeInserted(start, more.size)
    }

    fun clear() {
        val n = items.size
        items.clear()
        notifyItemRangeRemoved(0, n)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH = VH(EventBinder.inflate(parent))

    override fun onBindViewHolder(holder: VH, position: Int) {
        EventBinder.bind(holder.itemView, items[position], appInfo, onClick)
    }
}
