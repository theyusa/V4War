package io.nekohasekai.sagernet.ui.route

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.*
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.utils.Theme

internal object RouteAppearance {
    private val icons = intArrayOf(R.drawable.baseline_public_24, R.drawable.ic_file_cloud_queue,
        R.drawable.ic_baseline_alt_route_24, R.drawable.ic_baseline_home_24,
        R.drawable.ic_adblock_shield_24, R.drawable.ic_action_dns)
    private val colors = intArrayOf(0xff5be6c6.toInt(), 0xff99bdff.toInt(), 0xffccaaff.toInt(),
        0xffffb454.toInt(), 0xffff8ca6.toInt(), 0xff71dbff.toInt())

    data class Badge(val icon: Int, val color: Int)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("route_appearance", Context.MODE_PRIVATE)
    fun clear(ctx: Context, id: Long) = prefs(ctx).edit().remove(id.toString()).apply()

    private fun ink(ctx: Context, index: Int) = if (Theme.usingNightMode(ctx)) colors[index]
        else ColorUtils.blendARGB(colors[index], Color.BLACK, .54f)

    private fun defaults(p: RouteProfile) = when {
        p.is_raw -> 2 to 2
        p.is_remote -> 1 to 3
        p.name == "Default" -> 0 to 0
        else -> 2 to (p.id % colors.size).toInt().coerceAtLeast(0)
    }

    private fun read(ctx: Context, p: RouteProfile): Pair<Int, Int> {
        val code = prefs(ctx).getInt(p.id.toString(), -1)
        return if (code in 0 until icons.size * colors.size) code / colors.size to code % colors.size
            else defaults(p)
    }

    fun badge(ctx: Context, p: RouteProfile): Badge {
        val (i, c) = read(ctx, p)
        return Badge(icons[i], ink(ctx, c))
    }

    fun choose(ctx: Context, p: RouteProfile, changed: () -> Unit) {
        var (symbol, tint) = read(ctx, p)
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(16), dp2px(12), dp2px(16), dp2px(8))
        }
        val preview = TextView(ctx).apply {
            text = p.name
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp2px(14), dp2px(14), dp2px(14), dp2px(14))
            compoundDrawablePadding = dp2px(12)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        body.addView(preview, -1, -2)
        fun options(title: Int, labels: Int): List<ImageButton> {
            body.addView(TextView(ctx).apply {
                setText(title)
                setTextColor(ctx.getColorAttr(android.R.attr.textColorSecondary))
                setPadding(dp2px(4), dp2px(14), 0, dp2px(6))
            })
            val row = LinearLayout(ctx)
            body.addView(row, -1, -2)
            return ctx.resources.getStringArray(labels).map { name ->
                ImageButton(ctx).apply {
                    contentDescription = name
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(dp2px(6),dp2px(6),dp2px(6),dp2px(6))
                    row.addView(this, LinearLayout.LayoutParams(0, dp2px(46), 1f).apply {
                        marginStart = dp2px(2)
                        marginEnd = dp2px(2)
                    })
                }
            }
        }
        val swatches = options(R.string.route_ui_colors, R.array.route_ui_inks)
        val buttons = options(R.string.route_ui_icons, R.array.route_ui_symbols)
        fun render() {
            val color = ink(ctx, tint)
            preview.setTextColor(color)
            preview.background = roundedRouteSurface(color, 16, ColorUtils.setAlphaComponent(color, 30), 88)
            preview.setCompoundDrawablesRelativeWithIntrinsicBounds(
                ctx.getDrawable(icons[symbol])?.mutate()?.apply { setTint(color) }, null, null, null)
            swatches.forEachIndexed { i, b ->
                val c = ink(ctx, i)
                b.isSelected = i == tint
                b.background = roundedRouteSurface(c, 16, ColorUtils.setAlphaComponent(c, 60), if (b.isSelected) 255 else 0)
                b.setImageResource(if (b.isSelected) R.drawable.ic_baseline_check_circle_24 else 0)
                b.setColorFilter(c)
            }
            buttons.forEachIndexed { i, b ->
                b.isSelected = i == symbol
                b.setImageResource(icons[i])
                b.setColorFilter(color)
                b.background = roundedRouteSurface(color, 14, ColorUtils.setAlphaComponent(color, if (b.isSelected) 48 else 12), if (b.isSelected) 210 else 0)
            }
        }
        swatches.forEachIndexed { i, b -> b.setOnClickListener { tint = i; render() } }
        buttons.forEachIndexed { i, b -> b.setOnClickListener { symbol = i; render() } }
        render()
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.route_ui_appearance)
            .setView(ScrollView(ctx).apply { addView(body) })
            .setNeutralButton(R.string.route_ui_reset) { _, _ -> clear(ctx, p.id); changed() }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                prefs(ctx).edit().putInt(p.id.toString(), symbol * colors.size + tint).apply()
                changed()
            }.showExpressive()
    }
}
