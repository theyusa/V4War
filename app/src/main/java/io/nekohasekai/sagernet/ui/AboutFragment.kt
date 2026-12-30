package io.nekohasekai.sagernet.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.util.Linkify
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.updateLayoutParams
import io.nekohasekai.sagernet.ktx.dp2px
import androidx.core.view.GravityCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.AppBarLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.CoreRuntime
import io.nekohasekai.sagernet.bg.CoreServiceClient
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.LayoutAboutBinding
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.snackbar
import io.nekohasekai.sagernet.ui.settings.AppUpdateSettingsFragment
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.update.UpdateChecker
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.applyListInsets

class AboutFragment : ToolbarFragment(R.layout.layout_about) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val ctx = requireContext()
        val binding = LayoutAboutBinding.bind(view)
        val screenBg = if (io.nekohasekai.sagernet.database.DataStore.liveBackground != 0) Color.TRANSPARENT
        else if (Theme.isBlackTheme(ctx)) Color.BLACK
        else ctx.getColorAttr(android.R.attr.colorBackground)
        view.setBackgroundColor(screenBg)

        val appbar = view.findViewById<AppBarLayout>(R.id.appbar)
        appbar?.setBackgroundColor(screenBg)
        toolbar?.visibility = View.GONE
        ExpressiveSettingsHelper.attachFloatingPillHeader(appbar, ctx)?.update(
            context = ctx,
            title = getString(R.string.menu_about),
            iconRes = R.drawable.ic_navigation_menu,
            contentDescription = getString(R.string.navigation_open_drawer),
        ) {
            (activity as? MainActivity)?.binding?.drawerLayout?.openDrawer(GravityCompat.START)
        }

        binding.aboutScroll.applyListInsets()

        listOf(
            binding.titleCard,
            binding.cardAboutVersion,
            binding.cardAboutProject,
            binding.cardAboutLicense,
        ).forEach { ExpressiveSettingsHelper.styleExpressiveCard(it, cornerRadiusDp = 20f) }

        ExpressiveSettingsHelper.styleExpressiveBadge(binding.aboutVersionBadge)
        binding.aboutVersionBadge.text = SagerNet.appVersionNameForDisplay
        val accent = ExpressiveSettingsHelper.resolveAccentColor(ctx)
        binding.textAboutProjectHeader.setTextColor(accent)
        binding.aboutSlogan.setTextColor(accent)
        binding.aboutDivider.setBackgroundColor(accent)
        val config = resources.configuration
        if (config.screenWidthDp / config.fontScale < 320f) {
            binding.aboutHeader.orientation = LinearLayout.VERTICAL
            binding.aboutDivider.visibility = View.GONE
            binding.aboutSlogan.updateLayoutParams<LinearLayout.LayoutParams> {
                width = LinearLayout.LayoutParams.MATCH_PARENT
                weight = 0f
                topMargin = dp2px(10)
            }
        }

        ExpressiveSettingsHelper.applySquircleIcon(binding.iconAboutVersion, R.drawable.ic_baseline_update_24, sizeDp = 36, iconSizeDp = 19)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconAboutUpdate, R.drawable.ic_baseline_download_24, sizeDp = 36, iconSizeDp = 19)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconAboutCore, R.drawable.ic_baseline_layers_24, sizeDp = 36, iconSizeDp = 19)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconAboutProtocols, R.drawable.ic_baseline_security_24, sizeDp = 36, iconSizeDp = 19)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconAboutGithub, R.drawable.ic_baseline_code_24, sizeDp = 36, iconSizeDp = 19)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconAboutWebsite, R.drawable.baseline_public_24, sizeDp = 36, iconSizeDp = 19)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconAboutTelegram, R.drawable.ic_about_telegram, sizeDp = 36, iconSizeDp = 19)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconAboutSupport, R.drawable.ic_baseline_favorite_24, sizeDp = 36, iconSizeDp = 19)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconAboutLicense, R.drawable.ic_baseline_menu_book_24, sizeDp = 36, iconSizeDp = 19)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.boxLicense, cornerRadiusDp = 14f)

        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "universal"
        binding.textAboutVersionValue.text =
            "${SagerNet.appVersionNameForDisplay} (${BuildConfig.VERSION_CODE}) · $abi · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        val appDetails = "V4War\n" + getString(
            R.string.about_protocols_env_line,
            SagerNet.appVersionNameForDisplay, BuildConfig.VERSION_CODE, BuildConfig.APPLICATION_ID,
            abi, Build.VERSION.RELEASE, Build.VERSION.SDK_INT,
        )
        binding.aboutVersionRow.copyOnHold { appDetails }
        binding.aboutVersionRow.setHapticClickListener {
            showDetails(R.string.about_details, appDetails, action = R.string.about_releases) {
                openLink(UpdateChecker.RELEASES_PAGE)
            }
        }

        if (BuildConfig.IN_APP_UPDATER) {
            binding.aboutUpdateRow.visibility = View.VISIBLE
            binding.textAboutUpdateChannel.setText(
                if (DataStore.allowBetaUpdate) R.string.update_channel_beta
                else R.string.update_channel_stable,
            )
            fun updateDetails() = "${binding.textAboutUpdateChannel.text}\n${UpdateChecker.RELEASES_PAGE}"
            binding.aboutUpdateRow.copyOnHold { updateDetails() }
            binding.aboutUpdateRow.setHapticClickListener {
                showDetails(R.string.settings_app_update, updateDetails(), action = R.string.about_update_settings) {
                    (activity as? MainActivity)?.openSettingsScreen(
                        AppUpdateSettingsFragment::class.java.name,
                        getString(R.string.settings_app_update),
                    )
                }
            }
        } else {
            binding.aboutUpdateRow.visibility = View.GONE
        }

        var resolvedCoreVersions = "sing-box · Xray"
        binding.textAboutCoreTitle.setText(R.string.about_cores)
        val ref = BuildConfig.V4WAR_CORE_REF
        fun coreDetails() = "$resolvedCoreVersions\n${getString(R.string.about_ref)} · $ref"
        binding.textAboutCoreValue.text = resolvedCoreVersions
        binding.aboutCoreRow.copyOnHold { ref }
        binding.aboutCoreRow.setHapticClickListener {
            val sections = resolvedCoreVersions.split(" · ").map { part ->
                val item = part.trim()
                when {
                    item.startsWith("sing-box ", true) -> AboutSection("sing-box", item.substringAfter(' '), R.drawable.ic_baseline_layers_24)
                    item.startsWith("xray ", true) -> AboutSection("Xray", item.substringAfter(' '), R.drawable.ic_baseline_alt_route_24)
                    item.startsWith("go", true) -> AboutSection("Go", item.drop(2), R.drawable.ic_baseline_code_24)
                    else -> AboutSection("", item, R.drawable.ic_baseline_layers_24)
                }
            } + AboutSection(getString(R.string.about_ref), shortRef(ref), 0, reference = true)
            showAboutDialog(ctx, R.string.about_cores, sections,
                onCopy = { copyText(coreDetails()) }, onReference = { copyText(ref) })
        }

        fun protocols() = listOf(
            AboutSection(getString(R.string.about_proxies),
                "VLESS, VMess, Trojan, Shadowsocks (2022), AnyTLS, Snell 4/6, ShadowTLS, SOCKS4/4a/5, HTTP(S)",
                R.drawable.ic_baseline_layers_24),
            AboutSection(getString(R.string.about_quic),
                "Hysteria 1/2, TUIC, MASQUE, TrustTunnel, WARP", R.drawable.ic_baseline_speed_24),
            AboutSection(getString(R.string.about_vpn),
                "WireGuard, AmneziaWG, Tailscale (Headscale), OpenVPN, OpenConnect, SSH",
                R.drawable.ic_baseline_security_24),
            AboutSection(getString(R.string.about_plugins),
                PluginManager.SUPPORTED_CATALOG.joinToString(", ") { it.displayName }, R.drawable.ic_baseline_extension_24),
            AboutSection(getString(R.string.about_transport),
                "TCP, WebSocket, gRPC, HTTPUpgrade, XHTTP, mKCP, TLS, uTLS, REALITY, ECH, XTLS Vision, FinalMask",
                R.drawable.ic_baseline_code_24),
            AboutSection(getString(R.string.about_routing),
                "DoH, DoT, DoQ, DoH3, Fake-IP\n" + getString(R.string.about_routes), R.drawable.ic_action_dns),
        )
        fun report(sections: List<AboutSection>) = sections.joinToString("\n\n") {
            it.title + "\n" + it.value
        } + "\n\n" + coreDetails() + "\n\n" + appDetails
        binding.aboutProtocolsRow.copyOnHold { report(protocols()) }
        binding.aboutProtocolsRow.setHapticClickListener {
            val sections = protocols()
            showAboutDialog(ctx, R.string.about_protocols_title, sections, onCopy = { copyText(report(sections)) })
        }

        fun directLink(row: View, url: String) {
            row.copyOnHold { url }
            row.setHapticClickListener { openLink(url) }
        }
        directLink(binding.aboutGithubRow, REPOSITORY)
        directLink(binding.aboutWebsiteRow, "https://v4war.theyusa.tr")
        binding.aboutTelegramHandle.text = TELEGRAM.removePrefix("https://")
        binding.aboutTelegramRow.copyOnHold { TELEGRAM }
        binding.aboutTelegramRow.setHapticClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?domain=${TELEGRAM.substringAfterLast('/')}")))
            } catch (_: ActivityNotFoundException) {
                openLink(TELEGRAM)
            }
        }
        binding.aboutSupportRow.copyOnHold { REPOSITORY }
        binding.aboutSupportRow.setHapticClickListener {
            val message = "${getString(R.string.about_support_hint)}\n\n$REPOSITORY"
            showDetails(R.string.support_throne, message, REPOSITORY, R.string.about_open) {
                openLink(REPOSITORY)
            }
        }

        binding.license.maxLines = LICENSE_COLLAPSED_MAX_LINES
        var isLicenseExpanded = false
        binding.licenseToggle.setOnClickListener {
            val scrollY = binding.aboutScroll.scrollY
            isLicenseExpanded = !isLicenseExpanded
            HapticHelper.switchChanged(it, isLicenseExpanded)
            binding.license.maxLines = if (isLicenseExpanded) {
                Int.MAX_VALUE
            } else {
                LICENSE_COLLAPSED_MAX_LINES
            }
            binding.licenseIndicator.animate()
                .rotation(if (isLicenseExpanded) 180f else 0f)
                .setDuration(180L)
                .start()
            binding.aboutScroll.doOnPreDraw {
                binding.aboutScroll.scrollTo(0, scrollY)
            }
        }

        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val coreVersions = CoreRuntime.normalizeCoreVersionsSummary(
                withContext(Dispatchers.IO) {
                    val cache = java.io.File(appContext.filesDir, "core_versions.txt")
                    val cached = runCatching { if (cache.isFile) cache.readText().trim() else "" }.getOrDefault("")
                    cached.ifEmpty {
                        runCatching {
                            CoreServiceClient.call { it.coreVersions() }.trim()
                        }.getOrDefault("").ifEmpty { "sing-box · Xray" }
                    }
                }
            )
            resolvedCoreVersions = coreVersions
            binding.textAboutCoreValue.text = coreVersions.split(" · ")
                .filter { it.startsWith("sing-box ", true) || it.startsWith("xray ", true) }
                .joinToString("\n") { part ->
                    val name = if (part.startsWith("xray ", true)) "Xray" else "sing-box"
                    "$name ${part.substringAfter(' ').substringBefore(" (")}"
                }.ifEmpty { coreVersions }

            val license = withContext(Dispatchers.IO) {
                runCatching {
                    appContext.assets.open("LICENSE").bufferedReader().use { it.readText() }
                }.getOrDefault("")
            }
            if (license.isNotEmpty()) {
                binding.license.text = license
                binding.copyLicense.visibility = View.VISIBLE
                binding.copyLicense.setHapticClickListener { copyText(license) }
                binding.licenseToggle.copyOnHold { license }
                Linkify.addLinks(binding.license, Linkify.EMAIL_ADDRESSES or Linkify.WEB_URLS)
            }
        }
    }

    private fun showDetails(
        title: Int,
        message: String,
        clipboard: String = message,
        action: Int? = null,
        onAction: () -> Unit = {},
    ) {
        showAboutDialog(requireContext(), title, listOf(AboutSection("", message, 0)),
            onCopy = { copyText(clipboard) }, action = action, onAction = onAction)
    }

    private fun View.copyOnHold(value: () -> String) {
        setOnLongClickListener {
            copyText(value())
            true
        }
    }

    private fun openLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            snackbar(R.string.about_open_error).show()
        }
    }

    /** A commit hash is shortened to 8 characters, a branch or tag name stays as it is. */
    private fun shortRef(ref: String): String =
        if (ref.length == 40 && ref.all { it in '0'..'9' || it in 'a'..'f' }) ref.take(8) else ref

    private fun copyText(text: String) {
        val copied = SagerNet.trySetPrimaryClip(text)
        // Android 13+ confirms a clipboard copy itself
        if (copied && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        snackbar(if (copied) R.string.grp_copied else R.string.about_copy_error).show()
    }

    companion object {
        private const val REPOSITORY = "https://github.com/theyusa/V4War"
        private const val TELEGRAM = "https://t.me/v4war"
        private const val LICENSE_COLLAPSED_MAX_LINES = 8
    }
}
