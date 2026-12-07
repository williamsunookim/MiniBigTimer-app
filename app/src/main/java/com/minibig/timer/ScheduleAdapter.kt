package com.minibig.timer

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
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
            if (item.turnOn) R.color.accent_amber_soft else R.color.accent_indigo
        )
        val tintBgColor = ContextCompat.getColor(
            ctx,
            if (item.turnOn) R.color.on_tint_bg else R.color.off_tint_bg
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

        renderDayDots(ctx, b.layoutDayDots, item.daysMask, accentColor, tintBgColor)

        val contentAlpha = if (item.enabled) 1.0f else 0.45f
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

    private fun renderDayDots(
        ctx: Context,
        container: LinearLayout,
        daysMask: Int,
        accentColor: Int,
        tintBgColor: Int
    ) {
        container.removeAllViews()
        val density = ctx.resources.displayMetrics.density

        if (daysMask == 0) {
            val pill = TextView(ctx).apply {
                text = "1회"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setTextColor(accentColor)
                gravity = Gravity.CENTER
                val padH = (8 * density).toInt()
                val padV = (2 * density).toInt()
                setPadding(padH, padV, padH, padV)
                background = GradientDrawable().apply {
                    cornerRadius = 10f * density
                    setColor(tintBgColor)
                }
            }
            container.addView(pill)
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
        val sizePx = (18 * density).toInt()
        val marginPx = (2.5f * density).toInt()
        val mutedText = ContextCompat.getColor(ctx, R.color.text_muted)
        val mutedBg = ContextCompat.getColor(ctx, R.color.surface_elevated)

        dayOrder.forEachIndexed { index, (calDay, label) ->
            val active = (daysMask and (1 shl (calDay - 1))) != 0
            val dot = TextView(ctx).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                setTextColor(if (active) accentColor else mutedText)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (active) tintBgColor else mutedBg)
                }
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    if (index > 0) marginStart = marginPx
                }
            }
            container.addView(dot)
        }
    }

    override fun getItemCount(): Int = items.size
}
