package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.os.Bundle
import io.nekohasekai.sagernet.Action
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.ktx.runOnMainDispatcher
import io.nekohasekai.sagernet.widget.ExitIp

class SwitchActivity : ThemedActivity(R.layout.layout_empty),
    ConfigurationFragment.SelectCallback, SagerConnection.Callback {

    companion object {
        const val EXTRA_COMPACT = "compact"
    }

    private val connection = SagerConnection(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)

    override val isDialog = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState != null) return
        supportFragmentManager.beginTransaction()
            .replace(
                R.id.fragment_holder,
                ConfigurationFragment.forSelection(null, R.string.action_switch)
            )
            .commitAllowingStateLoss()
    }

    override fun onStart() {
        super.onStart()
        connection.connect(this, this)
        val metrics = resources.displayMetrics
        val compact = intent.getBooleanExtra(EXTRA_COMPACT, false)
        val width = (metrics.widthPixels * 0.94f).toInt().let {
            if (compact) minOf(it, (400 * metrics.density).toInt()) else it
        }
        val height = if (compact) {
            minOf((metrics.heightPixels * 0.65f).toInt(), (500 * metrics.density).toInt())
        } else (metrics.heightPixels * 0.84f).toInt()
        window?.setLayout(width, height)
    }

    override fun onStop() {
        connection.disconnect(this)
        super.onStop()
    }

    override fun onServiceConnected(service: ISagerNetService) {
        val state = runCatching { BaseService.State.entries.getOrNull(service.state) }.getOrNull() ?: return
        DataStore.serviceState = state
        refreshPicker()
    }

    override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) = refreshPicker()

    private fun refreshPicker() {
        val picker = supportFragmentManager.findFragmentById(R.id.fragment_holder) as? ConfigurationFragment
        picker?.refreshProfileState()
    }

    /** A running service switches in place (a no-op for its own profile); a stopped one only changes the selection. */
    override fun returnProfile(profileId: Long) {
        val old = DataStore.selectedProxy
        if (old != profileId) {
            DataStore.selectedProxy = profileId
            ExitIp.clear()
            LiveHistory.clear()
        }
        runOnMainDispatcher {
            ProfileManager.postUpdate(old, true)
            ProfileManager.postUpdate(profileId, true)
        }
        sendBroadcast(
            Intent(Action.SWITCH_PROFILE).setPackage(packageName).putExtra(Action.EXTRA_PROFILE_ID, profileId)
        )
        finish()
    }
}
