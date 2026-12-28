package io.nekohasekai.sagernet.ui.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme

/**
 * Full-screen M3 Expressive in-app search overlay for Settings.
 * Filters all settings screens instantaneously and jumps straight to the chosen preference.
 */
internal class SettingsSearchOverlay(
    private val container: FrameLayout,
    private val onClose: () -> Unit,
    private val onSelect: (SettingsSearchEntry) -> Unit,
) {
    private val context: Context = container.context
    private val rootView: LinearLayout
    private val input: EditText
    private val clearButton: ImageView
    private val emptyView: TextView
    private val recyclerView: RecyclerView
    private val adapter: ResultsAdapter

    private var entries: List<SettingsSearchEntry> = emptyList()
    private var currentQuery: String = ""

    val isShowing: Boolean
        get() = container.isVisible

    init {
        val isNight = Theme.usingNightMode(context)
        val isAmoled = Theme.isBlackTheme(context)
        val surfaceBg = if (isAmoled) Color.BLACK else context.getColorAttr(android.R.attr.colorBackground)
        val pillBg = Theme.resolveCardBackground(context)
        val pillStroke = Theme.resolveCardStrokeColor(context, selected = false)
        val strokePx = Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1)
        val textPrimary = context.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = context.getColorAttr(android.R.attr.textColorSecondary)
        val accent = context.getColorAttr(androidx.appcompat.R.attr.colorPrimary)
        val rippleColor = ColorUtils.setAlphaComponent(textPrimary, if (isNight) 38 else 28)

        rootView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(surfaceBg)
            isClickable = true
            isFocusable = true
        }

        // Top floating pill search bar
        val barRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(dp2px(12), dp2px(10), dp2px(12), dp2px(8))
        }

        val barPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp2px(46),
            )
            setPadding(dp2px(6), 0, dp2px(6), 0)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(23).toFloat()
                setColor(pillBg)
                setStroke(strokePx, pillStroke)
            }
        }

        val backBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(36), dp2px(36))
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.navigation_back)
            val mask = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            background = RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask)
            setOnClickListener {
                HapticHelper.perform(context, this, HapticHelper.HapticKind.TAP)
                hide()
            }
        }
        val backIcon = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp2px(20), dp2px(20), Gravity.CENTER)
            ResourcesCompat.getDrawable(context.resources, R.drawable.baseline_arrow_back_24, null)?.mutate()?.let {
                DrawableCompat.setTint(it, textPrimary)
                setImageDrawable(it)
            }
        }
        backBtn.addView(backIcon)

        input = EditText(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp2px(6)
                marginEnd = dp2px(4)
            }
            background = null
            hint = context.getString(R.string.settings_search_hint)
            setHintTextColor(textSecondary)
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    hideKeyboard()
                    true
                } else {
                    false
                }
            }
        }

        clearButton = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(36), dp2px(36))
            setPadding(dp2px(8), dp2px(8), dp2px(8), dp2px(8))
            isClickable = true
            isFocusable = true
            isVisible = false
            contentDescription = context.getString(R.string.settings_search_clear)
            val mask = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            background = RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask)
            ResourcesCompat.getDrawable(context.resources, R.drawable.ic_navigation_close, null)?.mutate()?.let {
                DrawableCompat.setTint(it, textSecondary)
                setImageDrawable(it)
            }
            setOnClickListener {
                HapticHelper.perform(context, this, HapticHelper.HapticKind.TAP)
                input.setText("")
            }
        }

        barPill.addView(backBtn)
        barPill.addView(input)
        barPill.addView(clearButton)
        barRow.addView(barPill)

        emptyView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            gravity = Gravity.CENTER
            setPadding(dp2px(28), dp2px(44), dp2px(28), dp2px(24))
            setTextColor(textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            text = context.getString(R.string.settings_search_examples)
        }

        adapter = ResultsAdapter(
            cardBg = pillBg,
            cardStroke = pillStroke,
            strokePx = strokePx,
            rippleColor = rippleColor,
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            accent = accent,
            onClick = { entry ->
                HapticHelper.perform(context, rootView, HapticHelper.HapticKind.TAP)
                hideKeyboard()
                container.isVisible = false
                onClose()
                onSelect(entry)
            },
        )

        recyclerView = RecyclerView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            layoutManager = LinearLayoutManager(context)
            clipToPadding = false
            setPadding(dp2px(12), dp2px(4), dp2px(12), dp2px(24))
            itemAnimator = null
            this.adapter = this@SettingsSearchOverlay.adapter
        }

        rootView.addView(barRow)
        rootView.addView(emptyView)
        rootView.addView(recyclerView)

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime())
            barRow.updatePadding(top = sys.top + dp2px(8))
            recyclerView.updatePadding(bottom = sys.bottom + dp2px(24))
            insets
        }

        input.doAfterTextChanged { editable ->
            val q = editable?.toString().orEmpty()
            currentQuery = q
            clearButton.isVisible = q.isNotEmpty()
            updateResults(q)
        }

        container.removeAllViews()
        container.addView(rootView)
        container.isVisible = false
    }

    fun show() {
        entries = SettingsSearchIndex.build(context)
        container.isVisible = true
        ViewCompat.requestApplyInsets(rootView)
        input.setText("")
        updateResults("")
        input.requestFocus()
        input.post {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    fun hide() {
        if (!container.isVisible) return
        hideKeyboard()
        container.isVisible = false
        onClose()
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun updateResults(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            adapter.submit(emptyList(), "")
            recyclerView.isVisible = false
            emptyView.isVisible = true
            emptyView.text = context.getString(R.string.settings_search_examples)
            return
        }
        val matches = SettingsSearchIndex.search(entries, trimmed)
        adapter.submit(matches, trimmed)
        val hasMatches = matches.isNotEmpty()
        recyclerView.isVisible = hasMatches
        emptyView.isVisible = !hasMatches
        if (!hasMatches) {
            emptyView.text = context.getString(R.string.settings_search_empty, trimmed)
        }
    }

    private class ResultsAdapter(
        private val cardBg: Int,
        private val cardStroke: Int,
        private val strokePx: Int,
        private val rippleColor: Int,
        private val textPrimary: Int,
        private val textSecondary: Int,
        private val accent: Int,
        private val onClick: (SettingsSearchEntry) -> Unit,
    ) : RecyclerView.Adapter<ResultsAdapter.Holder>() {

        private var items: List<SettingsSearchEntry> = emptyList()
        private var query: String = ""

        fun submit(newItems: List<SettingsSearchEntry>, newQuery: String) {
            items = newItems
            query = newQuery
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = dp2px(8)
                }
                setPadding(dp2px(16), dp2px(12), dp2px(16), dp2px(12))
                isClickable = true
                isFocusable = true
                val radius = dp2px(16).toFloat()
                val shape = GradientDrawable().apply {
                    setColor(cardBg)
                    cornerRadius = radius
                    setStroke(strokePx, cardStroke)
                }
                val mask = GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = radius
                }
                background = RippleDrawable(ColorStateList.valueOf(rippleColor), shape, mask)
            }

            val breadcrumb = TextView(ctx).apply {
                setTextColor(accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val title = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp2px(2)
                }
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(null, Typeface.BOLD)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }

            val summary = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp2px(2)
                }
                setTextColor(textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }

            card.addView(breadcrumb)
            card.addView(title)
            card.addView(summary)
            return Holder(card, breadcrumb, title, summary)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.breadcrumb.text = item.breadcrumb
            holder.title.text = highlightMatch(item.title, query, accent)
            holder.summary.isVisible = item.summary.isNotEmpty()
            if (item.summary.isNotEmpty()) {
                holder.summary.text = highlightMatch(item.summary, query, accent)
            }
            holder.itemView.setOnClickListener { onClick(item) }
        }

        private fun highlightMatch(text: String, rawQuery: String, color: Int): CharSequence {
            val tokens = SettingsSearchIndex.normalize(rawQuery).split(' ').filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return text
            val normText = foldCharByChar(text)
            val spannable = SpannableString(text)
            for (token in tokens) {
                var idx = normText.indexOf(token)
                while (idx >= 0 && idx + token.length <= text.length) {
                    spannable.setSpan(ForegroundColorSpan(color), idx, idx + token.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    spannable.setSpan(StyleSpan(Typeface.BOLD), idx, idx + token.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    idx = normText.indexOf(token, idx + token.length)
                }
            }
            return spannable
        }

        /** 1:1 length-preserving Turkish character fold for exact span indices. */
        private fun foldCharByChar(text: String): String {
            val sb = StringBuilder(text.length)
            for (ch in text) {
                sb.append(
                    when (ch) {
                        'İ', 'I', 'ı', 'Î', 'î' -> 'i'
                        'Ş', 'ş' -> 's'
                        'Ğ', 'ğ' -> 'g'
                        'Ü', 'ü' -> 'u'
                        'Ö', 'ö' -> 'o'
                        'Ç', 'ç' -> 'c'
                        else -> ch.lowercaseChar()
                    }
                )
            }
            return sb.toString()
        }

        class Holder(
            itemView: View,
            val breadcrumb: TextView,
            val title: TextView,
            val summary: TextView,
        ) : RecyclerView.ViewHolder(itemView)
    }
}
