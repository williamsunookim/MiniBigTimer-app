package com.minibig.timer

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.minibig.timer.databinding.ItemScheduleBinding

class ScheduleAdapter(
    private val onToggle: (ScheduleItem, Boolean) -> Unit,
    private val onEdit: (ScheduleItem) -> Unit,
    private val onDelete: (ScheduleItem) -> Unit
) : RecyclerView.Adapter<ScheduleAdapter.ViewHolder>() {

    private var items: List<ScheduleItem> = emptyList()

    fun submitList(newItems: List<ScheduleItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    inner class ViewHolder(val binding: ItemScheduleBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemScheduleBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val b = holder.binding

        b.tvTime.text = item.formattedTime()

        val badgeBg = GradientDrawable().apply {
            cornerRadius = 16f
            setColor(if (item.turnOn) Color.parseColor("#33F59E0B") else Color.parseColor("#333B82F6"))
        }
        b.tvActionBadge.background = badgeBg
        b.tvActionBadge.text = if (item.turnOn) "불 켜기" else "불 끄기"
        b.tvActionBadge.setTextColor(
            if (item.turnOn) Color.parseColor("#F59E0B") else Color.parseColor("#60A5FA")
        )

        val summary = if (item.label.isBlank()) {
            item.formattedDays()
        } else {
            "${item.formattedDays()} · ${item.label}"
        }
        b.tvDaysAndLabel.text = summary

        b.switchEnabled.setOnCheckedChangeListener(null)
        b.switchEnabled.isChecked = item.enabled
        b.switchEnabled.setOnCheckedChangeListener { _, isChecked ->
            onToggle(item, isChecked)
        }

        b.root.setOnClickListener { onEdit(item) }
        b.btnDelete.setOnClickListener { onDelete(item) }
    }

    override fun getItemCount(): Int = items.size
}
