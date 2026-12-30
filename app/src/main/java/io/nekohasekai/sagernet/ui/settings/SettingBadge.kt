package io.nekohasekai.sagernet.ui.settings

// Only scalar editor values belong in badges. Keep addresses, credentials, custom text,
// lists of hosts and configurations in their original summary views.
internal val scalarSettingKeys = setOf(
    "vpn_mtu", "inbound_socks_port", "tproxy_inbound_port", "redirect_inbound_port",
    "core_dns_in_port", "coreApiDashboardPort", "coreClashApiPort", "debug_api_port",
    "ntp_server_port", "ntp_interval", "lx_wg_idle_suspend", "lx_wg_idle_teardown",
    "lx_masque_idle_timeout", "lx_trusttunnel_idle_timeout",
    "dns_group_win_ttl", "dns_group_error_ttl", "dns_cache_capacity",
    "dns_optimistic_timeout", "dns_query_timeout", "dns_mdns_interface", "rootInterfaceName",
    "speed_test_timeout_ms", "routeAutoUpdateInterval", "subAutoUpdateInterval",
    "mux_concurrency", "mux_max_connections", "mux_min_streams", "mux_brutal_up_mbps",
    "mux_brutal_down_mbps", "xray_mux_concurrency", "xray_mux_max_connections",
    "xray_mux_xudp_concurrency", "fragment_size", "fragment_sleep", "h2_idle_timeout",
    "h2_keep_alive_period", "h2_stream_receive_window", "h2_connection_receive_window",
    "h2_max_concurrent_streams", "quic_initial_packet_size", "warp_api_tls_fragment_fallback_delay",
)

internal data class SettingBadge(val label: String, val detail: String = "") {
    companion object {
        /** Only split explanatory subtitles, never names like "Português (Brasil)". */
        fun choice(key: String?, text: String): SettingBadge {
            if (key == "vpn_tun_stack" || key == "dns_group_mode" || key == "warp_mode" ||
                key == "warp_masque_http_mode" || key == "fragment_implementation"
            ) {
                val start = text.indexOf(" (")
                if (start > 0 && text.endsWith(')')) {
                    return SettingBadge(text.substring(0, start), text.substring(start + 2, text.lastIndex))
                }
            }
            return SettingBadge(text)
        }

        fun status(label: String, summary: String): SettingBadge {
            val detail = summary.removePrefix(label).trimStart(':', '.', ' ', '：')
            return SettingBadge(label, detail.replaceFirstChar { it.uppercaseChar() })
        }

        fun count(text: String) = SettingBadge(text.substringBefore(" · "), text.substringAfter(" · ", ""))
    }
}
