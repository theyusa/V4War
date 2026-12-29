package io.nekohasekai.sagernet.hotspotshare.root

data class VpnRouteInfo(
    val tunInterface: String,
    val table: String,
)

data class HotspotSubnet(
    val iface: String,
    val cidr: String,
    val table: String = "main",
)

object RootRules {
    const val CHAIN_FORWARD = "throne_fwd"
    const val CHAIN_NAT = "throne_nat"
    const val CHAIN_DNS = "throne_dns"
    const val CHAIN_FORWARD_V6 = "throne_fwd6"
    const val CHAIN_TTL = "throne_ttl"
    const val CHAIN_TTL_V6 = "throne_ttl6"

    const val DEFAULT_BYPASS_TTL = 64
    const val MIN_BYPASS_TTL = 64
    const val MAX_BYPASS_TTL = 65

    const val PRIORITY_LOCAL_SUBNET = 10099
    const val PRIORITY_VPN_ROUTING = 10100

    private val TUN_REGEX = Regex("""\bdev\s+((?:tun|testtun|v4war-tun)\w*)""")
    private val TABLE_REGEX = Regex("""\btable\s+(\S+)""")
    private val SUBNET_REGEX = Regex("""^(\d+\.\d+\.\d+\.\d+/\d+)""")
    private val SAFE_IFACE_REGEX = Regex("""^[a-zA-Z0-9._-]+$""")

    /**
     * Parses the output of `ip route show table all` to find an active VPN TUN interface and its routing table.
     * Prefers non-local tables containing default routes (or 0.0.0.0/1 split routes) for the TUN interface.
     */
    fun parseVpnRoute(ipRouteLines: List<String>): VpnRouteInfo? {
        var splitDefaultRoute: VpnRouteInfo? = null
        var fallbackRoute: VpnRouteInfo? = null

        for (line in ipRouteLines) {
            val trimmed = line.trim()
            val tunMatch = TUN_REGEX.find(trimmed) ?: continue
            val iface = tunMatch.groupValues[1]

            val tableMatch = TABLE_REGEX.find(trimmed)
            val table = tableMatch?.groupValues?.get(1) ?: "main"

            // Skip local table routes (e.g. broadcast, local interface IP)
            if (table == "local") continue

            // A default route or route explicitly specifying the VPN table is highest priority
            if (trimmed.startsWith("default")) {
                return VpnRouteInfo(tunInterface = iface, table = table)
            }

            if ((trimmed.startsWith("0.0.0.0/1") || trimmed.startsWith("128.0.0.0/1")) && splitDefaultRoute == null) {
                splitDefaultRoute = VpnRouteInfo(tunInterface = iface, table = table)
            }

            if (fallbackRoute == null || (fallbackRoute.table == "main" && table != "main")) {
                fallbackRoute = VpnRouteInfo(tunInterface = iface, table = table)
            }
        }

        return splitDefaultRoute ?: fallbackRoute
    }

    /**
     * Identifies local IPv4 subnets for the given hotspot interfaces (e.g. 192.168.43.0/24 dev wlan0).
     */
    fun parseHotspotSubnets(
        ipRouteLines: List<String>,
        hotspotIfaces: Collection<String>,
    ): List<HotspotSubnet> {
        val result = mutableListOf<HotspotSubnet>()
        val seen = mutableSetOf<String>()
        val ifaceMatchers = hotspotIfaces.associateWith { iface ->
            Regex("""\bdev\s+${Regex.escape(iface)}(?:\s|$)""")
        }

        for (line in ipRouteLines) {
            val tableMatch = TABLE_REGEX.find(line)
            val table = tableMatch?.groupValues?.get(1) ?: "main"
            if (table == "local") continue

            val subnetMatch = SUBNET_REGEX.find(line) ?: continue
            val cidr = subnetMatch.groupValues[1]

            for ((iface, regex) in ifaceMatchers) {
                val key = "$iface|$cidr"
                if (regex.containsMatchIn(line) && seen.add(key)) {
                    result.add(HotspotSubnet(iface = iface, cidr = cidr, table = table))
                }
            }
        }

        return result
    }

    /**
     * Builds root shell commands to configure policy routing, rp_filter relaxation,
     * DNS hijacking to VPN TUN (fixing DHCP dnsmasq leaks/FakeIP), MSS clamping,
     * iptables forwarding & NAT, and IPv6 leak protection with guaranteed idempotency.
     */
    fun buildSetupCommands(
        vpn: VpnRouteInfo,
        hotspotIfaces: Collection<String>,
        subnets: Collection<HotspotSubnet>,
    ): List<String> {
        if (!SAFE_IFACE_REGEX.matches(vpn.tunInterface) || !SAFE_IFACE_REGEX.matches(vpn.table)) {
            return emptyList()
        }
        val safeIfaces = hotspotIfaces.filter { SAFE_IFACE_REGEX.matches(it) }
        val safeSubnets = subnets.filter {
            SAFE_IFACE_REGEX.matches(it.iface) && SAFE_IFACE_REGEX.matches(it.table)
        }
        val cmds = mutableListOf<String>()

        // 1. Enable IPv4 forwarding and relax asymmetric rp_filter checks in kernel
        cmds.add("sysctl -w net.ipv4.ip_forward=1 2>/dev/null || echo 1 > /proc/sys/net/ipv4/ip_forward")
        cmds.add("sysctl -w net.ipv4.conf.all.rp_filter=0 2>/dev/null || true")
        cmds.add("sysctl -w net.ipv4.conf.${vpn.tunInterface}.rp_filter=0 2>/dev/null || true")
        for (iface in safeIfaces) {
            cmds.add("sysctl -w net.ipv4.conf.$iface.rp_filter=0 2>/dev/null || true")
        }

        // 2. IPv4 FORWARD filter chain (remove existing jumps first to prevent duplicates, then insert exactly one)
        cmds.add("while iptables -D FORWARD -j $CHAIN_FORWARD 2>/dev/null; do :; done")
        cmds.add("iptables -N $CHAIN_FORWARD 2>/dev/null || true")
        cmds.add("iptables -F $CHAIN_FORWARD")
        cmds.add("iptables -I FORWARD 1 -j $CHAIN_FORWARD")
        // Clamp TCP MSS to PMTU to avoid blackholed TLS handshakes over TUN
        cmds.add("iptables -A $CHAIN_FORWARD -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu 2>/dev/null || true")
        for (iface in safeIfaces) {
            cmds.add("iptables -A $CHAIN_FORWARD -i $iface -o ${vpn.tunInterface} -j ACCEPT")
            // GKI kernels (Android 13-16) may omit legacy xt_state and only ship xt_conntrack
            cmds.add("iptables -A $CHAIN_FORWARD -i ${vpn.tunInterface} -o $iface -m conntrack --ctstate RELATED,ESTABLISHED -j ACCEPT 2>/dev/null || iptables -A $CHAIN_FORWARD -i ${vpn.tunInterface} -o $iface -m state --state RELATED,ESTABLISHED -j ACCEPT")
        }

        // 3. IPv4 DNS hijack in nat PREROUTING so client queries to phone's DHCP DNS (e.g. 192.168.43.1:53)
        // are routed into the VPN TUN (where sing-box hijacks port 53 for FakeIP/remote DNS instead of leaking via dnsmasq)
        cmds.add("while iptables -t nat -D PREROUTING -j $CHAIN_DNS 2>/dev/null; do :; done")
        cmds.add("iptables -t nat -N $CHAIN_DNS 2>/dev/null || true")
        cmds.add("iptables -t nat -F $CHAIN_DNS")
        cmds.add("iptables -t nat -I PREROUTING 1 -j $CHAIN_DNS")
        for (iface in safeIfaces) {
            cmds.add("iptables -t nat -A $CHAIN_DNS -i $iface -p udp --dport 53 -j DNAT --to-destination 1.1.1.1:53")
            cmds.add("iptables -t nat -A $CHAIN_DNS -i $iface -p tcp --dport 53 -j DNAT --to-destination 1.1.1.1:53")
        }

        // 4. IPv4 NAT MASQUERADE
        cmds.add("while iptables -t nat -D POSTROUTING -j $CHAIN_NAT 2>/dev/null; do :; done")
        cmds.add("iptables -t nat -N $CHAIN_NAT 2>/dev/null || true")
        cmds.add("iptables -t nat -F $CHAIN_NAT")
        cmds.add("iptables -t nat -I POSTROUTING 1 -j $CHAIN_NAT")
        cmds.add("iptables -t nat -A $CHAIN_NAT -o ${vpn.tunInterface} -j MASQUERADE")

        // 5. IPv6 leak protection: unconditionally drop hotspot IPv6 forward traffic
        cmds.add("while ip6tables -D FORWARD -j $CHAIN_FORWARD_V6 2>/dev/null; do :; done")
        cmds.add("ip6tables -N $CHAIN_FORWARD_V6 2>/dev/null || true")
        cmds.add("ip6tables -F $CHAIN_FORWARD_V6")
        cmds.add("ip6tables -I FORWARD 1 -j $CHAIN_FORWARD_V6")
        for (iface in safeIfaces) {
            cmds.add("ip6tables -A $CHAIN_FORWARD_V6 -i $iface -j DROP")
            cmds.add("ip6tables -A $CHAIN_FORWARD_V6 -o $iface -j DROP")
        }

        // 6. Clean prior rules at our priorities (idempotent)
        cmds.add("while ip rule del pref $PRIORITY_LOCAL_SUBNET 2>/dev/null; do :; done")
        cmds.add("while ip rule del pref $PRIORITY_VPN_ROUTING 2>/dev/null; do :; done")
        cmds.add("while ip -6 rule del pref $PRIORITY_VPN_ROUTING 2>/dev/null; do :; done")

        // 7. Add local subnet rules so client-to-client and client-to-gateway traffic stays in its local/main table
        for (subnet in safeSubnets) {
            cmds.add("ip rule add from all iif ${subnet.iface} to ${subnet.cidr} lookup ${subnet.table} pref $PRIORITY_LOCAL_SUBNET")
        }

        // 8. Add hotspot incoming traffic rule to lookup VPN routing table
        for (iface in safeIfaces) {
            cmds.add("ip rule add from all iif $iface lookup ${vpn.table} pref $PRIORITY_VPN_ROUTING")
        }

        return cmds
    }

    /**
     * Builds root shell commands to cleanly tear down rules and custom iptables chains.
     * All jumps in parent chains are stripped first before deleting chains.
     */
    fun buildTeardownCommands(): List<String> {
        return listOf(
            "while iptables -D FORWARD -j $CHAIN_FORWARD 2>/dev/null; do :; done",
            "iptables -F $CHAIN_FORWARD 2>/dev/null || true",
            "iptables -X $CHAIN_FORWARD 2>/dev/null || true",
            "while iptables -t nat -D PREROUTING -j $CHAIN_DNS 2>/dev/null; do :; done",
            "iptables -t nat -F $CHAIN_DNS 2>/dev/null || true",
            "iptables -t nat -X $CHAIN_DNS 2>/dev/null || true",
            "while iptables -t nat -D POSTROUTING -j $CHAIN_NAT 2>/dev/null; do :; done",
            "iptables -t nat -F $CHAIN_NAT 2>/dev/null || true",
            "iptables -t nat -X $CHAIN_NAT 2>/dev/null || true",
            "while ip6tables -D FORWARD -j $CHAIN_FORWARD_V6 2>/dev/null; do :; done",
            "ip6tables -F $CHAIN_FORWARD_V6 2>/dev/null || true",
            "ip6tables -X $CHAIN_FORWARD_V6 2>/dev/null || true",
            "while ip rule del pref $PRIORITY_LOCAL_SUBNET 2>/dev/null; do :; done",
            "while ip rule del pref $PRIORITY_VPN_ROUTING 2>/dev/null; do :; done",
            "while ip -6 rule del pref $PRIORITY_VPN_ROUTING 2>/dev/null; do :; done",
        ) + buildTtlTeardownCommands()
    }

    /**
     * Builds idempotent mangle-table commands that normalize outgoing IPv4 TTL and IPv6 Hop Limit
     * to [ttl] (clamped to 64..65) so tethered packets match native handset traffic and bypass
     * carrier hotspot-quota / TTL throttling inspection.
     */
    fun buildTtlBypassCommands(ttl: Int = DEFAULT_BYPASS_TTL): List<String> {
        val safeTtl = ttl.coerceIn(MIN_BYPASS_TTL, MAX_BYPASS_TTL)
        return listOf(
            "while iptables -t mangle -D POSTROUTING -j $CHAIN_TTL 2>/dev/null; do :; done",
            "iptables -t mangle -N $CHAIN_TTL 2>/dev/null || true",
            "iptables -t mangle -F $CHAIN_TTL 2>/dev/null || true",
            "iptables -t mangle -A $CHAIN_TTL -j TTL --ttl-set $safeTtl 2>/dev/null || true",
            "iptables -t mangle -I POSTROUTING 1 -j $CHAIN_TTL 2>/dev/null || true",
            "while ip6tables -t mangle -D POSTROUTING -j $CHAIN_TTL_V6 2>/dev/null; do :; done",
            "ip6tables -t mangle -N $CHAIN_TTL_V6 2>/dev/null || true",
            "ip6tables -t mangle -F $CHAIN_TTL_V6 2>/dev/null || true",
            "ip6tables -t mangle -A $CHAIN_TTL_V6 -j HL --hl-set $safeTtl 2>/dev/null || true",
            "ip6tables -t mangle -I POSTROUTING 1 -j $CHAIN_TTL_V6 2>/dev/null || true",
        )
    }

    /** Removes our mangle POSTROUTING TTL/HL chains cleanly. */
    fun buildTtlTeardownCommands(): List<String> = listOf(
        "while iptables -t mangle -D POSTROUTING -j $CHAIN_TTL 2>/dev/null; do :; done",
        "iptables -t mangle -F $CHAIN_TTL 2>/dev/null || true",
        "iptables -t mangle -X $CHAIN_TTL 2>/dev/null || true",
        "while ip6tables -t mangle -D POSTROUTING -j $CHAIN_TTL_V6 2>/dev/null; do :; done",
        "ip6tables -t mangle -F $CHAIN_TTL_V6 2>/dev/null || true",
        "ip6tables -t mangle -X $CHAIN_TTL_V6 2>/dev/null || true",
    )

    /**
     * Enables or restores carrier DUN APN & entitlement bypass (`tether_dun_required=0`),
     * preventing Android from routing hotspot data onto a separate metered carrier DUN APN.
     */
    fun buildDunBypassCommands(enable: Boolean): List<String> = if (enable) {
        listOf(
            "settings put global tether_dun_required 0 2>/dev/null || true",
            "settings put global tether_entitlement_check_state 0 2>/dev/null || true",
        )
    } else {
        listOf(
            "settings delete global tether_dun_required 2>/dev/null || true",
            "settings delete global tether_entitlement_check_state 2>/dev/null || true",
        )
    }

    /**
     * Fail-closed defense: when VPN drops, replaces forwarding rules with unconditional DROP
     * and kernel blackhole policy rules on hotspot interfaces to prevent carrier data leaks.
     */
    fun buildBlockTrafficCommands(hotspotIfaces: Collection<String>): List<String> {
        val safeIfaces = hotspotIfaces.filter { SAFE_IFACE_REGEX.matches(it) }
        val cmds = mutableListOf<String>()

        // 1. Remove prior VPN policy routing and install kernel blackhole rules for IPv4 & IPv6
        cmds.add("while ip rule del pref $PRIORITY_VPN_ROUTING 2>/dev/null; do :; done")
        cmds.add("while ip -6 rule del pref $PRIORITY_VPN_ROUTING 2>/dev/null; do :; done")
        for (iface in safeIfaces) {
            cmds.add("ip rule add from all iif $iface blackhole pref $PRIORITY_VPN_ROUTING")
            cmds.add("ip -6 rule add from all iif $iface blackhole pref $PRIORITY_VPN_ROUTING 2>/dev/null || true")
        }

        // 2. Clear DNS redirect & NAT table
        cmds.add("while iptables -t nat -D PREROUTING -j $CHAIN_DNS 2>/dev/null; do :; done")
        cmds.add("iptables -t nat -F $CHAIN_DNS 2>/dev/null || true")
        cmds.add("iptables -t nat -X $CHAIN_DNS 2>/dev/null || true")
        cmds.add("while iptables -t nat -D POSTROUTING -j $CHAIN_NAT 2>/dev/null; do :; done")
        cmds.add("iptables -t nat -F $CHAIN_NAT 2>/dev/null || true")
        cmds.add("iptables -t nat -X $CHAIN_NAT 2>/dev/null || true")

        // 3. Make throne_fwd strictly DROP all hotspot forward traffic
        cmds.add("while iptables -D FORWARD -j $CHAIN_FORWARD 2>/dev/null; do :; done")
        cmds.add("iptables -N $CHAIN_FORWARD 2>/dev/null || true")
        cmds.add("iptables -F $CHAIN_FORWARD")
        cmds.add("iptables -I FORWARD 1 -j $CHAIN_FORWARD")
        for (iface in safeIfaces) {
            cmds.add("iptables -A $CHAIN_FORWARD -i $iface -j DROP")
            cmds.add("iptables -A $CHAIN_FORWARD -o $iface -j DROP")
        }

        // 4. Make throne_fwd6 strictly DROP all IPv6 traffic
        cmds.add("while ip6tables -D FORWARD -j $CHAIN_FORWARD_V6 2>/dev/null; do :; done")
        cmds.add("ip6tables -N $CHAIN_FORWARD_V6 2>/dev/null || true")
        cmds.add("ip6tables -F $CHAIN_FORWARD_V6")
        cmds.add("ip6tables -I FORWARD 1 -j $CHAIN_FORWARD_V6")
        for (iface in safeIfaces) {
            cmds.add("ip6tables -A $CHAIN_FORWARD_V6 -i $iface -j DROP")
            cmds.add("ip6tables -A $CHAIN_FORWARD_V6 -o $iface -j DROP")
        }

        return cmds
    }
}
