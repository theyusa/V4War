package io.nekohasekai.sagernet.ui.profiles

import android.content.Context
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.Formatter
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.preference.PreferenceDataStore
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.utils.HapticHelper.HapticKind
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.TestShowItems
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.ktx.alert
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.pickedSurface
import io.nekohasekai.sagernet.ktx.tryToShow
import io.nekohasekai.sagernet.ui.test.LatencyColors
import io.nekohasekai.sagernet.ui.test.RowPhase
import io.nekohasekai.sagernet.ui.test.ServiceCheckDialog
import io.nekohasekai.sagernet.ui.test.ServiceResults
import moe.matsuri.nb4a.Protocols
import moe.matsuri.nb4a.Protocols.getProtocolColor
import android.graphics.drawable.GradientDrawable
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.utils.Theme
import kotlin.math.roundToInt
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * The texts of one card, computed apart from the views so the grid can align the error lines of neighbours: the
 * result holds the desktop DisplayTestResult as separate items that wrap between each other (or the live test phase)
 * and has its own line above the badges; the error line is the Android-only `test_error` of a
 * failed test. A [brief] row (compactProfileRows) keeps the first result item only and has no address, traffic or
 * error line: its result still opens the error.
 */
internal class RowContent(
    val result: CharSequence,
    val resultDescription: String?,
    val resultDimmed: Boolean,
    val testing: Boolean,
    val services: CharSequence,
    val servicesDescription: String?,
    val traffic: String,
    val trafficDescription: String?,
    val address: String,
    val error: String?,
    private val brief: Boolean,
) {
    /** The lines under the type line, which a grid neighbour keeps room for; the lines above align by themselves. */
    val rows: Int
        get() = if (error != null && !brief) ROW_ERROR else 0

    /** One result item: [spoken] stands in for its symbols. */
    private class Item(val text: String, @ColorInt val color: Int, val spoken: String)

    companion object {
        const val ROW_ERROR = 1

        private const val LRO = "\u202D"
        private const val NBSP = "\u00A0"

        /** Between items, where the line may break. */
        private const val GAP = "\u2002 "

        /** A core rate: "34.13Mbps". */
        private val RATE = Regex("""(\d+(?:\.\d+)?)\s*([KMG]bps)""", RegexOption.IGNORE_CASE)

        fun of(context: Context, profile: ProxyEntity, adapter: ProfileListAdapter): RowContent {
            val secondary = context.getColorAttr(android.R.attr.textColorSecondary)
            val brief = adapter.isCompactRow
            val showTraffic = !brief && profile.rx + profile.tx != 0L
            val up = Formatter.formatShortFileSize(context, profile.tx)
            val down = Formatter.formatShortFileSize(context, profile.rx)
            val address = profile.cardAddress(brief, adapter.host?.alwaysShowAddress == true).ifBlank {
                if (!brief && profile.type == "byedpi") context.getString(R.string.dpi_no_strategy) else ""
            }

            val phase = adapter.phaseOf(profile.id)
            val latency = profile.latency
            val color = adapter.latencyColors(context).of(latency).takeIf { it != 0 } ?: secondary
            val result = SpannableStringBuilder()
            var description: String? = null
            // Profile::DisplayTestResult: a failed or connect-only test shows its verdict alone
            when {
                phase == RowPhase.TESTING -> result.append(context.getString(R.string.connection_test_testing))
                latency == ProxyEntity.LATENCY_CONNECT_ONLY || latency == ProxyEntity.LATENCY_STALLED || latency < 0 -> result.append(
                    context.getString(
                        when (latency) {
                            ProxyEntity.LATENCY_CONNECT_ONLY -> R.string.test_connect_ok
                            ProxyEntity.LATENCY_STALLED -> R.string.test_stalled
                            else -> R.string.profile_test_failed
                        }
                    ),
                    ForegroundColorSpan(color),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )

                else -> {
                    val items = testResult(context, profile, TestShowItems.of(adapter.testItemsToShow), color, secondary)
                        .let { if (brief) it.take(1) else it }
                    if (items.isNotEmpty()) {
                        result.append(LRO)
                        items.forEachIndexed { index, item ->
                            if (index > 0) result.append(GAP)
                            result.append(item.text, ForegroundColorSpan(item.color), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        description = items.joinToString(", ") { it.spoken }
                    } else if (phase == RowPhase.QUEUED) {
                        result.append(context.getString(R.string.profiles_test_queued))
                    }
                }
            }
            val checks = if (brief || phase == RowPhase.TESTING) {
                emptyList<ServiceResults.Check>()
            } else {
                ServiceResults.shown(profile.serviceChecks)
            }
            val services = if (checks.isNotEmpty()) ServiceResults.iconStrip(context, checks) else ""
            val servicesDescription = if (checks.isNotEmpty()) ServiceResults.spoken(context, checks) else null
            val error = if (phase == null) profile.testError?.takeIf { it.isNotBlank() } else null
            return RowContent(
                result = result,
                resultDescription = description,
                resultDimmed = phase == RowPhase.QUEUED,
                testing = phase == RowPhase.TESTING,
                services = services,
                servicesDescription = servicesDescription,
                traffic = if (showTraffic) "↓" + down.replace(" ", NBSP) + " · ↑" + up.replace(" ", NBSP) else "",
                trafficDescription = if (showTraffic) context.getString(R.string.profile_row_traffic, up, down) else null,
                address = address,
                error = error,
                brief = brief,
            )
        }

        /**
         * The items of Profile::DisplayTestResult (Profile.cpp:36-56): flag and latency in the latency colour, then
         * the speeds and the egress IP as the group's test_items_to_show allows.
         */
        private fun testResult(
            context: Context,
            profile: ProxyEntity,
            show: TestShowItems,
            @ColorInt color: Int,
            @ColorInt secondary: Int,
        ): List<Item> {
            val latency = profile.latency
            val items = ArrayList<Item>()
            val head = ArrayList<String>()
            val headSpoken = ArrayList<String>()
            profile.testCountry?.takeIf { it.isNotEmpty() }?.let { country ->
                val code = country.length == 2 && country.all { it in 'A'..'Z' || it in 'a'..'z' }
                head += if (code) ProxyEntity.countryFlag(country) else country
                headSpoken += if (code) countryName(country) else country
            }
            if (latency > 0) {
                head += "$latency${NBSP}ms"
                headSpoken += "$latency ms"
            }
            if (head.isNotEmpty()) {
                val headText = if (latency <= 0) head.joinToString(NBSP) + NBSP else head.joinToString(NBSP)
                items += Item(headText, color, headSpoken.joinToString(", "))
            }
            if (show.showSpeed) speeds(context, profile.dlSpeed, profile.ulSpeed, secondary)?.let { items += it }
            val ip = profile.ipOut.orEmpty()
            if (show.showIp && ip.isNotEmpty()) {
                items += Item("🌐$NBSP$ip", secondary, context.getString(R.string.profile_row_ip, ip))
            }
            return items
        }

        /** "↓34.1 ↑11.6 Mbps": three significant digits, one unit when both rates share it; "N/A" is left out. */
        private fun speeds(context: Context, dl: String?, ul: String?, @ColorInt color: Int): Item? {
            fun parse(text: String?): Pair<String, String>? {
                if (text.isNullOrEmpty() || text == ProxyEntity.SPEED_NA) return null
                val match = RATE.matchEntire(text.trim()) ?: return text to ""
                val value = BigDecimal(match.groupValues[1])
                val decimals = when {
                    value >= BigDecimal(100) -> 0
                    value >= BigDecimal.TEN -> 1
                    else -> 2
                }
                return value.setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() to
                    match.groupValues[2]
            }

            val down = parse(dl)
            val up = parse(ul)
            if (down == null && up == null) return null
            val shared = down != null && up != null && down.second.isNotEmpty() && down.second == up.second
            fun part(arrow: String, rate: Pair<String, String>, unit: Boolean) =
                arrow + rate.first + if (unit && rate.second.isNotEmpty()) NBSP + rate.second else ""

            val text = when {
                down != null && up != null && shared -> "⚡${down.first}/${up.first}$NBSP${up.second}"
                down != null && up != null -> "⚡${part("", down, true)}/${part("", up, true)}"
                down != null -> "⚡${part("↓", down, true)}"
                else -> "⚡${part("↑", up!!, true)}"
            }
            val spoken = listOfNotNull(
                down?.let { context.getString(R.string.profile_row_download, "${it.first} ${it.second}".trim()) },
                up?.let { context.getString(R.string.profile_row_upload, "${it.first} ${it.second}".trim()) },
            ).joinToString(", ")
            return Item(text, color, spoken)
        }

        private fun countryName(code: String): String =
            runCatching { Locale.Builder().setRegion(code.uppercase(Locale.ROOT)).build().displayCountry }
                .getOrNull()?.takeIf { it.isNotEmpty() } ?: code
    }
}

private enum class CoreBadgeKind { NONE, XRAY, SINGBOX, PLUGIN }

private data class TypeBadges(
    val protocol: String,
    val core: String = "",
    val coreKind: CoreBadgeKind = CoreBadgeKind.NONE,
    val security: String = "",
)

/**
 * The badge chips of a profile card: protocol (theme/protocol color), optional core (Xray / sing-box / Plugin),
 * and optional security (TLS / REALITY / etc.), each rendered in its own colored pill without parentheses.
 */
private object TypeLabel : OnPreferenceDataStoreChangeListener {
    private class Flags(
        val showSecurity: Boolean,
        val showCore: Boolean,
        val skipCert: Boolean,
        val defaultCore: String,
    )

    @Volatile
    private var flags: Flags? = null

    init {
        DataStore.configurationStore.registerChangeListener(this)
    }

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        if (key == SettingsRegistry.SHOW_CONFIG_SECURITY.key ||
            key == SettingsRegistry.SHOW_CONFIG_CORE.key ||
            key == SettingsRegistry.SKIP_CERT.key ||
            key == SettingsRegistry.DEFAULT_CORE.key
        ) flags = null
    }

    fun of(profile: ProxyEntity): TypeBadges {
        val current = flags ?: Flags(
            DataStore.showConfigSecurity,
            DataStore.showConfigCore,
            DataStore.skipCert,
            DataStore.defaultCore,
        ).also { flags = it }
        val protocol = profile.displayType()
        var coreLabel = ""
        var coreKind = CoreBadgeKind.NONE
        if (current.showCore && profile.type != "autoselector" && profile.type != "chain") {
            val isPlugin = profile.type == "plugin" ||
                profile.outbound is io.nekohasekai.sagernet.plugin.PluginOutbound ||
                profile.outbound.isLocalSocksPlugin()
            if (isPlugin) {
                coreLabel = "Plugin"
                coreKind = CoreBadgeKind.PLUGIN
            } else {
                val core = io.nekohasekai.sagernet.outbound.common.DualCoreBuilder.resolveCore(
                    profile.outbound,
                    io.nekohasekai.sagernet.outbound.BuildContext(
                        skipCert = current.skipCert,
                        defaultCore = current.defaultCore,
                    ),
                )
                if (core == io.nekohasekai.sagernet.outbound.CoreType.XRAY) {
                    coreLabel = "Xray"
                    coreKind = CoreBadgeKind.XRAY
                } else {
                    coreLabel = "sing-box"
                    coreKind = CoreBadgeKind.SINGBOX
                }
            }
        }
        val security = if (current.showSecurity) formatSecurityBadge(profile, current.skipCert) else ""
        return TypeBadges(protocol = protocol, core = coreLabel, coreKind = coreKind, security = security)
    }

    private fun formatSecurityBadge(profile: ProxyEntity, skipCert: Boolean): String {
        val ob = profile.outbound
        val info = ob.effectiveSecurity(skipCert)
        if (info.label.isEmpty()) return ""
        if (info.label.equals("Encrypted", ignoreCase = true)) {
            val protoSec = when (ob) {
                is io.nekohasekai.sagernet.outbound.types.WireGuard ->
                    if (ob.hasAmnezia()) "AWG" else "Noise"
                is io.nekohasekai.sagernet.outbound.types.Shadowsocks -> {
                    val m = ob.method.trim().removePrefix("2022-blake3-")
                    val base = m.ifEmpty { "AEAD" }
                    ob.shadowTls?.let { "ShadowTLS v${it.version}" } ?: base
                }
                is io.nekohasekai.sagernet.outbound.types.Vless ->
                    if (info.transport.isEmpty()) "VLESS-Enc" else "${info.transport}+VLESS-Enc"
                is io.nekohasekai.sagernet.outbound.types.Snell ->
                    if (info.transport.isEmpty()) "AEAD" else "AEAD ${info.transport}"
                else -> when (profile.type) {
                    "ssh" -> "SSH"
                    "ikev2" -> "IPsec"
                    "tailscale" -> "Noise"
                    "openvpn" -> "TLS"
                    else -> info.transport.ifEmpty { "AEAD" }
                }
            }
            return if (info.isDangerous) "⚠️ $protoSec" else protoSec
        }
        val text = if (info.transport.isEmpty()) info.label else "${info.transport}+${info.label}"
        return if (info.isDangerous) "⚠️ $text" else text
    }
}

internal class ProfileRowHolder(view: View, private val adapter: ProfileListAdapter) :
    RecyclerView.ViewHolder(view) {

    private val card = view as MaterialCardView
    private val selectCheck: CheckBox = view.findViewById(R.id.select_check)
    private val name: TextView = view.findViewById(R.id.profile_name)
    private val editButton: View = view.findViewById(R.id.edit)
    private val shareButton: View = view.findViewById(R.id.share)
    private val moreButton: View = view.findViewById(R.id.more)
    private val addressRow: View? = view.findViewById(R.id.profile_address_row)
    private val address: TextView = view.findViewById(R.id.profile_address)
    private val result: TextView = view.findViewById(R.id.profile_result)
    private val testProgress: View = view.findViewById(R.id.test_progress)
    private val type: TextView = view.findViewById(R.id.profile_type)
    private val coreBadge: TextView? = view.findViewById(R.id.profile_core)
    private val securityBadge: TextView? = view.findViewById(R.id.profile_security)
    private val traffic: TextView = view.findViewById(R.id.traffic_text)
    private val trafficInline: TextView? = view.findViewById(R.id.traffic_text_inline)
    private val services: TextView? = view.findViewById(R.id.profile_services)
    private val error: TextView = view.findViewById(R.id.profile_error)
    private val selectedIndicator: View = view.findViewById(R.id.selected_indicator)
    private val pinIcon: View = view.findViewById(R.id.pin_icon)

    lateinit var profile: ProxyEntity
        private set

    /** The row's profile is still loading: the card is blank and ignores taps. */
    var placeholder = false
        private set

    /** The bound profile, null while [placeholder] or before the first bind. */
    val boundProfile: ProxyEntity? get() = if (placeholder || !::profile.isInitialized) null else profile

    /** The optional rows of the last bind ([RowContent.rows]), null before the first. */
    var boundRows: Int? = null
        private set
    var boundTx = Long.MIN_VALUE
        private set
    var boundRx = Long.MIN_VALUE
        private set

    init {
        view.setHapticClickListener(HapticKind.SELECTION) {
            boundProfile?.let { adapter.host?.onRowClick(it) }
        }
        view.setOnLongClickListener { v ->
            val profile = boundProfile
            profile != null && adapter.host?.onRowLongClick(this, profile, v.isInTouchMode) == true
        }
        editButton.setHapticClickListener {
            boundProfile?.let { adapter.host?.itemMenu?.edit(it, adapter.group) }
        }
        shareButton.setHapticClickListener { button ->
            boundProfile?.let { adapter.host?.itemMenu?.showShare(button, it) }
        }
        moreButton.setHapticClickListener { button ->
            boundProfile?.let { adapter.host?.itemMenu?.showMenu(button, it, adapter) }
        }
        // Only the result opens the error; the error line selects the profile like the rest of the card.
        result.setHapticClickListener {
            val row = boundProfile ?: return@setHapticClickListener
            val text = row.testError?.takeIf { error -> error.isNotBlank() } ?: return@setHapticClickListener
            val ss = row.outbound as? io.nekohasekai.sagernet.outbound.types.Shadowsocks
            val message = if (ss != null && needsClockHint(ss.method, text)) {
                text + "\n\n" + it.context.getString(R.string.ss2022_clock_hint)
            } else text
            it.context.alert(message).tryToShow()
        }
        services?.setHapticClickListener {
            val bound = boundProfile ?: return@setHapticClickListener
            if (bound.serviceChecks.isNotEmpty()) {
                ServiceCheckDialog.show(it.context, bound.displayName(), bound.serviceChecks)
            }
        }
        result.isFocusable = false
    }

    fun bind(profile: ProxyEntity) {
        this.profile = profile
        placeholder = false
        val context = itemView.context
        name.text = profile.cardTitle()
        pinIcon.isVisible = adapter.isPinned(profile.id)
        val badges = TypeLabel.of(profile)
        val isDark = Theme.usingNightMode(context) || Theme.isBlackTheme(context)
        val chipAlpha = if (Theme.isBlackTheme(context)) 0.18 else 0.14
        fun stylePill(tv: TextView, label: String, @ColorInt color: Int) {
            tv.text = label
            tv.setTextColor(color)
            tv.background = GradientDrawable().apply {
                cornerRadius = dp2px(6).toFloat()
                setColor(ColorUtils.setAlphaComponent(color, (255 * chipAlpha).toInt()))
            }
        }

        val protoColor = context.getProtocolColor(profile.type)
        stylePill(type, badges.protocol, protoColor)

        coreBadge?.let { badge ->
            if (badges.core.isNotEmpty()) {
                val coreColor = when (badges.coreKind) {
                    CoreBadgeKind.XRAY -> Color.parseColor(if (isDark) "#FBBF24" else "#D97706")
                    CoreBadgeKind.SINGBOX -> Color.parseColor(if (isDark) "#38BDF8" else "#0284C7")
                    CoreBadgeKind.PLUGIN -> Color.parseColor(if (isDark) "#C084FC" else "#7C3AED")
                    CoreBadgeKind.NONE -> protoColor
                }
                stylePill(badge, badges.core, coreColor)
                badge.isVisible = true
            } else {
                badge.isVisible = false
            }
        }

        securityBadge?.let { badge ->
            if (badges.security.isNotEmpty()) {
                val lower = badges.security.lowercase(Locale.ROOT)
                val isWeak = lower.contains("insecure") || lower.contains("plain") || lower.contains("raw") || lower.contains("compromised") || lower == "none"
                val secColor = when {
                    isWeak -> Color.parseColor(if (isDark) "#F87171" else "#DC2626")
                    else -> Color.parseColor(if (isDark) "#34D399" else "#059669")
                }
                stylePill(badge, badges.security, secColor)
                badge.isVisible = true
            } else {
                badge.isVisible = false
            }
        }
        bindContent()
        bindState()
    }

    /** The address, result, traffic and error texts. */
    fun bindContent() {
        val content = RowContent.of(itemView.context, profile, adapter)
        val hasAddress = content.address.isNotEmpty()
        address.text = content.address
        address.isVisible = hasAddress
        addressRow?.isVisible = hasAddress
        val stalled = !content.testing && profile.latency == ProxyEntity.LATENCY_STALLED
        result.background = if (stalled) {
            val tint = adapter.latencyColors(itemView.context).of(profile.latency)
            GradientDrawable().apply {
                cornerRadius = dp2px(18).toFloat()
                setColor(ColorUtils.setAlphaComponent(tint, 28))
                setStroke(dp2px(1), ColorUtils.setAlphaComponent(tint, 90))
            }
        } else null
        val horizontal = if (stalled) dp2px(9) else 0
        val vertical = if (stalled) dp2px(3) else 0
        result.setPaddingRelative(horizontal, vertical, horizontal, vertical)
        result.text = content.result
        result.contentDescription = content.resultDescription
        result.alpha = if (content.resultDimmed) 0.5f else 1f
        result.isVisible = content.result.isNotEmpty()
        testProgress.isVisible = content.testing
        val hasTraffic = content.traffic.isNotEmpty()
        traffic.text = content.traffic
        traffic.contentDescription = content.trafficDescription
        traffic.isVisible = hasAddress && hasTraffic
        trafficInline?.let { inline ->
            inline.text = content.traffic
            inline.contentDescription = content.trafficDescription
            inline.isVisible = !hasAddress && hasTraffic
        }
        services?.apply {
            text = content.services
            contentDescription = content.servicesDescription
            alpha = if (content.resultDimmed) 0.5f else 1f
            isVisible = content.services.isNotEmpty()
            isClickable = content.services.isNotEmpty()
        }
        error.text = content.error?.let(Protocols::genFriendlyMsg)
        error.maxLines = if (adapter.isCompact) 1 else 2
        result.isClickable = content.error != null

        val rows = content.rows
        val reserved = adapter.neighbourRows(bindingAdapterPosition) and rows.inv()
        error.visibility = rowVisibility(rows, reserved, RowContent.ROW_ERROR)
        val previous = boundRows
        boundRows = rows
        boundTx = profile.tx
        boundRx = profile.rx
        if (previous != null && previous != rows) adapter.refreshRowNeighbours(bindingAdapterPosition)
    }

    /** A row whose profile is not loaded yet: an empty card of the usual height until [bind]. */
    fun bindPlaceholder() {
        placeholder = true
        name.text = ""
        type.text = ""
        type.background = null
        coreBadge?.isVisible = false
        securityBadge?.isVisible = false
        for (view in listOfNotNull(address, result, testProgress, traffic, services, error, selectCheck, editButton, shareButton, moreButton, pinIcon)) {
            view.isVisible = false
        }
        applyCardColors(selected = false, checked = false)
        onRecycled()
        // no optional rows: the real bind that follows lines its grid neighbours up again
        boundRows = 0
    }

    /** A recycled card belongs to no grid row yet: its next bind must not refresh neighbours. */
    fun onRecycled() {
        boundRows = null
        boundTx = Long.MIN_VALUE
        boundRx = Long.MIN_VALUE
    }

    /** A row missing here but shown by a card of the same grid row keeps its height (INVISIBLE). */
    private fun rowVisibility(rows: Int, reserved: Int, row: Int) = when {
        rows and row != 0 -> View.VISIBLE
        reserved and row != 0 -> View.INVISIBLE
        else -> View.GONE
    }

    /** Selection, running state, multi-select check and the row buttons. */
    fun bindState() {
        val host = adapter.host ?: return
        val id = boundProfile?.id ?: return
        val selecting = host.selection.active
        val buttons = !host.select && !selecting
        selectCheck.isVisible = selecting
        selectCheck.isChecked = selecting && host.selection.isChecked(id)
        editButton.isVisible = buttons && !adapter.isCompact && !adapter.isCompactRow
        shareButton.isVisible = buttons && !adapter.isCompact && !adapter.isCompactRow
        moreButton.isVisible = buttons
        applyCardColors(host.isSelectedProfile(id), selectCheck.isChecked)
    }

    private fun applyCardColors(selected: Boolean, checked: Boolean) {
        val context = card.context
        selectedIndicator.isVisible = false
        card.strokeColor = Theme.resolveCardStrokeColor(context, selected = selected)
        card.strokeWidth = Theme.resolveCardStrokeWidthPx(context, selected = selected).roundToInt()
        card.cardElevation = 0f
        card.setCardBackgroundColor(cardBackground(context, selected = selected, checked = checked))
    }

    companion object {
        @ColorInt
        private fun cardBackground(context: Context, selected: Boolean, checked: Boolean): Int {
            val surface = Theme.resolveCardBackground(context)
            var background = surface
            if (selected) {
                val primary = Theme.getSeedPrimaryColor(context)
                val tintAlpha = when {
                    Theme.isPureAmoled(context) -> 18
                    Theme.isTintedAmoled(context) -> 34
                    else -> 24
                }
                background = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(primary, tintAlpha), surface)
            }
            return if (checked) context.pickedSurface(background) else background
        }

        fun latencyColors(context: Context): LatencyColors = LatencyColors.text(
            context,
            cardBackground(context, selected = false, checked = false),
            cardBackground(context, selected = true, checked = false),
            cardBackground(context, selected = false, checked = true),
            cardBackground(context, selected = true, checked = true),
        )
    }
}

internal fun needsClockHint(method: String, error: String): Boolean =
    method.startsWith("2022-") && listOf("reset by peer", "EOF", "timestamp", "clock skew").any {
        error.contains(it, ignoreCase = true)
    }
