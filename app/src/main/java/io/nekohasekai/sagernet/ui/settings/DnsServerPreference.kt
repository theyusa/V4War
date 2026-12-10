package io.nekohasekai.sagernet.ui.settings

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.res.TypedArrayUtils
import androidx.core.graphics.ColorUtils
import androidx.preference.EditTextPreference
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DnsPreset
import io.nekohasekai.sagernet.database.DnsProtocol
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.outbound.config.DnsServers
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme

/**
 * A DNS server setting whose click opens an expressive M3 BottomSheet picker with protocol filter chips,
 * provider cards, recent history, and a validated custom address input.
 */
class DnsServerPreference
@JvmOverloads
constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = TypedArrayUtils.getAttr(
        context, androidx.preference.R.attr.editTextPreferenceStyle,
        android.R.attr.editTextPreferenceStyle,
    ),
    defStyleRes: Int = 0,
) : EditTextPreference(context, attrs, defStyleAttr, defStyleRes) {

    var suggestions: () -> List<String> = { emptyList() }
    var presets: () -> List<DnsPreset> = { emptyList() }
    var allowEmpty: Boolean = false

    override fun onClick() {
        showDnsPickerSheet()
    }

    private fun showDnsPickerSheet() {
        val ctx = context
        val dialog = BottomSheetDialog(ctx)
        val isNight = Theme.usingNightMode(ctx)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(ctx)
        val sheetBg = Theme.resolveCardBackground(ctx)
        val nestedBg = Theme.resolveNestedBoxBackground(ctx)
        val primaryInk = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = ctx.getColorAttr(android.R.attr.textColorSecondary)
        val strokeBase = Theme.resolveCardStrokeColor(ctx, selected = false)

        val dp = { v: Int -> (v * ctx.resources.displayMetrics.density).toInt() }
        val currentValue = text.orEmpty().trim()
        val items = presets().ifEmpty {
            suggestions().map { addr ->
                DnsPreset(addr, addr, inferProtocol(addr))
            }
        }

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(18))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                val r = dp(28).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setColor(sheetBg)
            }
        }

        // Drag handle pill
        root.addView(
            View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(12)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(2).toFloat()
                    setColor(ColorUtils.setAlphaComponent(secondaryInk, 90))
                }
            },
        )

        // Header title & subtitle
        root.addView(
            TextView(ctx).apply {
                text = title
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(primaryInk)
                setPadding(dp(2), 0, dp(2), dp(2))
            },
        )

        val subtitleText = dialogMessage?.toString()?.takeIf { it.isNotBlank() }
            ?: ctx.getString(R.string.dns_server_list_hint)
        root.addView(
            TextView(ctx).apply {
                text = subtitleText
                textSize = 12.5f
                setTextColor(secondaryInk)
                setPadding(dp(2), 0, dp(2), dp(12))
            },
        )

        // Custom input + Apply row
        val inputRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }

        val inputLayout = TextInputLayout(
            ctx,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            hint = ctx.getString(R.string.dns_custom_address_hint)
            endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
            setBoxCornerRadii(dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat())
        }

        val inputEdit = TextInputEditText(inputLayout.context).apply {
            setText(currentValue)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 2
            typeface = Typeface.MONOSPACE
            textSize = 13.5f
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        inputLayout.addView(inputEdit)

        fun commitAddress(raw: String) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() && allowEmpty) {
                if (callChangeListener("")) {
                    text = ""
                }
                dialog.dismiss()
                return
            }
            val problem = DnsServers.dnsAddressListProblem(trimmed)
            if (problem.isNotEmpty()) {
                inputLayout.error = problem
                HapticHelper.perform(ctx, inputLayout, HapticHelper.HapticKind.TAP)
                return
            }
            val normalized = DnsServers.normalizeDnsAddressList(trimmed)
            val accepted = callChangeListener(normalized)
            if (accepted || text == normalized) {
                if (accepted) text = normalized
                HapticHelper.perform(ctx, inputLayout, HapticHelper.HapticKind.SELECTION)
                dialog.dismiss()
            }
        }

        inputEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (inputLayout.error != null) inputLayout.error = null
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        inputEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitAddress(inputEdit.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        val applyBtn = MaterialButton(ctx).apply {
            text = ctx.getString(R.string.apply)
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, dp(52)).apply {
                topMargin = dp(4)
            }
            ExpressiveSettingsHelper.stylePrimaryButton(this)
            setOnClickListener {
                commitAddress(inputEdit.text?.toString().orEmpty())
            }
        }

        inputRow.addView(inputLayout)
        inputRow.addView(applyBtn)
        root.addView(inputRow)

        // Protocol filter chips
        val availableProtocols = items.map { it.protocol }.distinct()
        var selectedProtocol: DnsProtocol? = null
        val listContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }

        fun renderPresets() {
            listContainer.removeAllViews()
            val filtered = if (selectedProtocol == null) items else items.filter { it.protocol == selectedProtocol }
            filtered.forEachIndexed { index, preset ->
                val isSelected = preset.address == currentValue
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        if (index > 0) topMargin = dp(8)
                    }
                    setPadding(dp(14), dp(11), dp(12), dp(11))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(16).toFloat()
                        setColor(
                            if (isSelected) ColorUtils.setAlphaComponent(accent, if (isNight) 44 else 28) else nestedBg,
                        )
                        setStroke(
                            dp(1),
                            if (isSelected) ColorUtils.setAlphaComponent(accent, if (isNight) 175 else 135) else strokeBase,
                        )
                    }
                    setOnClickListener {
                        commitAddress(preset.address)
                    }
                }

                val textCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                }

                val topLine = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                topLine.addView(
                    TextView(ctx).apply {
                        text = preset.name
                        textSize = 14.5f
                        typeface = Typeface.create(
                            if (isSelected) "sans-serif-medium" else "sans-serif",
                            Typeface.NORMAL,
                        )
                        setTextColor(if (isSelected) accent else primaryInk)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(8)
                        }
                    },
                )

                val badgeColor = when (preset.protocol) {
                    DnsProtocol.DOH, DnsProtocol.DOQ -> accent
                    DnsProtocol.DOT -> ExpressiveSettingsHelper.resolveSemanticColor(
                        ctx,
                        ExpressiveSettingsHelper.SemanticRole.INFO,
                    )
                    DnsProtocol.MULTI -> ExpressiveSettingsHelper.resolveSemanticColor(
                        ctx,
                        ExpressiveSettingsHelper.SemanticRole.SUCCESS,
                    )
                    else -> secondaryInk
                }
                topLine.addView(
                    TextView(ctx).apply {
                        text = preset.protocol.label
                        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
                        ExpressiveSettingsHelper.styleExpressiveBadge(
                            this,
                            badgeColor,
                            10f,
                        )
                    },
                )
                textCol.addView(topLine)

                if (preset.address.isNotEmpty()) {
                    textCol.addView(
                        TextView(ctx).apply {
                            text = preset.address
                            textSize = 12f
                            typeface = Typeface.MONOSPACE
                            setTextColor(secondaryInk)
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, dp(3), 0, 0)
                        },
                    )
                }

                if (preset.note.isNotEmpty()) {
                    textCol.addView(
                        TextView(ctx).apply {
                            text = preset.note
                            textSize = 11.5f
                            setTextColor(ColorUtils.setAlphaComponent(secondaryInk, 200))
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, dp(2), 0, 0)
                        },
                    )
                }

                card.addView(textCol)

                if (isSelected) {
                    card.addView(
                        ImageView(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                                marginStart = dp(10)
                            }
                            setImageResource(R.drawable.ic_baseline_check_circle_24)
                            setColorFilter(accent)
                        },
                    )
                } else if (preset.address.isNotEmpty()) {
                    card.addView(
                        ImageView(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                                marginStart = dp(6)
                            }
                            setPadding(dp(6), dp(6), dp(6), dp(6))
                            setImageResource(R.drawable.ic_image_edit)
                            setColorFilter(secondaryInk)
                            contentDescription = ctx.getString(R.string.edit)
                            setOnClickListener {
                                HapticHelper.perform(ctx, this, HapticHelper.HapticKind.TAP)
                                inputEdit.setText(preset.address)
                                inputEdit.setSelection(preset.address.length)
                                inputEdit.requestFocus()
                            }
                        },
                    )
                }

                listContainer.addView(card)
            }
        }

        if (availableProtocols.size > 1) {
            val chipScroll = HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            }
            val chipGroup = ChipGroup(ctx).apply {
                isSingleSelection = true
                isSelectionRequired = true
                isSingleLine = true
            }

            fun addFilterChip(label: String, protocol: DnsProtocol?, checked: Boolean) {
                val chip = Chip(ctx).apply {
                    text = label
                    isCheckable = true
                    isChecked = checked
                    ExpressiveSettingsHelper.styleExpressiveChip(this, 12f)
                    setOnClickListener {
                        HapticHelper.perform(ctx, this, HapticHelper.HapticKind.TAP)
                        selectedProtocol = protocol
                        renderPresets()
                    }
                }
                chipGroup.addView(chip)
            }

            addFilterChip(ctx.getString(R.string.dns_filter_all), null, checked = true)
            availableProtocols.forEach { protocol ->
                addFilterChip(protocol.label, protocol, checked = false)
            }

            chipScroll.addView(chipGroup)
            root.addView(chipScroll)
        }

        renderPresets()

        val scrollView = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            addView(listContainer)
        }
        root.addView(scrollView)

        dialog.setContentView(root)
        dialog.behavior.apply {
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
        }
        dialog.show()
    }

    private fun inferProtocol(address: String): DnsProtocol {
        val lower = address.trim().lowercase()
        return when {
            ',' in lower -> DnsProtocol.MULTI
            lower.startsWith("https://") || lower.startsWith("h3://") -> DnsProtocol.DOH
            lower.startsWith("tls://") -> DnsProtocol.DOT
            lower.startsWith("quic://") -> DnsProtocol.DOQ
            lower.startsWith("local") || lower.startsWith("dhcp://") || lower.isEmpty() -> DnsProtocol.SYSTEM
            else -> DnsProtocol.UDP
        }
    }
}
