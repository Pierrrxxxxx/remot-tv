package com.remottv.tv

import android.graphics.Typeface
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
 * Adapter grid aplikasi untuk layar TV.
 * Kartu: sudut 12dp, jarak 8dp, tinggi 64dp, ikon 40dp tanpa kotak, checkbox 24dp,
 * fokus border 2dp (tidak terpotong karena margin 4dp), kartu tercentang beda warna.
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

    /** Update satu ikon tanpa rebind penuh (fokus D-pad tidak terganggu). */
    fun updateIcon(pkg: String, icon: android.graphics.drawable.Drawable) {
        val idx = apps.indexOfFirst { it.packageName == pkg }
        if (idx < 0) return
        apps = apps.mapIndexed { i, app -> if (i == idx) app.copy(icon = icon) else app }
        notifyItemChanged(idx, PAYLOAD_ICON)
    }

    override fun getItemCount(): Int = apps.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val ctx = parent.context
        val gap = dp(4)
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.HORIZONTAL
        root.gravity = Gravity.CENTER_VERTICAL
        root.setPadding(dp(10), 0, dp(10), 0)
        root.background = ContextCompat.getDrawable(ctx, R.drawable.row_bg)
        root.isFocusable = true
        root.isFocusableInTouchMode = true
        root.isClickable = true
        root.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        root.layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(64)
        ).apply {
            setMargins(gap, gap, gap, gap)
        }

        // Ikon 40dp langsung, tanpa kotak latar.
        val icon = ImageView(ctx)
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        root.addView(icon, LinearLayout.LayoutParams(dp(40), dp(40)))

        val name = TextView(ctx)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        name.setTypeface(Typeface.DEFAULT_BOLD)
        name.setTextColor(ContextCompat.getColor(ctx, R.color.text))
        name.includeFontPadding = false
        root.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(10)
            marginEnd = dp(6)
        })

        // Checkbox 24dp.
        val check = TextView(ctx)
        check.gravity = Gravity.CENTER
        check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        check.setTypeface(Typeface.DEFAULT_BOLD)
        check.includeFontPadding = false
        check.setTextColor(ContextCompat.getColor(ctx, R.color.on_accent))
        root.addView(check, LinearLayout.LayoutParams(dp(24), dp(24)))

        return VH(root, icon, name, check)
    }

    override fun onBindViewHolder(holder: VH, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty()) {
            val app = apps.getOrNull(position) ?: return
            if (app.icon != null) holder.icon.setImageDrawable(app.icon)
            return
        }
        onBindViewHolder(holder, position)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val app = apps[position]
        val ctx = holder.root.context
        holder.name.text = app.label
        if (app.icon != null) holder.icon.setImageDrawable(app.icon)
        else holder.icon.setImageResource(R.drawable.ic_launcher)

        val isSelected = selected.contains(app.packageName)
        holder.root.background = ContextCompat.getDrawable(
            ctx, if (isSelected) R.drawable.row_bg_checked else R.drawable.row_bg
        )
        holder.check.text = if (isSelected) "✓" else ""
        holder.check.background = ContextCompat.getDrawable(
            ctx, if (isSelected) R.drawable.checkbox_on else R.drawable.checkbox_bg
        )
        holder.root.alpha = if (app.stopped && !isSelected) 0.78f else 1f

        holder.root.setOnClickListener { onToggle(app) }
        holder.root.setOnFocusChangeListener { _, hasFocus ->
            holder.name.setTextColor(
                ContextCompat.getColor(ctx, if (hasFocus || isSelected) R.color.accent else R.color.text)
            )
            activity.onGridFocusChanged(hasFocus, app.label)
        }
    }

    private companion object {
        const val PAYLOAD_ICON = "icon"
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()
}
