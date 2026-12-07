package com.minibig.timer

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.minibig.timer.databinding.ItemScheduleBinding
import java.util.Calendar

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
        val ctx = b.root.context

        val accentColor = ContextCompat.getColor(
            ctx,
            if (item.turnOn) R.color.accent_amber else R.color.accent_indigo
        )

        b.frameActionIcon.setBackgroundResource(
            if (item.turnOn) R.drawable.bg_circle_on else R.drawable.bg_circle_off
        )
        b.ivActionIcon.setImageResource(
            if (item.turnOn) R.drawable.ic_bulb_on else R.drawable.ic_bulb_off
        )
        b.ivActionIcon.setColorFilter(accentColor)

        b.tvTime.text = item.formattedTime()

        if (item.label.isBlank()) {
            b.tvLabel.visibility = View.GONE
        } else {
            b.tvLabel.visibility = View.VISIBLE
            b.tvLabel.text = item.label
        }

        renderMinimalDays(ctx, b.layoutDayDots, item.daysMask)

        val contentAlpha = if (item.enabled) 1.0f else 0.38f
        b.frameActionIcon.alpha = contentAlpha
        b.tvTime.alpha = contentAlpha
        b.tvLabel.alpha = contentAlpha
        b.layoutDayDots.alpha = contentAlpha

        b.switchEnabled.setOnCheckedChangeListener(null)
        b.switchEnabled.isChecked = item.enabled
        b.switchEnabled.setOnCheckedChangeListener { _, isChecked ->
            onToggle(item, isChecked)
        }

        b.root.setOnClickListener { onEdit(item) }
        b.btnDelete.setOnClickListener { onDelete(item) }
    }

    private fun renderMinimalDays(
        ctx: Context,
        container: LinearLayout,
        daysMask: Int
    ) {
        container.removeAllViews()
        val secondary = ContextCompat.getColor(ctx, R.color.text_secondary)

        if (daysMask == 0 || daysMask == 0b1111111) {
            val tv = TextView(ctx).apply {
                text = if (daysMask == 0) "1회" else "매일"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(secondary)
            }
            container.addView(tv)
            return
        }

        val dayOrder = listOf(
            Calendar.MONDAY to "월",
            Calendar.TUESDAY to "화",
            Calendar.WEDNESDAY to "수",
            Calendar.THURSDAY to "목",
            Calendar.FRIDAY to "금",
            Calendar.SATURDAY to "토",
            Calendar.SUNDAY to "일"
        )
        val density = ctx.resources.displayMetrics.density
        val gapPx = (5 * density).toInt()
        val activeColor = ContextCompat.getColor(ctx, R.color.text_primary)
        val inactiveColor = ContextCompat.getColor(ctx, R.color.divider)

        dayOrder.forEachIndexed { index, (calDay, label) ->
            val active = (daysMask and (1 shl (calDay - 1))) != 0
            val tv = TextView(ctx).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(if (active) activeColor else inactiveColor)
                setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index > 0) marginStart = gapPx
                }
            }
            container.addView(tv)
        }
    }

    override fun getItemCount(): Int = items.size
}
