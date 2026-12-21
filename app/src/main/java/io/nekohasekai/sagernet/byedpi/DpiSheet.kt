package io.nekohasekai.sagernet.byedpi

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import io.nekohasekai.sagernet.R
import com.google.android.material.R.attr

/** A bounded, scrollable sheet. The actions stay reachable with large fonts and the keyboard open. */
internal class DpiSheet(private val host: Activity, title: String) {
    private val dialog = BottomSheetDialog(host)
    private val submission = SheetSubmission()

    private fun submit(action: () -> Boolean) {
        if (dialog.isShowing && submission.accept(action)) dialog.dismiss()
    }

    private companion object {
        val visible = java.util.WeakHashMap<Activity, java.lang.ref.WeakReference<DpiSheet>>()
    }
    private val root = column()
    private fun dp(n: Int) = (host.resources.displayMetrics.density * n).toInt()
    private fun column() = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private fun color(a: Int) = MaterialColors.getColor(root,a)
    private fun round(c: Int,r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private fun lp(w: Int,h: Int,weight: Float=0f) = LinearLayout.LayoutParams(w,h,weight)
    private fun label(value: String,size: Int,attr: Int,bold: Boolean=false) = TextView(host).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color(attr))
        if (bold) setTypeface(Typeface.DEFAULT,Typeface.BOLD)
    }

    init {
        root.setPadding(dp(18),dp(10),dp(18),dp(16))
        root.addView(View(host).apply { background = round(color(attr.colorOutlineVariant),5) },
            lp(dp(36),dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(16) })
        root.addView(LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(column().apply {
                addView(label("ByeDPI",12,androidx.appcompat.R.attr.colorPrimary,true))
                addView(label(title,21,attr.colorOnSurface,true).apply { maxLines = 4 })
            },lp(0,-2,1f))
            addView(ImageButton(host).apply {
                background = round(color(attr.colorSurfaceContainerHigh),24)
                setImageResource(R.drawable.ic_navigation_close)
                imageTintList = ColorStateList.valueOf(color(attr.colorOnSurface))
                contentDescription = host.getString(android.R.string.cancel)
                setOnClickListener { dialog.dismiss() }
            },lp(dp(48),dp(48)))
        },lp(-1,-2).apply { bottomMargin = dp(16) })
        dialog.setContentView(root)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
        dialog.behavior.maxHeight = (host.resources.displayMetrics.heightPixels * 0.89).toInt()
    }

    fun content(view: View) {
        root.addView(view,lp(-1,-2,1f))
    }
    fun action(name: String, secondary: Boolean = false, run: () -> Boolean) {
        root.addView(MaterialButton(host).apply {
            text = name
            isAllCaps = false
            if (secondary) {
                backgroundTintList = ColorStateList.valueOf(color(attr.colorSurfaceContainerHigh))
                setTextColor(color(if (name == host.getString(R.string.dpi_remove)) androidx.appcompat.R.attr.colorError else attr.colorOnSurface))
            }
            setOnClickListener { submit(run) }
        },lp(-1,-2).apply { topMargin = dp(12) })
    }
    fun show() {
        if (host.isFinishing || host.isDestroyed) return
        val active = visible[host]?.get()
        if (active != null && active.dialog.isShowing && !active.submission.forwarding) return
        visible[host] = java.lang.ref.WeakReference(this)
        dialog.setOnDismissListener {
            if (visible[host]?.get() === this) visible.remove(host)
        }
        dialog.show()
    }

    fun choices(items: List<String>, icons: List<Int>, checked: BooleanArray? = null, overview: Pair<String, String>? = null, select: (Int) -> Unit) {
        val list = ListView(host).apply {
            divider = null
            dividerHeight = dp(3)
            isVerticalScrollBarEnabled = true
            overview?.let { (headline, detail) ->
                addHeaderView(column().apply {
                    background = round(color(attr.colorPrimaryContainer), 24)
                    setPadding(dp(18), dp(16), dp(18), dp(16))
                    addView(label(headline, 18, attr.colorOnPrimaryContainer, true))
                    addView(label(detail, 14, attr.colorOnPrimaryContainer).apply {
                        setPadding(0, dp(6), 0, 0)
                    })
                }, null, false)
            }
            adapter = object : BaseAdapter() {
                override fun getCount() = items.size
                override fun getItem(i: Int) = items[i]
                override fun getItemId(i: Int) = i.toLong()
                override fun getView(i: Int, recycled: View?, parent: ViewGroup): View {
                    val item = items[i]
                    val heading = item.substringBefore('\n')
                    val detail = item.substringAfter('\n',"")
                    val selected = checked?.get(i) == true
                    return LinearLayout(host).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(56)
                        setPadding(dp(12),dp(12),dp(12),dp(12))
                        val top = dp(if (i == 0) 22 else 6).toFloat()
                        val bottom = dp(if (i == items.lastIndex) 22 else 6).toFloat()
                        background = round(color(if (selected) attr.colorSecondaryContainer else attr.colorSurfaceContainerHigh), 0).apply {
                            cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
                        }
                        val attrs = host.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                        foreground = attrs.getDrawable(0)
                        attrs.recycle()
                        addView(ImageView(host).apply {
                            setImageResource(icons.getOrNull(i) ?: when {
                                heading.startsWith("-") -> R.drawable.ic_baseline_code_24
                                else -> R.drawable.ic_baseline_tune_24
                            })
                            imageTintList = ColorStateList.valueOf(color(attr.colorOnSecondaryContainer))
                            background = round(color(attr.colorSecondaryContainer),13)
                            setPadding(dp(9),dp(9),dp(9),dp(9))
                        },lp(dp(38),dp(38)))
                        addView(column().apply {
                            addView(label(heading,15,attr.colorOnSurface,true).apply {
                                maxLines = 3
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                if (heading.startsWith("-")) typeface = Typeface.MONOSPACE
                            })
                            if (detail.isNotEmpty()) addView(label(detail,13,attr.colorOnSurfaceVariant).apply {
                                setPadding(0,dp(3),0,0)
                            })
                        },lp(0,-2,1f).apply { marginStart = dp(12); marginEnd = dp(6) })
                        if (checked==null) addView(ImageView(host).apply {
                            setImageResource(R.drawable.ic_chevron_right_24)
                            imageTintList = ColorStateList.valueOf(color(attr.colorOnSurfaceVariant))
                        },lp(dp(20),dp(20)))
                        else addView(CheckBox(host).apply {
                            isChecked = selected
                            isFocusable = false
                            isClickable = false
                        })
                    }
                }
            }
            setOnItemClickListener { _,_,position,_ ->
                val i = position - headerViewsCount
                if (i !in items.indices) return@setOnItemClickListener
                if (checked==null) {
                    submit { select(i); true }
                } else {
                    checked[i] = !checked[i]
                    invalidateViews()
                }
            }
        }
        // Keep the summary and list above any pinned actions.
        root.addView(list, 2, lp(-1,-2,1f))
        if (checked!=null) action(host.getString(android.R.string.ok)) { select(0); true }
        show()
    }
}

// A successful choice may open its next sheet before the previous dialog is dismissed.
internal class SheetSubmission {
    private var consumed = false
    var forwarding = false
        private set

    fun accept(action: () -> Boolean): Boolean {
        if (consumed || forwarding) return false
        forwarding = true
        try {
            consumed = action()
            return consumed
        } finally {
            forwarding = false
        }
    }
}
