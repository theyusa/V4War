package io.nekohasekai.sagernet.ui.profile

import android.content.Context
import android.content.Intent
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.outbound.OutboundFactory

/** The editor activity of a desktop profile type string ("custom" and unknown types open the raw JSON editor). */
fun settingsActivityFor(type: String): Class<out ProfileSettingsActivity<*>> =
    when (OutboundFactory.canonicalType(type)) {
        "socks" -> SocksSettingsActivity::class.java
        "shadowsocks" -> ShadowsocksSettingsActivity::class.java
        "vmess" -> VMessSettingsActivity::class.java
        "vless" -> VlessSettingsActivity::class.java
        "trojan" -> TrojanSettingsActivity::class.java
        "hysteria" -> HysteriaSettingsActivity::class.java
        "hysteria2" -> Hysteria2SettingsActivity::class.java
        "tuic" -> TuicSettingsActivity::class.java
        "anytls" -> AnyTlsSettingsActivity::class.java
        "http" -> HttpSettingsActivity::class.java
        "ssh" -> SshSettingsActivity::class.java
        "shadowtls" -> ShadowTlsSettingsActivity::class.java
        "wireguard" -> WireGuardSettingsActivity::class.java
        "tailscale" -> TailscaleSettingsActivity::class.java
        "ikev2" -> IkeV2SettingsActivity::class.java
        "snell" -> SnellSettingsActivity::class.java
        "masque" -> MasqueSettingsActivity::class.java
        "masque-client" -> MasqueClientSettingsActivity::class.java
        "trusttunnel" -> TrustTunnelSettingsActivity::class.java
        "openvpn" -> OpenVpnSettingsActivity::class.java
        "openconnect" -> OpenConnectSettingsActivity::class.java
        "plugin" -> PluginSettingsActivity::class.java
        "direct" -> DirectSettingsActivity::class.java
        "chain" -> ChainSettingsActivity::class.java
        "autoselector" -> AutoSelectorSettingsActivity::class.java
        "byedpi" -> ByeDpiSettingsActivity::class.java
        else -> CustomSettingsActivity::class.java
    }

fun ProxyEntity.profileSettingsIntent(ctx: Context, isSubscription: Boolean): Intent =
    Intent(ctx, settingsActivityFor(type)).apply {
        putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, id)
        putExtra(ProfileSettingsActivity.EXTRA_IS_SUBSCRIPTION, isSubscription)
    }
