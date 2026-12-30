package io.nekohasekai.sagernet.ui.settings

import io.nekohasekai.sagernet.ui.showUserMessage
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.annotation.XmlRes
import androidx.core.graphics.ColorUtils
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import androidx.preference.TwoStatePreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.preference.EditTextPreferenceModifiers
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ui.ValidationForm
import io.nekohasekai.sagernet.validation.Rule
import moe.matsuri.nb4a.ui.EditConfigPreference
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme

// Apply row decorations on every bind, including visible rows updated by a preference change.
@Suppress("RestrictedApi")
internal class SettingsRowAdapter(screen: PreferenceScreen) : PreferenceGroupAdapter(screen) {
    var decorate: ((View, Preference) -> Unit)? = null

    override fun onBindViewHolder(holder: PreferenceViewHolder, position: Int) {
        super.onBindViewHolder(holder, position)
        getItem(position)?.let { decorate?.invoke(holder.itemView, it) }
    }
}

/**
 * One settings sub-screen bound to the configuration store. Sub-classes wire their preferences in [bind]; values
 * that shape the generated config prompt a service reload after a change.
 */
abstract class SettingsScreenFragment(@XmlRes private val preferences: Int) : PreferenceFragmentCompat() {

    override fun onCreateAdapter(preferenceScreen: PreferenceScreen): androidx.recyclerview.widget.RecyclerView.Adapter<*> =
        SettingsRowAdapter(preferenceScreen)

    private var resumedWithThisView = false

    // Fragment enter animations can delay onResume until after the first visible frames.
    protected open fun refreshScreenState() {}

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        resumedWithThisView = false
        refreshScreenState()
        super.onViewCreated(view, savedInstanceState)
        listView.itemAnimator = null
        applyExpressiveSettingsStyle()
        val highlightKey = arguments?.getString(ARG_HIGHLIGHT_KEY)
        if (!highlightKey.isNullOrEmpty()) {
            arguments?.remove(ARG_HIGHLIGHT_KEY)
            scrollAndHighlightPreference(highlightKey)
        }
    }

    private fun scrollAndHighlightPreference(key: String) {
        scrollToPreference(key)
        listView?.postDelayed({
            if (!isAdded) return@postDelayed
            val rv = listView ?: return@postDelayed
            val adapter = rv.adapter as? PreferenceGroup.PreferencePositionCallback ?: return@postDelayed
            val pos = adapter.getPreferenceAdapterPosition(key)
            if (pos < 0) return@postDelayed
            rv.scrollToPosition(pos)
            rv.post {
                if (!isAdded) return@post
                val holder = rv.findViewHolderForAdapterPosition(pos) ?: return@post
                val itemView = holder.itemView
                val accent = requireContext().getColorAttr(androidx.appcompat.R.attr.colorPrimary)
                val highlight = ColorDrawable(ColorUtils.setAlphaComponent(accent, 76))
                highlight.setBounds(0, 0, itemView.width, itemView.height)
                itemView.overlay.add(highlight)
                ValueAnimator.ofInt(76, 0).apply {
                    duration = 1400L
                    startDelay = 250L
                    addUpdateListener { anim ->
                        highlight.alpha = anim.animatedValue as Int
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            itemView.overlay.remove(highlight)
                        }
                    })
                    start()
                }
            }
        }, 120L)
    }

    private var form: ValidationForm? = null

    /**
     * The screen's checks (the desktop dialogs' Validation::Form). The screen saves on every change, so errors refuse
     * the value at commit ([gateText], [gateInt], [ValidationForm.Field.gate]) and warnings are shown on the row. It
     * starts after [bind] with everything marked, as the desktop dialogs mark everything when they open.
     */
    protected val validation: ValidationForm
        get() = form ?: ValidationForm(this).also { form = it }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.preferenceDataStore = DataStore.configurationStore
        beforeInflate()
        setPreferencesFromResource(preferences, rootKey)
        bind()
        form?.let {
            it.start()
            it.markAll()
        }
    }

    protected open fun beforeInflate() {}

    protected abstract fun bind()

    override fun onResume() {
        super.onResume()
        if (!resumedWithThisView) {
            resumedWithThisView = true
            return
        }
        refreshScreenState()
        // The JSON editors write from their own activity.
        preferenceScreen?.let { screen ->
            for (i in 0 until screen.preferenceCount) refreshEditors(screen.getPreference(i))
        }
    }

    private fun refreshEditors(preference: Preference) {
        if (preference is EditConfigPreference) preference.notifyChanged()
        if (preference is PreferenceGroup) {
            for (i in 0 until preference.preferenceCount) refreshEditors(preference.getPreference(i))
        }
    }

    protected fun <T : Preference> pref(key: String): T = findPreference(key)!!

    protected fun toast(@StringRes message: Int, vararg args: Any) {
        showUserMessage(requireContext(), getString(message, *args), Toast.LENGTH_SHORT)
    }

    /** A change of any of [keys] prompts a service reload. */
    protected fun reloadOn(vararg keys: String) {
        for (key in keys) {
            findPreference<Preference>(key)?.setOnPreferenceChangeListener { _, _ ->
                needReload()
                true
            }
        }
    }

    /**
     * Text input of [key] is trimmed and checked with [valid]: a rejected value shows [invalid] (formatted with the
     * value) and is not saved; an accepted one prompts a service reload when [reload].
     */
    protected fun checkText(
        key: String,
        @StringRes invalid: Int,
        reload: Boolean = true,
        valid: (String) -> Boolean,
    ) {
        val preference = findPreference<EditTextPreference>(key) ?: return
        preference.setOnPreferenceChangeListener { _, newValue ->
            val raw = newValue?.toString().orEmpty()
            val value = raw.trim()
            if (!valid(value)) {
                toast(invalid, value)
                return@setOnPreferenceChangeListener false
            }
            if (reload) needReload()
            if (value != raw) {
                // setText persists without calling the listener again.
                preference.text = value
                return@setOnPreferenceChangeListener false
            }
            true
        }
    }

    /** A setting stored as an integer: blank input stores [blankAs], anything else must pass [valid]. */
    protected fun checkInt(
        key: String,
        @StringRes invalid: Int,
        reload: Boolean = true,
        blankAs: Int? = null,
        valid: (Int) -> Boolean,
    ) {
        val preference = findPreference<EditTextPreference>(key) ?: return
        preference.setOnBindEditTextListener(EditTextPreferenceModifiers.Number)
        preference.setOnPreferenceChangeListener { _, newValue ->
            val raw = newValue?.toString().orEmpty().trim()
            val value = if (raw.isEmpty() && blankAs != null) blankAs else raw.toIntOrNull()
            if (value == null || !valid(value)) {
                toast(invalid, raw)
                return@setOnPreferenceChangeListener false
            }
            if (reload) needReload()
            if (value.toString() != newValue?.toString()) {
                preference.text = value.toString()
                return@setOnPreferenceChangeListener false
            }
            true
        }
    }

    /**
     * [checkText] refusing with [rule]'s own message; [valid] (with the [invalid] toast) only catches what the stored
     * setting cannot hold although the rule accepts it.
     */
    protected fun gateText(
        key: String,
        rule: Rule,
        reload: Boolean = true,
        @StringRes invalid: Int = R.string.invalid_value,
        valid: (String) -> Boolean = { true },
    ): ValidationForm.Field {
        checkText(key, invalid, reload, valid)
        return validation.bind(key, rule).gate()
    }

    /** [checkInt] refusing with [rule]'s own message; blank stores [blankAs] when the rule lets it through. */
    protected fun gateInt(key: String, rule: Rule, reload: Boolean = true, blankAs: Int? = null): ValidationForm.Field {
        checkInt(key, R.string.invalid_number, reload, blankAs) { true }
        return validation.bind(key, rule).gate()
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        val kind = when (preference) {
            is SplitSwitchPreference -> HapticHelper.HapticKind.TAP
            is TwoStatePreference -> HapticHelper.switchKind(preference.isChecked)
            else -> HapticHelper.HapticKind.TAP
        }
        if (preference.key !in setOf("haptic_enabled", "haptic_strength")) {
            HapticHelper.perform(context, view, kind)
        }
        return super.onPreferenceTreeClick(preference)
    }

    /** The refusal dialog of a gate, for checks a [ValidationForm.Field.gate] cannot express. */
    protected fun refuse(preference: Preference, message: String) {
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(preference.title?.toString()?.ifEmpty { null } ?: getString(R.string.validation_form_title))
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener {
            ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog)
        }
        dialog.show()
    }

    companion object {
        const val ARG_TITLE = "title"
        const val ARG_HIGHLIGHT_KEY = "highlightKey"
    }
}

fun PreferenceFragmentCompat.applyPreferenceIconTint() {
    applyExpressiveSettingsStyle()
}
