package com.minibig.timer

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.minibig.timer.databinding.ItemTimerBinding

class TimerAdapter(
    private val onCancel: (TimerItem) -> Unit
) : RecyclerView.Adapter<TimerAdapter.ViewHolder>() {

    private var items: List<TimerItem> = emptyList()

    fun submitList(newItems: List<TimerItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    fun tick() {
        if (items.isNotEmpty()) {
            notifyDataSetChanged()
        }
    }

    inner class ViewHolder(val binding: ItemTimerBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemTimerBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val b = holder.binding
        val ctx = b.root.context
        val now = System.currentTimeMillis()

        val accentColor = ContextCompat.getColor(
            ctx,
            if (item.turnOn) R.color.accent_amber_soft else R.color.accent_indigo
        )

        b.progressTimer.setIndicatorColor(accentColor)
        b.progressTimer.progress = item.progressPermille(now)

        b.ivTimerIcon.setImageResource(
            if (item.turnOn) R.drawable.ic_bulb_on else R.drawable.ic_bulb_off
        )
        b.ivTimerIcon.setColorFilter(accentColor)

        b.tvRemaining.text = item.formattedRemaining(now)
        val actionTag = if (item.turnOn) "ON" else "OFF"
        b.tvTargetInfo.text = "${item.formattedTargetTime()} · $actionTag"

        b.btnCancelTimer.setOnClickListener { onCancel(item) }
    }

    override fun getItemCount(): Int = items.size
}
