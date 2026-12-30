package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.utils.setHapticClickListener
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.ActivityIpLookupBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.warp.WarpClient
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.toolbox.IpCategory
import io.nekohasekai.sagernet.utils.toolbox.IpGeoInfo
import io.nekohasekai.sagernet.utils.toolbox.IpLookupEngine
import io.nekohasekai.sagernet.utils.toolbox.IpRiskCheckItem
import io.nekohasekai.sagernet.utils.toolbox.IpRiskGroup
import io.nekohasekai.sagernet.utils.toolbox.IpRiskReport
import io.nekohasekai.sagernet.utils.toolbox.IpRiskSeverity
import io.nekohasekai.sagernet.utils.toolbox.WhoisAsnEngine
import io.nekohasekai.sagernet.utils.toolbox.WhoisAsnReport
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class IpLookupActivity : ThemedActivity(), SagerConnection.Callback {

    private lateinit var binding: ActivityIpLookupBinding
    private val connection = SagerConnection(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)
    private var lastExitCheckConnected: Boolean? = null
    private var compareJob: Job? = null
    private var lookupJob: Job? = null
    private var refreshActionBtn: ExpressiveSettingsHelper.FloatingPillAction? = null
    private var proxyExitIp: String = ""
    private var directExitIp: String = ""
    private var viaProxyEnabled: Boolean = true

    private val prefs by lazy {
        getSharedPreferences("toolbox_history", Context.MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityIpLookupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_ip_lookup),
        )
        refreshActionBtn = header?.addActionButton(
            this,
            R.drawable.ic_baseline_refresh_24,
            getString(R.string.ip_lookup_refresh),
        ) {
            loadExitComparison()
        }

        styleUi()
        setupViaProxyButton()
        renderHistory()
        renderLocalNetwork()

        binding.btnLookup.setOnClickListener { runLookup() }
        binding.editTarget.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                runLookup()
                true
            } else {
                false
            }
        }
        binding.boxProxyExit.setHapticClickListener {
            if (proxyExitIp.isNotBlank()) copyText("Proxy Exit IP", proxyExitIp)
        }
        binding.btnProxyCopy.setHapticClickListener {
            if (proxyExitIp.isNotBlank()) copyText("Proxy Exit IP", proxyExitIp)
        }
        binding.btnProxyRisk.setHapticClickListener {
            if (proxyExitIp.isNotBlank()) openRiskDialog(proxyExitIp, viaProxy = true)
        }
        binding.boxDirectExit.setHapticClickListener {
            if (directExitIp.isNotBlank()) copyText("Direct Exit IP", directExitIp)
        }
        binding.btnDirectCopy.setHapticClickListener {
            if (directExitIp.isNotBlank()) copyText("Direct Exit IP", directExitIp)
        }
        binding.btnDirectRisk.setHapticClickListener {
            if (directExitIp.isNotBlank()) openRiskDialog(directExitIp, viaProxy = false)
        }

        loadExitComparison()
    }

    override fun onStart() {
        super.onStart()
        connection.connect(this, this)
    }

    override fun onStop() {
        connection.disconnect(this)
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        compareJob?.cancel()
        lookupJob?.cancel()
    }

    private fun styleUi() {
        binding.scrollIpLookup.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardSearch, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardExitOverview, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardLocalNetwork, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.boxProxyExit, cornerRadiusDp = 14f, strokeAlpha = 160)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.boxDirectExit, cornerRadiusDp = 14f, strokeAlpha = 160)
        val pad = dp2px(14)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.editTarget, cornerRadiusDp = 16f)
        binding.editTarget.setPadding(pad, 0, pad, 0)
        updateViaProxyButton()
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconExitBadge, R.drawable.ic_ui_ip)
        val infoColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeProxyExit, accentColor = infoColor)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeDirectExit, accentColor = infoColor)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnLookup)
        ExpressiveSettingsHelper.styleExpressiveChips(binding.root)

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        binding.progressIndicator.setIndicatorColor(accent)
        binding.progressIndicator.trackColor = ColorUtils.setAlphaComponent(accent, 45)
        binding.textResultsHeader.setTextColor(accent)
    }

    private fun setRefreshingUi(refreshing: Boolean) {
        binding.progressIndicator.visibility = if (refreshing) View.VISIBLE else View.GONE
        refreshActionBtn?.container?.isEnabled = !refreshing
        refreshActionBtn?.container?.alpha = if (refreshing) 0.45f else 1f
    }

    private fun renderLocalNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val info = IpLookupEngine.detectLocalNetworkInfo(cm)
        binding.containerLocalNetwork.removeAllViews()

        val transportLabel = when (info.transportKey) {
            "wifi" -> getString(R.string.ip_lookup_transport_wifi)
            "cellular" -> getString(R.string.ip_lookup_transport_cellular)
            "ethernet" -> getString(R.string.ip_lookup_transport_ethernet)
            "other" -> getString(R.string.ip_lookup_transport_other)
            else -> getString(R.string.toolbox_unavailable)
        }
        val connValue = if (info.interfaceName.isNotBlank()) "$transportLabel · ${info.interfaceName}" else transportLabel

        addLocalKvRow(R.drawable.ic_baseline_alt_route_24, getString(R.string.ip_lookup_local_connection), connValue)
        if (info.lanIp.isNotBlank()) {
            addLocalKvRow(R.drawable.baseline_public_24, getString(R.string.ip_lookup_local_lan_ip), info.lanIp)
        }
        if (info.gateway.isNotBlank()) {
            addLocalKvRow(R.drawable.ic_hardware_router, getString(R.string.ip_lookup_local_gateway), info.gateway)
        }
        if (info.dnsServers.isNotEmpty()) {
            addLocalKvRow(R.drawable.ic_action_dns, getString(R.string.ip_lookup_local_dns), info.dnsServers.joinToString("\n"))
        }
    }

    private fun addLocalKvRow(iconRes: Int, label: String, value: String) {
        val secondary = getColorAttr(android.R.attr.textColorSecondary)
        val primaryText = getColorAttr(android.R.attr.textColorPrimary)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, dp2px(5), 0, dp2px(5))
        }
        row.addView(ImageView(this).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(secondary)
            layoutParams = LinearLayout.LayoutParams(dp2px(16), dp2px(16)).apply {
                topMargin = dp2px(2)
                marginEnd = dp2px(8)
            }
        })
        row.addView(TextView(this).apply {
            text = label
            textSize = 12.5f
            setTextColor(secondary)
            layoutParams = LinearLayout.LayoutParams(dp2px(96), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        row.addView(TextView(this).apply {
            text = value
            textSize = 12.5f
            fontFeatureSettings = "tnum"
            setTextColor(primaryText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        binding.containerLocalNetwork.addView(row)
    }

    private fun loadExitComparison() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val connected = IpLookupEngine.isVpnActive(cm)
        lastExitCheckConnected = connected
        compareJob?.cancel()
        setRefreshingUi(true)
        renderLocalNetwork()

        proxyExitIp = ""
        directExitIp = ""
        binding.btnProxyRisk.visibility = View.GONE
        binding.btnProxyCopy.visibility = View.GONE
        binding.btnDirectRisk.visibility = View.GONE
        binding.btnDirectCopy.visibility = View.GONE

        if (!connected) {
            binding.badgeProxyExit.visibility = View.VISIBLE
            binding.badgeProxyExit.text = getString(R.string.network_interfaces_vpn_standby)
            binding.textProxyExitIp.text = "-"
            binding.textProxyExitMeta.text = getString(R.string.ip_lookup_vpn_disconnected_hint)
        } else {
            binding.badgeProxyExit.visibility = View.GONE
            binding.textProxyExitIp.text = "..."
            binding.textProxyExitMeta.setText(R.string.connection_test_testing)
        }

        binding.badgeDirectExit.visibility = View.GONE
        binding.textDirectExitIp.text = "..."
        binding.textDirectExitMeta.setText(R.string.connection_test_testing)

        compareJob = lifecycleScope.launch {
            var remaining = 2
            fun finishOne() {
                remaining--
                if (remaining <= 0) {
                    setRefreshingUi(false)
                }
            }

            launch {
                val proxy = IpLookupEngine.queryProxyExit(cm)
                val stillConnected = IpLookupEngine.isVpnActive(cm)
                if (!stillConnected) {
                    proxyExitIp = ""
                    binding.badgeProxyExit.visibility = View.VISIBLE
                    binding.badgeProxyExit.text = getString(R.string.network_interfaces_vpn_standby)
                    binding.textProxyExitIp.text = "-"
                    binding.textProxyExitMeta.text = getString(R.string.ip_lookup_vpn_disconnected_hint)
                    binding.btnProxyRisk.visibility = View.GONE
                    binding.btnProxyCopy.visibility = View.GONE
                } else if (proxy == null || proxy.ip.isBlank()) {
                    proxyExitIp = ""
                    binding.badgeProxyExit.visibility = View.VISIBLE
                    binding.badgeProxyExit.text = getString(R.string.stun_unknown_short)
                    binding.textProxyExitIp.text = "-"
                    binding.textProxyExitMeta.text = proxy?.error?.ifBlank { getString(R.string.toolbox_unavailable) }
                        ?: getString(R.string.toolbox_unavailable)
                    binding.btnProxyRisk.visibility = View.GONE
                    binding.btnProxyCopy.visibility = View.GONE
                } else {
                    proxyExitIp = proxy.ip
                    bindExitBox(proxy, binding.badgeProxyExit, binding.textProxyExitIp, binding.textProxyExitMeta)
                    binding.btnProxyCopy.visibility = View.VISIBLE
                    binding.btnProxyRisk.visibility = if (proxy.category == IpCategory.PUBLIC) View.VISIBLE else View.GONE
                    if (io.nekohasekai.sagernet.database.DataStore.enableWarp) {
                        val trace = WarpClient.testTrace()
                        if (!isDestroyed && IpLookupEngine.isVpnActive(cm)) {
                            val traceLine = when {
                                trace.ok -> getString(R.string.ip_lookup_warp_trace_on, trace.warpState, trace.colo.ifEmpty { "-" })
                                trace.error.isEmpty() -> getString(R.string.ip_lookup_warp_trace_off, trace.warpState)
                                else -> getString(R.string.ip_lookup_warp_trace_err, trace.error)
                            }
                            val existing = binding.textProxyExitMeta.text?.toString().orEmpty()
                            binding.textProxyExitMeta.text = if (existing.isNotEmpty()) "$existing\n$traceLine" else traceLine
                        }
                    }
                }
                finishOne()
            }

            launch {
                val direct = IpLookupEngine.queryDirectExit(cm)
                if (direct.ip.isNotBlank()) {
                    directExitIp = direct.ip
                    binding.btnDirectCopy.visibility = View.VISIBLE
                    binding.btnDirectRisk.visibility = if (direct.category == IpCategory.PUBLIC) View.VISIBLE else View.GONE
                } else {
                    directExitIp = ""
                    binding.btnDirectCopy.visibility = View.GONE
                    binding.btnDirectRisk.visibility = View.GONE
                }
                bindExitBox(direct, binding.badgeDirectExit, binding.textDirectExitIp, binding.textDirectExitMeta)
                finishOne()
            }
        }
    }

    private fun bindExitBox(
        info: IpGeoInfo,
        badge: TextView,
        ipView: TextView,
        metaView: TextView,
    ) {
        if (info.ip.isBlank()) {
            badge.visibility = View.VISIBLE
            badge.text = getString(R.string.stun_unknown_short)
            ipView.text = "-"
            metaView.text = info.error.ifBlank { getString(R.string.toolbox_unavailable) }
            return
        }
        val flag = if (info.countryCode.isNotBlank()) "${IpLookupEngine.countryCodeToFlagEmoji(info.countryCode)} " else ""
        ipView.text = "$flag${info.ip}"
        val badgeText = buildBadgeText(info)
        if (badgeText.isNotBlank()) {
            badge.visibility = View.VISIBLE
            badge.text = badgeText
        } else {
            badge.visibility = View.GONE
        }
        metaView.text = formatMeta(info)
    }

    private fun setupViaProxyButton() {
        binding.btnViaProxy.setOnClickListener {
            viaProxyEnabled = !viaProxyEnabled
            updateViaProxyButton()
        }
    }

    private fun updateViaProxyButton() {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        if (viaProxyEnabled) {
            binding.btnViaProxy.setBackgroundResource(R.drawable.bg_ping_pill_selected)
            binding.btnViaProxy.backgroundTintList =
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 45))
            binding.btnViaProxy.setTextColor(accent)
            binding.btnViaProxy.setTypeface(null, Typeface.BOLD)
        } else {
            val trackBgColor = ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 16)
            binding.btnViaProxy.setBackgroundResource(R.drawable.bg_ping_pill_track)
            binding.btnViaProxy.backgroundTintList = ColorStateList.valueOf(trackBgColor)
            binding.btnViaProxy.setTextColor(secondaryInk)
            binding.btnViaProxy.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun runLookup() {
        val raw = binding.editTarget.text?.toString().orEmpty().trim()
        val fallbackExit = if (viaProxyEnabled) proxyExitIp else directExitIp
        val effectiveTarget = raw.ifEmpty { fallbackExit }
        if (effectiveTarget.isNotEmpty()) {
            saveHistory(effectiveTarget)
            renderHistory()
        }

        lookupJob?.cancel()
        binding.progressIndicator.visibility = View.VISIBLE
        binding.btnLookup.isEnabled = false
        val viaProxy = viaProxyEnabled
        val cm = getSystemService(ConnectivityManager::class.java)

        lookupJob = lifecycleScope.launch {
            val whoisDeferred = async { WhoisAsnEngine.lookup(effectiveTarget, viaProxy, cm) }
            val geoDeferred = async {
                if (effectiveTarget.isNotEmpty()) {
                    IpLookupEngine.lookupTarget(effectiveTarget, viaProxy, cm)
                } else {
                    null
                }
            }
            val whois = whoisDeferred.await()
            val geo = geoDeferred.await() ?: if (whois.resolvedIp.isNotBlank()) {
                IpLookupEngine.lookupTarget(whois.resolvedIp, viaProxy, cm)
            } else {
                null
            }

            binding.progressIndicator.visibility = View.GONE
            binding.btnLookup.isEnabled = true
            renderResults(
                target = geo?.normalizedTarget ?: whois.resolvedIp.ifBlank { effectiveTarget },
                via = geo?.resolvedVia.orEmpty(),
                items = geo?.results.orEmpty(),
                error = geo?.error ?: whois.error,
                viaProxy = viaProxy,
                whois = whois,
            )
        }
    }

    private fun renderResults(
        target: String,
        via: String,
        items: List<IpGeoInfo>,
        error: String,
        viaProxy: Boolean,
        whois: WhoisAsnReport? = null,
    ) {
        binding.containerResults.removeAllViews()
        binding.textResultsHeader.visibility = View.VISIBLE
        binding.textResultsHeader.text = if (via.isNotBlank()) "$target · $via" else target

        if (items.isEmpty() && (whois == null || whois.error.isNotBlank())) {
            val emptyCard = createResultCard(
                IpGeoInfo(
                    ip = target,
                    version = 4,
                    category = IpCategory.RESERVED,
                    error = error.ifBlank { getString(R.string.toolbox_unavailable) },
                ),
                isError = true,
                viaProxy = viaProxy,
            )
            binding.containerResults.addView(emptyCard)
            return
        }

        items.forEachIndexed { index, info ->
            val card = createResultCard(
                info,
                isError = info.error.isNotBlank() && info.country.isBlank(),
                viaProxy = viaProxy,
            )
            if (index > 0) {
                (card.layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp2px(10)
            }
            binding.containerResults.addView(card)
        }

        if (whois != null && whois.error.isBlank()) {
            renderWhoisCards(whois)
        }
    }

    private fun renderWhoisCards(r: WhoisAsnReport) {
        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val colorWarning = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val colorInfo = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val typeColor = when (r.isDatacenter) {
            true -> colorWarning
            false -> colorSuccess
            null -> colorInfo
        }

        addWhoisInfoCard(
            iconRes = R.drawable.ic_baseline_domain_24,
            iconTint = accent,
            title = "ASN & BGP",
            subtitle = "${r.asn.ifBlank { "-" }} · ${r.asOrg.ifBlank { r.isp.ifBlank { "-" } }}",
            tags = listOfNotNull(
                r.asn.takeIf { it.isNotBlank() },
                r.netType.takeIf { it.isNotBlank() },
                r.bgpAnnounced?.let { if (it) "BGP Announced" else "Not Announced" },
            ),
            tagColor = typeColor,
            rttText = "${r.rttMs} ms",
            rows = listOf(
                Triple("ASN", r.asn.ifBlank { "-" }, true),
                Triple("Organization", r.asOrg.ifBlank { "-" }, false),
                Triple("ISP", r.isp.ifBlank { "-" }, false),
                Triple("BGP Prefix", r.bgpPrefix.ifBlank { "-" }, true),
                Triple("Network Type", r.netType, r.isDatacenter == false),
            ),
        )

        addWhoisInfoCard(
            iconRes = R.drawable.ic_ui_ip,
            iconTint = colorInfo,
            title = "WHOIS / RDAP",
            subtitle = "${r.registry.ifBlank { "RDAP" }} · ${r.netName.ifBlank { r.resolvedIp }}",
            tags = listOfNotNull(
                r.registry.takeIf { it.isNotBlank() },
                r.country.takeIf { it.isNotBlank() },
            ),
            tagColor = colorInfo,
            rttText = r.ipRange.takeIf { it.isNotBlank() }?.let { "CIDR" } ?: "",
            rows = listOf(
                Triple("Registry", r.registry.ifBlank { "-" }, false),
                Triple("NetName", r.netName.ifBlank { "-" }, false),
                Triple("IP Range", r.ipRange.ifBlank { "-" }, false),
                Triple("rDNS", r.hostname.ifBlank { "-" }, false),
                Triple("Registered", r.registeredDate.ifBlank { "-" }, false),
                Triple("Updated", r.updatedDate.ifBlank { "-" }, false),
                Triple("Abuse", r.abuseContact.ifBlank { "-" }, false),
            ),
        )
    }

    private fun addWhoisInfoCard(
        iconRes: Int,
        iconTint: Int,
        title: String,
        subtitle: String,
        tags: List<String>,
        tagColor: Int,
        rttText: String,
        rows: List<Triple<String, String, Boolean>>,
    ) {
        val isNight = Theme.usingNightMode(this)
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)

        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp2px(10) }
        }
        ExpressiveSettingsHelper.styleExpressiveCard(card, cornerRadiusDp = 20f)

        val rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(16), dp2px(14), dp2px(16), dp2px(14))
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(36), dp2px(36)).apply { marginEnd = dp2px(12) }
        }
        ExpressiveSettingsHelper.applySquircleIcon(
            iconView,
            iconRes,
            sizeDp = 36,
            iconSizeDp = 18,
            customContainerColor = ColorUtils.setAlphaComponent(iconTint, if (isNight) 54 else 32),
            customIconColor = iconTint,
        )

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = title
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryInk)
        })
        titleCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(secondaryInk)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        headerRow.addView(iconView)
        headerRow.addView(titleCol)
        if (rttText.isNotBlank()) {
            headerRow.addView(TextView(this).apply {
                text = rttText
                textSize = 12f
                fontFeatureSettings = "tnum"
                setTextColor(secondaryInk)
            })
        }
        rootCol.addView(headerRow)

        if (tags.isNotEmpty()) {
            val tagsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp2px(8) }
            }
            tags.forEachIndexed { i, tag ->
                tagsRow.addView(TextView(this).apply {
                    text = tag
                    textSize = 11f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(dp2px(8), dp2px(3), dp2px(8), dp2px(3))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { if (i > 0) marginStart = dp2px(6) }
                    ExpressiveSettingsHelper.styleExpressiveBadge(this, tagColor)
                })
            }
            rootCol.addView(tagsRow)
        }

        val bodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp2px(12) }
        }
        rows.forEachIndexed { idx, (label, value, highlight) ->
            val kvRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp2px(5), 0, dp2px(5))
                isClickable = true
                setOnClickListener {
                    SagerNet.trySetPrimaryClip(value)
                    Toast.makeText(this@IpLookupActivity, R.string.grp_copied, Toast.LENGTH_SHORT).show()
                }
            }
            kvRow.addView(TextView(this).apply {
                text = label
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, 0, dp2px(10), 0)
                setTextColor(secondaryInk)
                layoutParams = LinearLayout.LayoutParams(dp2px(110), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            kvRow.addView(TextView(this).apply {
                text = value
                textSize = 12.5f
                typeface = Typeface.MONOSPACE
                setTextColor(if (highlight) colorSuccess else primaryInk)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            bodyCol.addView(kvRow)
            if (idx < rows.lastIndex) {
                bodyCol.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                    setBackgroundColor(ColorUtils.setAlphaComponent(secondaryInk, 24))
                })
            }
        }
        rootCol.addView(bodyCol)
        card.addView(rootCol)
        binding.containerResults.addView(card)
    }

    private fun createResultCard(info: IpGeoInfo, isError: Boolean, viaProxy: Boolean): MaterialCardView {
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        ExpressiveSettingsHelper.styleExpressiveCard(card, cornerRadiusDp = 20f)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp2px(16)
            setPadding(p, p, p, p)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val flag = if (!isError && info.countryCode.isNotBlank()) {
            "${IpLookupEngine.countryCodeToFlagEmoji(info.countryCode)} "
        } else {
            ""
        }
        val ipTv = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = "$flag${info.ip}"
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            setTextColor(getColorAttr(android.R.attr.textColorPrimary))
        }

        val badgeTv = TextView(this).apply {
            text = if (isError) "ERR" else buildBadgeText(info)
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp2px(8), dp2px(3), dp2px(8), dp2px(3))
        }
        val badgeAccent = ExpressiveSettingsHelper.resolveSemanticColor(
            this,
            if (isError) ExpressiveSettingsHelper.SemanticRole.ERROR else ExpressiveSettingsHelper.SemanticRole.INFO,
        )
        ExpressiveSettingsHelper.styleExpressiveBadge(badgeTv, accentColor = badgeAccent)

        header.addView(ipTv)
        header.addView(badgeTv)

        if (!isError && info.category == IpCategory.PUBLIC) {
            val riskBtn = ImageButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(32), dp2px(32)).apply { marginStart = dp2px(4) }
                setBackgroundResource(android.R.color.transparent)
                setImageResource(R.drawable.ic_baseline_security_24)
                imageTintList = ColorStateList.valueOf(getColorAttr(android.R.attr.textColorSecondary))
                contentDescription = getString(R.string.ip_lookup_risk_analyze)
                setPadding(dp2px(6), dp2px(6), dp2px(6), dp2px(6))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener { openRiskDialog(info.ip, viaProxy) }
            }
            header.addView(riskBtn)
        }

        root.addView(header)

        val metaText = if (info.error.isNotBlank()) info.error else formatMeta(info)
        if (metaText.isNotBlank()) {
            val metaTv = TextView(this).apply {
                text = metaText
                textSize = 13f
                setPadding(0, dp2px(6), 0, 0)
                setTextColor(getColorAttr(android.R.attr.textColorSecondary))
            }
            root.addView(metaTv)
        }

        val detailLines = buildList {
            if (info.timezone.isNotBlank()) add("${getString(R.string.ip_lookup_timezone)}: ${info.timezone}")
            if (info.source.isNotBlank()) add("${getString(R.string.ip_lookup_source)}: ${info.source}")
        }
        if (detailLines.isNotEmpty()) {
            val extraBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val p = dp2px(10)
                setPadding(p, p, p, p)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                lp.topMargin = dp2px(10)
                layoutParams = lp
            }
            ExpressiveSettingsHelper.styleExpressiveNestedBox(extraBox, cornerRadiusDp = 14f, strokeAlpha = 160)
            for (line in detailLines) {
                extraBox.addView(
                    TextView(this).apply {
                        text = line
                        textSize = 12.5f
                        setTextColor(getColorAttr(android.R.attr.textColorSecondary))
                    },
                )
            }
            root.addView(extraBox)
        }

        card.addView(root)
        card.setHapticClickListener { copyText("IP Lookup", info.ip) }
        return card
    }

    private fun openRiskDialog(ip: String, viaProxy: Boolean) {
        val secondary = getColorAttr(android.R.attr.textColorSecondary)
        val primaryText = getColorAttr(android.R.attr.textColorPrimary)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp2px(20)
            setPadding(p, p, p, dp2px(16))
        }

        outer.addView(TextView(this).apply {
            text = getString(R.string.ip_lookup_risk_title)
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryText)
        })
        outer.addView(TextView(this).apply {
            text = ip
            textSize = 13f
            fontFeatureSettings = "tnum"
            setTextColor(secondary)
            setPadding(0, dp2px(2), 0, dp2px(12))
        })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            isVerticalScrollBarEnabled = false
        }
        val bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val loadingBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp2px(16), 0, dp2px(16))
        }
        loadingBox.addView(CircularProgressIndicator(this).apply {
            isIndeterminate = true
            indicatorSize = dp2px(22)
            trackThickness = dp2px(3)
            setIndicatorColor(accent)
        })
        loadingBox.addView(TextView(this).apply {
            text = getString(R.string.ip_lookup_risk_loading)
            textSize = 13.5f
            setTextColor(secondary)
            setPadding(dp2px(12), 0, 0, 0)
        })
        bodyContainer.addView(loadingBox)
        scroll.addView(bodyContainer)
        outer.addView(scroll)

        val closeBtn = MaterialButton(this).apply {
            text = getString(android.R.string.ok)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp2px(14) }
        }
        ExpressiveSettingsHelper.styleOutlinedButton(closeBtn)
        outer.addView(closeBtn)

        val dialog = createExpressiveFloatingDialog(this, outer)
        closeBtn.setOnClickListener { dialog.dismiss() }
        dialog.show()

        val cm = getSystemService(ConnectivityManager::class.java)
        val job = lifecycleScope.launch {
            val report = IpLookupEngine.queryIpRiskReport(ip, viaProxy, cm)
            if (!dialog.isShowing) return@launch
            bodyContainer.removeAllViews()
            if (report == null) {
                bodyContainer.addView(TextView(this@IpLookupActivity).apply {
                    text = getString(R.string.ip_lookup_risk_failed)
                    textSize = 13.5f
                    setTextColor(secondary)
                    setPadding(0, dp2px(8), 0, dp2px(8))
                })
            } else {
                populateRiskDialogBody(bodyContainer, report)
            }
        }
        dialog.setOnDismissListener { job.cancel() }
    }

    private fun populateRiskDialogBody(container: LinearLayout, report: IpRiskReport) {
        val secondary = getColorAttr(android.R.attr.textColorSecondary)
        val primaryText = getColorAttr(android.R.attr.textColorPrimary)
        val successColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val warnColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val errorColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val infoColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)

        val (severityLabel, riskColor) = when (report.severity) {
            IpRiskSeverity.LOW -> getString(R.string.ip_lookup_risk_low) to successColor
            IpRiskSeverity.MEDIUM -> getString(R.string.ip_lookup_risk_medium) to warnColor
            IpRiskSeverity.HIGH -> getString(R.string.ip_lookup_risk_high) to warnColor
            IpRiskSeverity.VERY_HIGH -> getString(R.string.ip_lookup_risk_very_high) to errorColor
        }

        // Score row
        val scoreRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scoreRow.addView(TextView(this).apply {
            text = "${report.score}"
            textSize = 28f
            fontFeatureSettings = "tnum"
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(riskColor)
        })
        scoreRow.addView(TextView(this).apply {
            text = " / 100"
            textSize = 13f
            setTextColor(secondary)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val severityBadge = TextView(this).apply {
            text = severityLabel
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp2px(10), dp2px(4), dp2px(10), dp2px(4))
        }
        ExpressiveSettingsHelper.styleExpressiveBadge(severityBadge, accentColor = riskColor)
        scoreRow.addView(severityBadge)
        container.addView(scoreRow)

        // Risk progress bar
        container.addView(LinearProgressIndicator(this).apply {
            isIndeterminate = false
            max = 100
            progress = report.score.coerceIn(0, 100)
            trackCornerRadius = dp2px(4)
            trackThickness = dp2px(7)
            setIndicatorColor(riskColor)
            trackColor = ColorUtils.setAlphaComponent(riskColor, 40)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp2px(8) }
        })

        // IP type classification badge
        val dcHit = report.checks.any { it.group == IpRiskGroup.DATACENTER && it.key == "Datacenter" && it.hit == true }
        val resHit = report.checks.any { it.group == IpRiskGroup.DATACENTER && it.key == "Residential Proxy" && it.hit == true }
        val (typeLabel, typeColor) = when {
            resHit -> getString(R.string.ip_lookup_risk_res_proxy) to warnColor
            dcHit -> getString(R.string.ip_lookup_risk_datacenter) to infoColor
            else -> getString(R.string.ip_lookup_risk_residential) to successColor
        }
        container.addView(TextView(this).apply {
            text = getString(R.string.ip_lookup_risk_type_label)
            textSize = 12f
            setTextColor(secondary)
            setPadding(0, dp2px(12), 0, dp2px(4))
        })
        val typeBadge = TextView(this).apply {
            text = typeLabel
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp2px(10), dp2px(5), dp2px(10), dp2px(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        ExpressiveSettingsHelper.styleExpressiveBadge(typeBadge, accentColor = typeColor)
        container.addView(typeBadge)

        // Blacklists
        val blacklists = report.checks.filter { it.group == IpRiskGroup.BLACKLIST }
        if (blacklists.isNotEmpty()) {
            container.addView(TextView(this).apply {
                text = getString(R.string.ip_lookup_risk_blacklists)
                textSize = 12f
                setTextColor(secondary)
                setPadding(0, dp2px(12), 0, dp2px(6))
            })
            container.addView(buildCheckChipGroup(blacklists, errorColor, secondary, primaryText))
        }

        // Proxy types
        val proxyTypes = report.checks.filter { it.group == IpRiskGroup.PROXY }
        if (proxyTypes.isNotEmpty()) {
            container.addView(TextView(this).apply {
                text = getString(R.string.ip_lookup_risk_proxy_types)
                textSize = 12f
                setTextColor(secondary)
                setPadding(0, dp2px(10), 0, dp2px(6))
            })
            container.addView(buildCheckChipGroup(proxyTypes, errorColor, secondary, primaryText))
        }

        if (report.hostname.isNotBlank()) {
            container.addView(TextView(this).apply {
                text = "${getString(R.string.ip_lookup_risk_hostname)}: ${report.hostname}"
                textSize = 12.5f
                setTextColor(primaryText)
                setPadding(0, dp2px(10), 0, 0)
            })
        }
        if (report.source.isNotBlank()) {
            container.addView(TextView(this).apply {
                text = "${getString(R.string.ip_lookup_source)}: ${report.source}"
                textSize = 11.5f
                setTextColor(secondary)
                setPadding(0, dp2px(6), 0, 0)
            })
        }
    }

    private fun buildCheckChipGroup(
        items: List<IpRiskCheckItem>,
        hitColor: Int,
        secondary: Int,
        primaryText: Int,
    ): View {
        val group = ChipGroup(this).apply {
            chipSpacingHorizontal = dp2px(6)
            chipSpacingVertical = dp2px(6)
        }
        for (item in items) {
            val hit = item.hit == true
            val bgColor = if (hit) ColorUtils.setAlphaComponent(hitColor, 26) else ColorUtils.setAlphaComponent(primaryText, 12)
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp2px(10), dp2px(5), dp2px(10), dp2px(5))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(12).toFloat()
                    setColor(bgColor)
                }
            }
            pill.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(7), dp2px(7)).apply { marginEnd = dp2px(6) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (hit) {
                        setColor(hitColor)
                    } else {
                        setColor(Color.TRANSPARENT)
                        setStroke(dp2px(1).coerceAtLeast(2), ColorUtils.setAlphaComponent(secondary, 150))
                    }
                }
            })
            pill.addView(TextView(this).apply {
                text = localizeRiskCheckKey(item.key)
                textSize = 12f
                typeface = if (hit) Typeface.create("sans-serif-medium", Typeface.BOLD) else Typeface.DEFAULT
                setTextColor(if (hit) hitColor else secondary)
            })
            group.addView(pill)
        }
        return group
    }

    private fun localizeRiskCheckKey(key: String): String = when (key) {
        "Anonymizing VPN" -> getString(R.string.ip_lookup_risk_key_anon_vpn)
        "Tor Exit Node" -> getString(R.string.ip_lookup_risk_key_tor)
        "Server" -> getString(R.string.ip_lookup_risk_key_server)
        "Public Proxy" -> getString(R.string.ip_lookup_risk_key_public_proxy)
        "Web Proxy" -> getString(R.string.ip_lookup_risk_key_web_proxy)
        "Search Engine Robot" -> getString(R.string.ip_lookup_risk_key_bot)
        else -> key
    }

    private fun buildBadgeText(info: IpGeoInfo): String {
        val ver = "IPv${info.version}"
        val cc = info.countryCode.takeIf { it.isNotBlank() }?.uppercase()
        val catLabel = when (info.category) {
            IpCategory.PUBLIC -> cc ?: getString(R.string.ip_lookup_cat_public)
            IpCategory.PRIVATE -> getString(R.string.ip_lookup_cat_private)
            IpCategory.LOOPBACK -> "Loopback"
            IpCategory.CGNAT -> "CGNAT"
            IpCategory.FAKE_IP -> "Fake-IP"
            IpCategory.LINK_LOCAL -> "Link-Local"
            IpCategory.MULTICAST -> "Multicast"
            IpCategory.RESERVED -> getString(R.string.ip_lookup_cat_reserved)
        }
        return "$ver · $catLabel"
    }

    private fun formatMeta(info: IpGeoInfo): String {
        val loc = listOf(info.city, info.region, info.country).filter { it.isNotBlank() }.distinct().joinToString(", ")
        val net = listOf(info.asn, info.org.ifBlank { info.isp }).filter { it.isNotBlank() }.joinToString(" · ")
        return listOf(loc, net).filter { it.isNotBlank() }.joinToString("\n").ifBlank {
            getString(R.string.ip_lookup_category_format, info.category.name)
        }
    }

    private fun loadHistory(): List<String> {
        val raw = prefs.getString("ip_lookup_history", "").orEmpty()
        return raw.split('\n').map { it.trim() }.filter { it.isNotBlank() }.distinct().take(10)
    }

    private fun saveHistory(entry: String) {
        val updated = (listOf(entry) + loadHistory()).distinct().take(10)
        prefs.edit().putString("ip_lookup_history", updated.joinToString("\n")).apply()
    }

    private fun renderHistory() {
        val history = loadHistory()
        binding.chipGroupHistory.removeAllViews()
        if (history.isEmpty()) {
            binding.scrollHistory.visibility = View.GONE
            return
        }
        binding.scrollHistory.visibility = View.VISIBLE
        for (item in history) {
            val chip = Chip(this).apply {
                text = item
                isCheckable = false
                setOnClickListener {
                    binding.editTarget.setText(item)
                    runLookup()
                }
            }
            ExpressiveSettingsHelper.styleExpressiveChip(chip)
            binding.chipGroupHistory.addView(chip)
        }
    }

    private fun copyText(label: String, value: String) {
        val cb = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cb.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, R.string.network_interfaces_copied, Toast.LENGTH_SHORT).show()
    }

    override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {
        if (lastExitCheckConnected != state.connected) {
            loadExitComparison()
        }
    }

    override fun onServiceConnected(service: ISagerNetService) {
        val connected = runCatching {
            val idx = service.state
            if (idx in BaseService.State.entries.indices) {
                val st = BaseService.State.entries[idx]
                DataStore.serviceState = st
                st.connected
            } else {
                DataStore.serviceState.connected
            }
        }.getOrDefault(DataStore.serviceState.connected)
        if (lastExitCheckConnected != connected) {
            loadExitComparison()
        }
    }
}
