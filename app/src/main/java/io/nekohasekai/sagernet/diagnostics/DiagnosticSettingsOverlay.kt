package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings

/** Pure configuration overlay. Never writes DataStore or changes a running VPN. */
object DiagnosticSettingsOverlay {
    fun apply(s: GeneratorSettings, key: DiagnosticBooleanSetting, value: Boolean): GeneratorSettings = when (key) {
        DiagnosticBooleanSetting.VPN_MODE -> s.copy(vpnMode = value)
        DiagnosticBooleanSetting.HTTP_PROXY -> s.copy(httpProxyEnabled = value)
        DiagnosticBooleanSetting.IPV6 -> s.copy(ipv6Enabled = value)
        DiagnosticBooleanSetting.FAST_FAIL -> s.copy(lxFastFail = value)
        DiagnosticBooleanSetting.FAKE_IP -> s.copy(fakeDns = value)
        DiagnosticBooleanSetting.DNS_ROUTING -> s.copy(enableDnsRouting = value)
        DiagnosticBooleanSetting.DNS_DISABLE_CACHE -> s.copy(dnsDisableCache = value)
        DiagnosticBooleanSetting.DNS_PERSIST_CACHE -> s.copy(dnsPersistCache = value)
        DiagnosticBooleanSetting.DNS_OPTIMISTIC -> s.copy(dnsOptimistic = value)
        DiagnosticBooleanSetting.DNS_GROUP -> s.copy(dnsGroupEnable = value)
        DiagnosticBooleanSetting.DNS_PAIR_FIXTURE -> s.copy(remoteDns = if (value) DiagnosticDnsConfigEvidence.PAIR else DiagnosticDnsConfigEvidence.SINGLE)
        DiagnosticBooleanSetting.DNS_USE_HOSTS -> s.copy(dnsUseHosts = value)
        DiagnosticBooleanSetting.FAKE_IP_DISABLE_IPV6 -> s.copy(fakeIpDisableIpv6 = value)
        DiagnosticBooleanSetting.DNS_REVERSE_MAPPING -> s.copy(dnsReverseMapping = value)
        DiagnosticBooleanSetting.APP_PROXY -> s.copy(perAppEnabled = value)
        DiagnosticBooleanSetting.APP_PROXY_BYPASS -> s.copy(perAppBypass = value)
        DiagnosticBooleanSetting.LAN_BYPASS -> s.copy(bypassLan = value)
        DiagnosticBooleanSetting.TUN_STRICT_ROUTE -> s.copy(tunStrictRoute = value)
        DiagnosticBooleanSetting.DNS_DISABLE_EXPIRE -> s.copy(dnsDisableExpire = value)
    }

    fun read(s: GeneratorSettings, key: DiagnosticBooleanSetting): Boolean = when (key) {
        DiagnosticBooleanSetting.VPN_MODE -> s.vpnMode
        DiagnosticBooleanSetting.HTTP_PROXY -> s.httpProxyEnabled
        DiagnosticBooleanSetting.IPV6 -> s.ipv6Enabled
        DiagnosticBooleanSetting.FAST_FAIL -> s.lxFastFail
        DiagnosticBooleanSetting.FAKE_IP -> s.fakeDns
        DiagnosticBooleanSetting.DNS_ROUTING -> s.enableDnsRouting
        DiagnosticBooleanSetting.DNS_DISABLE_CACHE -> s.dnsDisableCache
        DiagnosticBooleanSetting.DNS_PERSIST_CACHE -> s.dnsPersistCache
        DiagnosticBooleanSetting.DNS_OPTIMISTIC -> s.dnsOptimistic
        DiagnosticBooleanSetting.DNS_GROUP -> s.dnsGroupEnable
        DiagnosticBooleanSetting.DNS_PAIR_FIXTURE -> s.remoteDns == DiagnosticDnsConfigEvidence.PAIR
        DiagnosticBooleanSetting.DNS_USE_HOSTS -> s.dnsUseHosts
        DiagnosticBooleanSetting.FAKE_IP_DISABLE_IPV6 -> s.fakeIpDisableIpv6
        DiagnosticBooleanSetting.DNS_REVERSE_MAPPING -> s.dnsReverseMapping
        DiagnosticBooleanSetting.APP_PROXY -> s.perAppEnabled
        DiagnosticBooleanSetting.APP_PROXY_BYPASS -> s.perAppBypass
        DiagnosticBooleanSetting.LAN_BYPASS -> s.bypassLan
        DiagnosticBooleanSetting.TUN_STRICT_ROUTE -> s.tunStrictRoute
        DiagnosticBooleanSetting.DNS_DISABLE_EXPIRE -> s.dnsDisableExpire
    }
}
