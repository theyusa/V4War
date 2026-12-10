package io.nekohasekai.sagernet.ui

import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.text.InputType
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceDataStore
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.backup.WebDavBackup
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.snackbar
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.settings.applyExpressiveSettingsStyle
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.snackbar.Snackbar

class WebDAVSettingsActivity : ThemedActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.layout_webdav_settings)
        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            findViewById(android.R.id.content),
            getString(R.string.webdav_settings),
        )

        supportFragmentManager.beginTransaction()
            .replace(R.id.settings, WebDAVSettingsFragment())
            .commit()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    class WebDAVSettingsFragment : PreferenceFragmentCompat(), PreferenceFragmentCompat.OnPreferenceStartFragmentCallback {
        private var lastClickTime = 0L
        private val DEBOUNCE_TIME = 1000L  // ignore repeated taps within a second
        private var isFragmentAlive = true

        private fun isClickAllowed(): Boolean {
            val currentTime = System.currentTimeMillis()
            val isAllowed = currentTime - lastClickTime > DEBOUNCE_TIME
            if (isAllowed) {
                lastClickTime = currentTime
            }
            return isAllowed
        }

        override fun onDestroy() {
            isFragmentAlive = false
            super.onDestroy()
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            listView.applyListInsets()
            applyExpressiveSettingsStyle()
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceManager.preferenceDataStore = DataStore.configurationStore
            addPreferencesFromResource(R.xml.webdav_preferences)
            
            findPreference<EditTextPreference>("webdavServer")?.apply {
                setOnBindEditTextListener { editText ->
                    editText.setSingleLine()
                    editText.setSelection(editText.text.length)
                }
                summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
            }
            
            findPreference<EditTextPreference>("webdavUsername")?.apply {
                setOnBindEditTextListener { editText ->
                    editText.setSingleLine()
                    editText.setSelection(editText.text.length)
                }
                summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
            }
            
            findPreference<EditTextPreference>("webdavPassword")?.apply {
                setOnBindEditTextListener { editText ->
                    editText.setSingleLine()
                    editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    editText.setSelection(editText.text.length)
                }
                // Masked summary, like the other password fields
                summaryProvider = GroupSettingsActivity.PasswordSummaryProvider
            }
            
            findPreference<EditTextPreference>("webdavPath")?.apply {
                setOnBindEditTextListener { editText ->
                    editText.setSingleLine()
                    editText.setSelection(editText.text.length)
                }
                summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
            }

            findPreference<EditTextPreference>(Key.DEVICE_NAME)?.apply {
                setOnBindEditTextListener { editText ->
                    editText.setSingleLine()
                    editText.hint = DataStore.defaultDeviceName()
                    editText.setSelection(editText.text.length)
                }
                summaryProvider = Preference.SummaryProvider<EditTextPreference> { preference ->
                    preference.text?.trim()?.takeIf { it.isNotEmpty() }
                        ?: getString(R.string.webdav_device_name_default, DataStore.defaultDeviceName())
                }
            }

            findPreference<Preference>("webdavTest")?.setOnPreferenceClickListener {
                if (isClickAllowed()) {
                    testWebDAV()
                } else {
                    io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.styleExpressiveSnackbar(
                        Snackbar.make(requireView(), R.string.try_again_later, Snackbar.LENGTH_SHORT),
                    ).show()
                }
                true
            }
        }

        private var testJob: Job? = null

        private fun testWebDAV() {
            testJob?.cancel()
            testJob = viewLifecycleOwner.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val dav = WebDavBackup.configured()
                            ?: throw Exception(app.getString(R.string.webdav_server_empty))
                        dav.check()
                    }
                    view?.let { root ->
                        io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.styleExpressiveSnackbar(
                            Snackbar.make(
                                root,
                                getString(R.string.webdav_test_success),
                                Snackbar.LENGTH_SHORT
                            ),
                        ).show()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    view?.let { root ->
                        io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.styleExpressiveSnackbar(
                            Snackbar.make(
                                root,
                                getString(R.string.webdav_test_failed, e.readableMessage),
                                Snackbar.LENGTH_SHORT
                            ),
                        ).show()
                    }
                }
            }
        }

        override fun onPreferenceStartFragment(caller: PreferenceFragmentCompat, pref: Preference): Boolean {
            return false
        }
    }
}
