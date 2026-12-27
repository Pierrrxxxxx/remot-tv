package com.remottv.tv

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

/**
 * Adapter grid aplikasi untuk layar TV. Setiap sel bisa difokus D-pad dan
 * ditekan OK untuk memilih/membatalkan pilihan.
 */
class AppGridAdapter(
    private val activity: MainActivity,
    private val onToggle: (TvApp) -> Unit
) : RecyclerView.Adapter<AppGridAdapter.VH>() {

    private var apps: List<TvApp> = emptyList()
    private var selected: Set<String> = emptySet()

    class VH(val root: LinearLayout, val icon: ImageView, val name: TextView, val check: TextView) :
        RecyclerView.ViewHolder(root)

    fun submit(newApps: List<TvApp>, newSelected: Set<String>) {
        apps = newApps
        selected = newSelected
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = apps.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.HORIZONTAL
        root.gravity = Gravity.CENTER_VERTICAL
        root.setPadding(dp(ctx, 12), 0, dp(ctx, 12), 0)
        root.background = ContextCompat.getDrawable(ctx, R.drawable.row_bg)
        root.isFocusable = true
        root.isFocusableInTouchMode = true
        root.isClickable = true
        root.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        root.layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 68)
        )

        val iconBox = LinearLayout(ctx)
        iconBox.gravity = Gravity.CENTER
        val iconBg = GradientDrawable()
        iconBg.setColor(ContextCompat.getColor(ctx, R.color.avatar))
        iconBg.cornerRadius = dp(ctx, 10).toFloat()
        iconBox.background = iconBg
        val icon = ImageView(ctx)
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        iconBox.addView(icon, LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)))
        root.addView(iconBox, LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)))

        val name = TextView(ctx)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        name.setTypeface(Typeface.DEFAULT_BOLD)
        name.setTextColor(ContextCompat.getColor(ctx, R.color.text))
        root.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(ctx, 10)
            marginEnd = dp(ctx, 6)
        })

        val check = TextView(ctx)
        check.gravity = Gravity.CENTER
        check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        check.setTypeface(Typeface.DEFAULT_BOLD)
        check.setTextColor(ContextCompat.getColor(ctx, R.color.on_accent))
        root.addView(check, LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)))

        return VH(root, icon, name, check)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = apps[position]
        val ctx = holder.root.context
        holder.name.text = app.label
        if (app.icon != null) holder.icon.setImageDrawable(app.icon)
        else holder.icon.setImageResource(R.drawable.ic_launcher)

        val isSelected = selected.contains(app.packageName)
        holder.check.text = if (isSelected) "✓" else ""
        holder.check.background = ContextCompat.getDrawable(
            ctx, if (isSelected) R.drawable.checkbox_on else R.drawable.checkbox_bg
        )
        holder.root.alpha = if (app.stopped && !isSelected) 0.75f else 1f

        holder.root.setOnClickListener { onToggle(app) }
        holder.root.setOnFocusChangeListener { _, hasFocus ->
            holder.name.setTextColor(
                ContextCompat.getColor(ctx, if (hasFocus || isSelected) R.color.accent else R.color.text)
            )
            activity.onGridFocusChanged(hasFocus, app.label)
        }
    }

    private fun dp(ctx: android.content.Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()
}
