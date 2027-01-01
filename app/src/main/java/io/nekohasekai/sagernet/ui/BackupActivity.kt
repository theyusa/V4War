package io.nekohasekai.sagernet.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper

/**
 * Standalone host activity for [BackupFragment], launched from the Tools "Sistem" category
 * or directly from Settings / backup file open intents.
 */
class BackupActivity : ThemedActivity() {

    companion object {
        private const val EXTRA_RESTORE_URI = "restore_uri"

        fun createIntent(context: Context, restoreUri: Uri? = null): Intent {
            return Intent(context, BackupActivity::class.java).apply {
                if (restoreUri != null) putExtra(EXTRA_RESTORE_URI, restoreUri)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        layoutInflater.inflate(R.layout.layout_appbar, root, true)

        val container = FrameLayout(this).apply {
            id = android.R.id.content.let { R.id.fragment_holder }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        root.addView(container)
        setContentView(root)

        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            root,
            getString(R.string.tools_tab_backup),
        )

        if (savedInstanceState == null) {
            @Suppress("DEPRECATION")
            val restoreUri = intent?.getParcelableExtra<Uri>(EXTRA_RESTORE_URI)
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_holder, BackupFragment.newInstance(restoreUri))
                .commit()
        }
    }
}
