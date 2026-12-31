package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.diagnostics.DiagnosticBooleanSetting.*

/** Deterministic isolated configuration regressions, not real-device traffic tests. */
object DiagnosticBuiltIns {
    private fun set(key: DiagnosticBooleanSetting, value: Boolean) = DiagnosticStep.SetBoolean(key, value)
    private fun check(path: String, expected: Boolean) = DiagnosticStep.AssertConfig(path, expected)
    private fun packages(path: String, expected: List<String>) = DiagnosticStep.AssertConfigPackages(path, expected)

    private fun setScalar(key: DiagnosticScalarSetting, raw: Any) = DiagnosticStep.SetScalar(key, key.parse(raw))
    private fun checkScalar(key: DiagnosticScalarSetting, raw: Any) = DiagnosticStep.AssertConfigScalar(key, key.parse(raw))

    fun scenarios(): List<DiagnosticScenario> {
        val sample = listOf("example.diagnostics.alpha", "example.diagnostics.beta")
        return listOf(
            DiagnosticScenario("adblock-config", "AdBlock and DNS Guard", DiagnosticCategory.ROUTING,
                DiagnosticAdblockCheck.values().map { DiagnosticStep.AssertAdblock(it) }),
            DiagnosticScenario("fast-fail-config", "Fast Fail configuration", DiagnosticCategory.FAST_FAIL, listOf(
                set(VPN_MODE, true), set(IPV6, true), set(FAST_FAIL, true),
                check("lx.fast_fail", true), check("lx.fast_fail.ipv6_only", true),
                check("lx.fast_fail.ipv6_probe.confirmed_only", true),
                set(FAST_FAIL, false), check("lx.fast_fail", false),
                check("dns.adaptive_direct_servers", true),
                set(FAST_FAIL, true), set(IPV6, false), check("lx.fast_fail", false),
                check("dns.adaptive_direct_servers", false),
            )),
            DiagnosticScenario("transport-policy-config", "Fast Fail, QUIC and MASQUE policy", DiagnosticCategory.QUIC, listOf<DiagnosticStep>(
                set(VPN_MODE, true), set(IPV6, true), set(FAST_FAIL, true),
                DiagnosticStep.SetFixture(DiagnosticConfigFixture.TCP_ONLY),
                check("route.unqualified_quic_reject", true), check("route.tcp_lookahead", true),
                set(FAST_FAIL, false), check("route.tcp_lookahead", false), check("route.unqualified_quic_reject", true),
                set(FAST_FAIL, true), DiagnosticStep.AddRouteRule("domain:direct.example.invalid", DiagnosticRouteTarget.DIRECT),
                check("route.tcp_lookahead", false), check("route.unqualified_quic_reject", true),
                DiagnosticStep.SetFixture(DiagnosticConfigFixture.UDP_CAPABLE),
                check("route.unqualified_quic_reject", false), check("route.tcp_lookahead", false),
                DiagnosticStep.AssertMasquePolicy(DiagnosticMasquePolicy.AUTO_UDP),
                DiagnosticStep.AssertMasquePolicy(DiagnosticMasquePolicy.AUTO_TCP),
                DiagnosticStep.AssertMasquePolicy(DiagnosticMasquePolicy.H2_UDP),
                DiagnosticStep.AssertMasquePolicy(DiagnosticMasquePolicy.H2_TCP),
                DiagnosticStep.AssertMasquePolicy(DiagnosticMasquePolicy.H3_UDP),
                DiagnosticStep.AssertMasquePolicy(DiagnosticMasquePolicy.H3_TCP),
            )),
            DiagnosticScenario("dns-cache-config", "DNS cache configuration", DiagnosticCategory.DNS, listOf(
                setScalar(DiagnosticScalarSetting.DNS_CACHE_CAPACITY, 4096L), checkScalar(DiagnosticScalarSetting.DNS_CACHE_CAPACITY, 4096L),
                setScalar(DiagnosticScalarSetting.DNS_CACHE_CAPACITY, 65536L), checkScalar(DiagnosticScalarSetting.DNS_CACHE_CAPACITY, 65536L),
                set(DNS_DISABLE_CACHE, false), set(DNS_DISABLE_EXPIRE, false), set(DNS_OPTIMISTIC, true),
                check("dns.optimistic", true), set(DNS_DISABLE_CACHE, true),
                check("dns.disable_cache", true), check("dns.optimistic", false),
                set(DNS_DISABLE_CACHE, false), set(DNS_DISABLE_EXPIRE, true),
                check("dns.disable_expire", true), check("dns.optimistic", false),
                set(DNS_DISABLE_EXPIRE, false), check("dns.optimistic", true),
                set(DNS_REVERSE_MAPPING, true), check("dns.reverse_mapping", true),
                set(DNS_REVERSE_MAPPING, false), check("dns.reverse_mapping", false),
            )),
            DiagnosticScenario("dns-topology-config", "DNS topology and persistence", DiagnosticCategory.DNS, listOf(
                set(FAKE_IP, false), set(DNS_PERSIST_CACHE, false), check("dns.fakeip", false),
                check("experimental.cache_file.store_dns", false), check("experimental.cache_file.store_fakeip", false),
                set(DNS_PERSIST_CACHE, true), check("experimental.cache_file.store_dns", true), check("experimental.cache_file.store_fakeip", true),
                set(DNS_PERSIST_CACHE, false), set(FAKE_IP, true), set(FAKE_IP_DISABLE_IPV6, false),
                check("dns.fakeip", true), check("dns.fakeip.ipv6", true), check("experimental.cache_file.store_dns", false), check("experimental.cache_file.store_fakeip", true),
                set(FAKE_IP_DISABLE_IPV6, true), check("dns.fakeip", true), check("dns.fakeip.ipv6", false),
                set(FAKE_IP, false), check("dns.fakeip", false), check("experimental.cache_file.store_fakeip", false),
                set(DNS_USE_HOSTS, true), check("dns.hosts", true), set(DNS_USE_HOSTS, false), check("dns.hosts", false),
                set(DNS_PAIR_FIXTURE, false), set(DNS_GROUP, true), check("dns.group", false),
                set(DNS_PAIR_FIXTURE, true), check("dns.group", true), set(DNS_GROUP, false), check("dns.group", false),
            )),
            DiagnosticScenario("app-proxy-config", "App proxy configuration", DiagnosticCategory.APP_PROXY, listOf(
                set(VPN_MODE, true), set(APP_PROXY, true), DiagnosticStep.SetPackages(sample),
                set(APP_PROXY_BYPASS, true), packages("tun.exclude_package", sample), packages("tun.include_package", emptyList()),
                set(APP_PROXY_BYPASS, false), packages("tun.include_package", sample), packages("tun.exclude_package", emptyList()),
                set(APP_PROXY, false), packages("tun.include_package", emptyList()), packages("tun.exclude_package", emptyList()),
            )),
            DiagnosticScenario("tun-config", "TUN configuration", DiagnosticCategory.ROUTING, listOf(
                set(VPN_MODE, true), set(TUN_STRICT_ROUTE, true), check("tun.auto_route", true), check("tun.strict_route", true),
                set(HTTP_PROXY, true), check("tun.platform.http_proxy", true),
                set(HTTP_PROXY, false), check("tun.platform.http_proxy", false),
                setScalar(DiagnosticScalarSetting.TUN_MTU, 1280L), checkScalar(DiagnosticScalarSetting.TUN_MTU, 1280L),
                setScalar(DiagnosticScalarSetting.TUN_MTU, 1500L), checkScalar(DiagnosticScalarSetting.TUN_MTU, 1500L),
                setScalar(DiagnosticScalarSetting.TUN_STACK, "gvisor"), checkScalar(DiagnosticScalarSetting.TUN_STACK, "gvisor"),
                setScalar(DiagnosticScalarSetting.TUN_STACK, "mixed"), checkScalar(DiagnosticScalarSetting.TUN_STACK, "mixed"),
                setScalar(DiagnosticScalarSetting.TUN_STACK, "system"), checkScalar(DiagnosticScalarSetting.TUN_STACK, "system"),
                setScalar(DiagnosticScalarSetting.TUN_STACK, "auto"), checkScalar(DiagnosticScalarSetting.TUN_STACK, "auto"),
            )),
            DiagnosticScenario("settings-matrix-config", "V4War settings combinations", DiagnosticCategory.SETTINGS, listOf(
                DiagnosticStep.ResetOverlay(1),
                set(VPN_MODE, true), set(IPV6, true), set(FAST_FAIL, true),
                set(FAKE_IP, true), set(FAKE_IP_DISABLE_IPV6, false),
                setScalar(DiagnosticScalarSetting.TUN_STACK, "gvisor"),
                setScalar(DiagnosticScalarSetting.TUN_MTU, 1280L),
                set(APP_PROXY, true), set(APP_PROXY_BYPASS, false), DiagnosticStep.SetPackages(sample),
                check("lx.fast_fail", true), check("dns.fakeip", true), check("dns.fakeip.ipv6", true),
                checkScalar(DiagnosticScalarSetting.TUN_STACK, "gvisor"),
                checkScalar(DiagnosticScalarSetting.TUN_MTU, 1280L),
                packages("tun.include_package", sample),
                DiagnosticStep.ResetOverlay(2),
                set(VPN_MODE, true), set(IPV6, false), set(FAST_FAIL, true),
                set(FAKE_IP, true), set(FAKE_IP_DISABLE_IPV6, true),
                setScalar(DiagnosticScalarSetting.TUN_STACK, "mixed"),
                setScalar(DiagnosticScalarSetting.TUN_MTU, 1500L),
                set(APP_PROXY, true), set(APP_PROXY_BYPASS, true), DiagnosticStep.SetPackages(sample),
                check("lx.fast_fail", false), check("dns.adaptive_direct_servers", false),
                check("dns.fakeip", true), check("dns.fakeip.ipv6", false),
                checkScalar(DiagnosticScalarSetting.TUN_STACK, "mixed"),
                checkScalar(DiagnosticScalarSetting.TUN_MTU, 1500L),
                packages("tun.exclude_package", sample),
                DiagnosticStep.ResetOverlay(3),
                set(VPN_MODE, true), set(IPV6, true), set(FAST_FAIL, false),
                set(FAKE_IP, false), set(DNS_PERSIST_CACHE, true),
                setScalar(DiagnosticScalarSetting.TUN_STACK, "system"),
                set(HTTP_PROXY, true), set(APP_PROXY, false),
                check("lx.fast_fail", false), check("dns.adaptive_direct_servers", true),
                check("dns.fakeip", false), check("experimental.cache_file.store_dns", true),
                checkScalar(DiagnosticScalarSetting.TUN_STACK, "system"),
                check("tun.platform.http_proxy", true),
                packages("tun.include_package", emptyList()),
                packages("tun.exclude_package", emptyList()),
            )),
        )
    }

    /** Live runs are opt-in and use only the already connected VPN. */
    fun observationScenarios(): List<DiagnosticScenario> = listOf(
        DiagnosticScenario("device-vpn-state", "Android VPN and core state", DiagnosticCategory.NETWORK, listOf(DiagnosticStep.AssertDeviceVpnState)),
        DiagnosticScenario("resource-timed", "New 30-second resource observation", DiagnosticCategory.PERF, listOf(DiagnosticStep.AssertTimedResources)),
        DiagnosticScenario("resource-history", "Recent resource and traffic trends", DiagnosticCategory.PERF, listOf(DiagnosticStep.AssertResourceHistory)),
        DiagnosticScenario("selector-health", "Auto-selector pool health", DiagnosticCategory.SELECTOR, listOf(DiagnosticStep.AssertSelectorHealth)),
        DiagnosticScenario("device-resources", "Background process resource sample", DiagnosticCategory.PERF, listOf(DiagnosticStep.AssertResourceSample)),
    )

    fun liveScenarios(): List<DiagnosticScenario> = listOf(
        DiagnosticScenario("core-restart", "VPN core restart observation", DiagnosticCategory.CORE, listOf(DiagnosticStep.AssertCoreRestart)),
        DiagnosticScenario("selector-transition", "VPN selector member transition", DiagnosticCategory.SELECTOR, listOf(DiagnosticStep.AssertSelectorTransition)),
        DiagnosticScenario("network-recovery", "VPN network transition recovery", DiagnosticCategory.NETWORK, listOf(DiagnosticStep.AssertNetworkRecovery)),
        DiagnosticScenario("vpn-http3", "VPN HTTP/3 and TCP fallback", DiagnosticCategory.QUIC, listOf(DiagnosticStep.AssertVpnHttp3)),
        DiagnosticScenario("vpn-https", "Active VPN HTTPS", DiagnosticCategory.VPN, listOf(DiagnosticStep.AssertVpnHttps)),
        DiagnosticScenario("vpn-dns-transport-udp", "VPN UDP DNS", DiagnosticCategory.DNS, listOf(DiagnosticStep.AssertVpnDnsTransport(DiagnosticDnsTransport.UDP))),
        DiagnosticScenario("vpn-dns-transport-tcp", "VPN TCP DNS", DiagnosticCategory.DNS, listOf(DiagnosticStep.AssertVpnDnsTransport(DiagnosticDnsTransport.TCP))),
        DiagnosticScenario("vpn-dns-transport-dot", "VPN DNS over TLS", DiagnosticCategory.DNS, listOf(DiagnosticStep.AssertVpnDnsTransport(DiagnosticDnsTransport.DOT))),
        DiagnosticScenario("vpn-dns-transport-doh", "VPN DNS over HTTPS", DiagnosticCategory.DNS, listOf(DiagnosticStep.AssertVpnDnsTransport(DiagnosticDnsTransport.DOH))),
        DiagnosticScenario("vpn-dns-aaaa", "VPN DNS AAAA resolution", DiagnosticCategory.DNS, listOf(DiagnosticStep.AssertVpnDnsAaaa)),
        DiagnosticScenario("vpn-dns-a", "VPN DNS A resolution", DiagnosticCategory.DNS, listOf(DiagnosticStep.AssertVpnDnsA)),
        DiagnosticScenario("direct-doq", "Isolated Direct DNS over QUIC", DiagnosticCategory.DNS, listOf(DiagnosticStep.AssertDirectDoq)),
        DiagnosticScenario("direct-https", "Isolated Direct HTTPS", DiagnosticCategory.DIRECT, listOf(DiagnosticStep.AssertDirectHttps)),
        DiagnosticScenario(DiagnosticProfileMatrix.SCENARIO_ID, "Profile comparison matrix", DiagnosticCategory.VPN, listOf(DiagnosticStep.AssertSelectedProfileHttps)),
        DiagnosticScenario("selected-profile-https", "Selected profile HTTPS", DiagnosticCategory.VPN, listOf(DiagnosticStep.AssertSelectedProfileHttps)),
        DiagnosticScenario("current-outbound-https", "Current core outbound HTTPS", DiagnosticCategory.VPN, listOf(DiagnosticStep.AssertCurrentOutboundHttps)),
    )

    /** Native checks are separated from configuration-only suites. */
    fun nativeScenarios(): List<DiagnosticScenario> = listOf(
        DiagnosticScenario("adblock-engine", "AdBlock engine", DiagnosticCategory.CORE, listOf(DiagnosticStep.AssertAdblockEngine)),
        DiagnosticScenario("core-generated", "Native core configuration", DiagnosticCategory.CORE, listOf(
            set(VPN_MODE, true), set(IPV6, true), set(FAST_FAIL, true), DiagnosticStep.AssertCoreConfig,
        )),
        DiagnosticScenario("route-metadata", "Native IP, port and app routing", DiagnosticCategory.ROUTING, listOf(
            set(VPN_MODE, true),
            DiagnosticStep.AddRouteRule("package:example.diagnostics.alpha", DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AddRouteRule("ip:198.51.100.0/24", DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AddRouteRule("ip:2001:db8::/32", DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AddRouteRule("protocol:quic", DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AddRouteRule("port:8443", DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AddRouteRule("network:udp", DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "sample.invalid", packageName = "example.diagnostics.alpha"), DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(ip = "198.51.100.12"), DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(ip = "2001:db8::12"), DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "sample.invalid", network = "udp", protocol = "quic"), DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "sample.invalid", port = 8443), DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "sample.invalid", port = 5353, network = "udp", protocol = "none"), DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "sample.invalid", protocol = "tls"), DiagnosticRouteTarget.PROXY),
        )),
        DiagnosticScenario("quic-policy-route", "Native QUIC policy and explicit route precedence", DiagnosticCategory.QUIC, listOf<DiagnosticStep>(
            set(VPN_MODE, true), set(IPV6, true), set(FAST_FAIL, true),
            DiagnosticStep.SetFixture(DiagnosticConfigFixture.TCP_ONLY),
            DiagnosticStep.AddRouteRule("domain:direct.example.invalid", DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AddRouteRule("domain:proxy.example.invalid", DiagnosticRouteTarget.PROXY),
            DiagnosticStep.AddRouteRule("domain:block.example.invalid", DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "direct.example.invalid", network = "udp", protocol = "quic", port = 443), DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "proxy.example.invalid", network = "udp", protocol = "quic", port = 443), DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "default.example.invalid", network = "udp", protocol = "quic", port = 443), DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "proxy.example.invalid", protocol = "tls", port = 443), DiagnosticRouteTarget.PROXY),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "block.example.invalid", protocol = "tls", port = 443), DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.SetFixture(DiagnosticConfigFixture.UDP_CAPABLE),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "direct.example.invalid", network = "udp", protocol = "quic", port = 443), DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "proxy.example.invalid", network = "udp", protocol = "quic", port = 443), DiagnosticRouteTarget.PROXY),
            DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery(domain = "default.example.invalid", network = "udp", protocol = "quic", port = 443), DiagnosticRouteTarget.PROXY),
        )),
        DiagnosticScenario("route-walk", "Native route precedence", DiagnosticCategory.ROUTING, listOf(
            set(VPN_MODE, true),
            DiagnosticStep.AddRouteRule("domain:direct.example.invalid", DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AddRouteRule("suffix:example.invalid", DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AddRouteRule("suffix:proxy.invalid", DiagnosticRouteTarget.PROXY),
            DiagnosticStep.AssertRoute("direct.example.invalid", DiagnosticRouteTarget.DIRECT),
            DiagnosticStep.AssertRoute("other.example.invalid", DiagnosticRouteTarget.BLOCK),
            DiagnosticStep.AssertRoute("a.proxy.invalid", DiagnosticRouteTarget.PROXY),
            DiagnosticStep.AssertRoute("default.invalid", DiagnosticRouteTarget.PROXY),
        )),
    )
}
