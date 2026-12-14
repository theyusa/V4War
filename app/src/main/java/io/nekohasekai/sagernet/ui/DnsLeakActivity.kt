package io.nekohasekai.sagernet.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.color.MaterialColors
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.ActivityDnsLeakBinding
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.newHttpClient
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.toolbox.IpLookupEngine
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress

class DnsLeakActivity : ThemedActivity() {

    private lateinit var binding: ActivityDnsLeakBinding
    private var testJob: Job? = null
    private var refreshAction: ExpressiveSettingsHelper.FloatingPillAction? = null
    private var shieldPulseAnim: ObjectAnimator? = null
    private var refreshSpinAnim: ObjectAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDnsLeakBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_dns_leak),
        )
        refreshAction = header?.addActionButton(
            this,
            R.drawable.ic_baseline_refresh_24,
            getString(R.string.ip_lookup_refresh),
        ) {
            if (testJob?.isActive != true) runDnsLeakTest()
        }
        styleExpressiveCards()

        binding.btnCopyEgressIp.setOnClickListener {
            val ip = binding.textEgressIp.text.toString()
            if (ip.isNotBlank() && ip != "-") copyToClipboard("Egress IP", ip)
        }

        binding.btnCopyResolverIp.setOnClickListener {
            val ip = binding.textResolverIp.text.toString()
            if (ip.isNotBlank() && ip != "-") copyToClipboard("DNS Resolver IP", ip)
        }

        runDnsLeakTest()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        super.onDestroy()
        testJob?.cancel()
        stopTestingAnimations()
    }

    private fun styleExpressiveCards() {
        binding.scrollDnsLeak.applyListInsets()
        listOf(
            binding.cardVerdict,
            binding.cardDetails,
        ).forEach { ExpressiveSettingsHelper.styleExpressiveCard(it, cornerRadiusDp = 20f) }

        ExpressiveSettingsHelper.applySquircleIcon(binding.imageVerdictIcon, R.drawable.ic_baseline_security_24, sizeDp = 38, iconSizeDp = 20)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconFakeIpBadge, R.drawable.ic_baseline_layers_24, sizeDp = 32, iconSizeDp = 17)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconEgressBadge, R.drawable.baseline_public_24, sizeDp = 32, iconSizeDp = 17)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconResolverBadge, R.drawable.ic_action_dns, sizeDp = 32, iconSizeDp = 17)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconSystemDnsBadge, R.drawable.ic_action_settings, sizeDp = 32, iconSizeDp = 17)

        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.layoutRecommendation, cornerRadiusDp = 12f, strokeAlpha = 140)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.layoutFakeIpSamples, cornerRadiusDp = 12f, strokeAlpha = 140)

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        binding.progressIndicator.setIndicatorColor(accent)
        binding.progressIndicator.trackColor = ColorUtils.setAlphaComponent(accent, 45)
        listOf(
            binding.progressEgress,
            binding.progressResolver,
            binding.progressFakeIp,
            binding.progressSystemDns,
        ).forEach { it.setIndicatorColor(accent) }
        binding.iconRecommendation.imageTintList = ColorStateList.valueOf(accent)
        binding.btnCopyEgressIp.iconTint = ColorStateList.valueOf(accent)
        binding.btnCopyResolverIp.iconTint = ColorStateList.valueOf(accent)

        ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeVerdict)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeFakeIp)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeWarp)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeResolverStatus)
    }

    private fun copyToClipboard(label: String, text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, R.string.network_interfaces_copied, Toast.LENGTH_SHORT).show()
    }

    private fun startTestingAnimations() {
        stopTestingAnimations()
        refreshAction?.let { act ->
            act.container.isEnabled = false
            act.container.alpha = 0.55f
            refreshSpinAnim = ObjectAnimator.ofFloat(act.icon, View.ROTATION, 0f, 360f).apply {
                duration = 900L
                repeatCount = ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                start()
            }
        }
        shieldPulseAnim = ObjectAnimator.ofPropertyValuesHolder(
            binding.imageVerdictIcon,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.09f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.09f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 1f, 0.72f),
        ).apply {
            duration = 700L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopTestingAnimations() {
        shieldPulseAnim?.cancel()
        shieldPulseAnim = null
        binding.imageVerdictIcon.scaleX = 1f
        binding.imageVerdictIcon.scaleY = 1f
        binding.imageVerdictIcon.alpha = 1f

        refreshSpinAnim?.cancel()
        refreshSpinAnim = null
        refreshAction?.let { act ->
            act.container.isEnabled = true
            act.container.alpha = 1f
            act.icon.rotation = 0f
        }
    }

    private fun fadeInViews(vararg views: View) {
        views.forEach { v ->
            v.alpha = 0f
            v.animate().alpha(1f).setDuration(220L).start()
        }
    }

    private fun runDnsLeakTest() {
        testJob?.cancel()
        binding.progressIndicator.visibility = View.VISIBLE
        startTestingAnimations()

        ExpressiveSettingsHelper.applySquircleIcon(binding.imageVerdictIcon, R.drawable.ic_baseline_security_24, sizeDp = 38, iconSizeDp = 20)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeVerdict)
        binding.textVerdictTitle.setText(R.string.dns_leak_verdict_card_title)
        binding.badgeVerdict.visibility = View.VISIBLE
        binding.badgeVerdict.setText(R.string.connection_test_testing)
        binding.textVerdictDesc.setText(R.string.testing_dns)
        binding.layoutRecommendation.visibility = View.GONE

        binding.progressFakeIp.visibility = View.VISIBLE
        binding.badgeFakeIp.visibility = View.GONE
        binding.textFakeIpSummary.visibility = View.GONE
        binding.layoutFakeIpSamples.removeAllViews()
        binding.layoutFakeIpSamples.visibility = View.GONE

        binding.progressEgress.visibility = View.VISIBLE
        binding.badgeWarp.visibility = View.GONE
        binding.textEgressIp.visibility = View.GONE
        binding.btnCopyEgressIp.visibility = View.GONE
        binding.textEgressLocation.visibility = View.GONE

        binding.progressResolver.visibility = View.VISIBLE
        binding.badgeResolverStatus.visibility = View.GONE
        binding.textResolverIp.visibility = View.GONE
        binding.btnCopyResolverIp.visibility = View.GONE
        binding.textResolverGeo.visibility = View.GONE
        binding.textResolverNote.visibility = View.GONE

        binding.progressSystemDns.visibility = View.VISIBLE
        binding.textSystemDnsSummary.visibility = View.GONE
        binding.textPrivateDns.visibility = View.GONE

        testJob = lifecycleScope.launch(Dispatchers.IO) {
            val connectivity = getSystemService(ConnectivityManager::class.java)
            val vpnNet = IpLookupEngine.findVpnNetwork(connectivity)
            val activeNet = vpnNet ?: connectivity?.activeNetwork
            val link = activeNet?.let { connectivity?.getLinkProperties(it) }

            val isVpnConnected = IpLookupEngine.isVpnActive(connectivity) ||
                (link?.interfaceName?.startsWith("tun") == true)

            val activeIface = link?.interfaceName ?: if (isVpnConnected) "tun0" else "wlan0"
            val activeDnsServers = link?.dnsServers?.map { it.hostAddress.orEmpty() }?.filter { it.isNotBlank() }.orEmpty()
            val isPrivateDns = if (Build.VERSION.SDK_INT >= 29) link?.isPrivateDnsActive == true else false
            val privateDnsServer = if (Build.VERSION.SDK_INT >= 29) link?.privateDnsServerName else null

            val physicalDnsServers = mutableListOf<String>()
            @Suppress("DEPRECATION")
            connectivity?.allNetworks?.forEach { net ->
                val c = connectivity.getNetworkCapabilities(net)
                if (c != null && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    connectivity.getLinkProperties(net)?.dnsServers?.forEach { dns ->
                        val host = dns.hostAddress.orEmpty()
                        if (host.isNotBlank()) physicalDnsServers.add(host)
                    }
                }
            }

            withContext(Dispatchers.Main) {
                binding.progressSystemDns.visibility = View.GONE
                binding.textSystemDnsSummary.visibility = View.VISIBLE
                val dnsDisplay = if (activeDnsServers.isNotEmpty()) activeDnsServers.joinToString(", ") else getString(R.string.dns_leak_none)
                binding.textSystemDnsSummary.text = getString(R.string.dns_leak_active_dns_fmt, dnsDisplay, activeIface)
                binding.textPrivateDns.visibility = View.VISIBLE
                binding.textPrivateDns.text = if (isPrivateDns) {
                    getString(R.string.network_interfaces_private_dns_active, privateDnsServer ?: getString(R.string.dns_leak_auto))
                } else {
                    getString(R.string.network_interfaces_private_dns_none)
                }
                fadeInViews(binding.textSystemDnsSummary, binding.textPrivateDns)
            }

            val probeDomains = listOf("www.google.com", "cloudflare.com", "wikipedia.org")
            val fakeIpSamples = mutableListOf<Pair<String, String>>()
            var fakeIpDetected = false

            for (domain in probeDomains) {
                runCatching {
                    val addresses = InetAddress.getAllByName(domain)
                    val ip = addresses.firstOrNull()?.hostAddress
                    if (ip != null) {
                        fakeIpSamples.add(domain to ip)
                        if (ip.startsWith("198.18.") || ip.startsWith("198.19.")) {
                            fakeIpDetected = true
                        }
                    }
                }
            }
            withContext(Dispatchers.Main) {
                renderFakeIpStep(isVpnConnected, fakeIpDetected, fakeIpSamples)
            }

            var egressIp: String? = null
            var egressLoc: String? = null
            var egressWarp: String? = null

            runCatching {
                val req = Request.Builder()
                    .url("https://1.1.1.1/cdn-cgi/trace")
                    .header("User-Agent", appUserAgent())
                    .build()
                val client = newHttpClient(viaProxy = false, timeoutSeconds = 8)
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    for (line in body.lines()) {
                        val trimmed = line.trim()
                        if (trimmed.startsWith("ip=")) egressIp = trimmed.substringAfter("ip=").trim()
                        if (trimmed.startsWith("loc=")) egressLoc = trimmed.substringAfter("loc=").trim()
                        if (trimmed.startsWith("warp=")) egressWarp = trimmed.substringAfter("warp=").trim()
                    }
                }
            }

            if (egressIp.isNullOrBlank()) {
                runCatching {
                    val req = Request.Builder()
                        .url("https://api.ipify.org?format=json")
                        .header("User-Agent", appUserAgent())
                        .build()
                    val client = newHttpClient(viaProxy = false, timeoutSeconds = 8)
                    client.newCall(req).execute().use { resp ->
                        val json = JSONObject(resp.body?.string().orEmpty())
                        egressIp = json.optString("ip").takeIf { it.isNotBlank() }
                    }
                }
            }
            withContext(Dispatchers.Main) {
                renderEgressStep(egressIp, egressLoc, egressWarp)
            }

            var resolverIp: String? = null
            var resolverGeo: String? = null

            runCatching {
                val req = Request.Builder()
                    .url("https://edns.ip-api.com/json")
                    .header("User-Agent", appUserAgent())
                    .build()
                val client = newHttpClient(viaProxy = false, timeoutSeconds = 12)
                    .newBuilder()
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val dnsObj = json.optJSONObject("dns")
                    if (dnsObj != null) {
                        resolverIp = dnsObj.optString("ip").takeIf { it.isNotBlank() }
                        resolverGeo = dnsObj.optString("geo").takeIf { it.isNotBlank() }
                    }
                }
            }

            withContext(Dispatchers.Main) {
                renderResolverStep(resolverIp, resolverGeo)
                renderVerdict(
                    isVpnConnected = isVpnConnected,
                    physicalDns = physicalDnsServers,
                    fakeIpDetected = fakeIpDetected,
                    resolverIp = resolverIp,
                    resolverGeo = resolverGeo,
                )
            }
        }
    }

    private fun renderFakeIpStep(
        isVpnConnected: Boolean,
        fakeIpDetected: Boolean,
        fakeIpSamples: List<Pair<String, String>>,
    ) {
        binding.progressFakeIp.visibility = View.GONE
        binding.badgeFakeIp.visibility = View.VISIBLE
        binding.textFakeIpSummary.visibility = View.VISIBLE
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeFakeIp)
        if (fakeIpDetected) {
            binding.badgeFakeIp.text = getString(R.string.dns_leak_fakeip_active, "198.18.0.0/15")
            binding.textFakeIpSummary.text = getString(R.string.dns_leak_fakeip_desc)
        } else {
            binding.badgeFakeIp.text = getString(R.string.dns_leak_fakeip_inactive)
            binding.textFakeIpSummary.text = getString(
                if (isVpnConnected) R.string.dns_leak_fakeip_inactive_vpn_desc
                else R.string.dns_leak_fakeip_inactive_direct_desc,
            )
        }

        val textColorPrimary = getColorAttr(android.R.attr.textColorPrimary)
        binding.layoutFakeIpSamples.removeAllViews()
        binding.layoutFakeIpSamples.visibility = if (fakeIpSamples.isEmpty()) View.GONE else View.VISIBLE
        fakeIpSamples.forEach { (domain, ip) ->
            val sampleView = TextView(this).apply {
                text = "$domain  ->  $ip"
                textSize = 13f
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                fontFeatureSettings = "tnum"
                setTextColor(textColorPrimary)
                setPadding(0, dp2px(3), 0, dp2px(3))
            }
            binding.layoutFakeIpSamples.addView(sampleView)
        }
        fadeInViews(binding.badgeFakeIp, binding.textFakeIpSummary, binding.layoutFakeIpSamples)
    }

    private fun renderEgressStep(
        egressIp: String?,
        egressLoc: String?,
        egressWarp: String?,
    ) {
        binding.progressEgress.visibility = View.GONE
        binding.textEgressIp.visibility = View.VISIBLE
        binding.textEgressLocation.visibility = View.VISIBLE
        binding.textEgressIp.text = egressIp ?: getString(R.string.network_interfaces_unavailable)
        binding.btnCopyEgressIp.visibility = if (!egressIp.isNullOrBlank()) View.VISIBLE else View.GONE
        binding.textEgressLocation.text = if (egressLoc != null) {
            getString(R.string.dns_leak_location_fmt, egressLoc)
        } else {
            getString(R.string.dns_leak_location_unknown)
        }
        if (egressWarp != null && egressWarp != "off") {
            binding.badgeWarp.visibility = View.VISIBLE
            ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeWarp)
            binding.badgeWarp.text = "WARP: $egressWarp"
        } else {
            binding.badgeWarp.visibility = View.GONE
        }
        fadeInViews(binding.textEgressIp, binding.textEgressLocation)
    }

    private fun renderResolverStep(
        resolverIp: String?,
        resolverGeo: String?,
    ) {
        binding.progressResolver.visibility = View.GONE
        val colorError = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)

        binding.textResolverIp.visibility = View.VISIBLE
        binding.textResolverGeo.visibility = View.VISIBLE
        binding.textResolverIp.text = resolverIp ?: getString(R.string.network_interfaces_unavailable)
        binding.btnCopyResolverIp.visibility = if (!resolverIp.isNullOrBlank()) View.VISIBLE else View.GONE
        binding.textResolverGeo.text = if (resolverGeo != null) {
            getString(R.string.dns_leak_isp_geo_fmt, resolverGeo)
        } else {
            getString(R.string.dns_leak_isp_geo_unknown)
        }
        binding.badgeResolverStatus.visibility = View.VISIBLE
        ExpressiveSettingsHelper.styleExpressiveBadge(
            binding.badgeResolverStatus,
            if (resolverIp != null) colorSuccess else colorError,
        )
        binding.badgeResolverStatus.text = getString(
            if (resolverIp != null) R.string.dns_leak_edns_success else R.string.dns_leak_edns_inconclusive,
        )
        binding.textResolverNote.visibility = View.GONE
        fadeInViews(binding.badgeResolverStatus, binding.textResolverIp, binding.textResolverGeo)
    }

    private fun renderVerdict(
        isVpnConnected: Boolean,
        physicalDns: List<String>,
        fakeIpDetected: Boolean,
        resolverIp: String?,
        resolverGeo: String?,
    ) {
        binding.progressIndicator.visibility = View.GONE
        stopTestingAnimations()

        val colorError = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val colorInfo = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)
        val isNight = io.nekohasekai.sagernet.utils.Theme.usingNightMode(this)

        binding.layoutRecommendation.visibility = View.VISIBLE
        binding.imageVerdictIcon.imageTintList = null
        binding.textVerdictTitle.setText(R.string.dns_leak_verdict_card_title)
        binding.badgeVerdict.visibility = View.VISIBLE

        when {
            !isVpnConnected -> {
                ExpressiveSettingsHelper.applySquircleIcon(
                    binding.imageVerdictIcon,
                    R.drawable.ic_baseline_info_24,
                    sizeDp = 42,
                    iconSizeDp = 22,
                    customContainerColor = ColorUtils.setAlphaComponent(colorInfo, if (isNight) 54 else 34),
                    customIconColor = colorInfo,
                )
                ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeVerdict, colorInfo)
                binding.badgeVerdict.text = getString(R.string.dns_leak_direct_title)
                binding.textVerdictDesc.text = getString(R.string.dns_leak_direct_desc)
                binding.textRecommendation.text = getString(R.string.dns_leak_rec_direct)
            }
            fakeIpDetected -> {
                ExpressiveSettingsHelper.applySquircleIcon(
                    binding.imageVerdictIcon,
                    R.drawable.ic_baseline_check_circle_24,
                    sizeDp = 42,
                    iconSizeDp = 22,
                    customContainerColor = ColorUtils.setAlphaComponent(colorSuccess, if (isNight) 54 else 34),
                    customIconColor = colorSuccess,
                )
                ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeVerdict, colorSuccess)
                binding.badgeVerdict.text = getString(R.string.dns_leak_fakeip_title)
                binding.textVerdictDesc.text = getString(R.string.dns_leak_fakeip_desc)
                binding.textRecommendation.text = getString(R.string.dns_leak_rec_fakeip)
            }
            resolverIp != null && physicalDns.contains(resolverIp) -> {
                ExpressiveSettingsHelper.applySquircleIcon(
                    binding.imageVerdictIcon,
                    R.drawable.ic_baseline_warning_24,
                    sizeDp = 42,
                    iconSizeDp = 22,
                    customContainerColor = ColorUtils.setAlphaComponent(colorError, if (isNight) 54 else 34),
                    customIconColor = colorError,
                )
                ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeVerdict, colorError)
                binding.badgeVerdict.text = getString(R.string.dns_leak_warning_title)
                binding.textVerdictDesc.text = getString(R.string.dns_leak_warning_desc, resolverGeo ?: resolverIp)
                binding.textRecommendation.text = getString(R.string.dns_leak_rec_fix)
            }
            isVpnConnected -> {
                ExpressiveSettingsHelper.applySquircleIcon(
                    binding.imageVerdictIcon,
                    R.drawable.ic_baseline_check_circle_24,
                    sizeDp = 42,
                    iconSizeDp = 22,
                    customContainerColor = ColorUtils.setAlphaComponent(colorSuccess, if (isNight) 54 else 34),
                    customIconColor = colorSuccess,
                )
                ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeVerdict, colorSuccess)
                binding.badgeVerdict.text = getString(R.string.dns_leak_safe_title)
                binding.textVerdictDesc.text = getString(R.string.dns_leak_safe_desc)
                binding.textRecommendation.text = getString(R.string.dns_leak_rec_safe)
            }
            else -> {
                ExpressiveSettingsHelper.applySquircleIcon(
                    binding.imageVerdictIcon,
                    R.drawable.ic_baseline_warning_24,
                    sizeDp = 42,
                    iconSizeDp = 22,
                    customContainerColor = ColorUtils.setAlphaComponent(colorError, if (isNight) 54 else 34),
                    customIconColor = colorError,
                )
                ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeVerdict, colorError)
                binding.badgeVerdict.text = getString(R.string.dns_leak_test_failed_title)
                binding.textVerdictDesc.text = getString(R.string.dns_leak_test_failed_desc)
                binding.textRecommendation.text = getString(R.string.dns_leak_test_failed_rec)
            }
        }
        fadeInViews(binding.badgeVerdict, binding.textVerdictDesc, binding.layoutRecommendation)
    }
}
