<div align="center">

<img src=".github/images/logo.png" alt="V4War" width="112" />

# V4War for Android

**Android VPN and proxy client powered by sing-box and Xray**

*“Bans exist only for those who have yet to find the courage to defy them.”*

[English](README.md) · [Türkçe](README.tr.md)

<p>
  <a href="https://github.com/theyusa/V4War/releases/latest"><img alt="Download APK" src="https://img.shields.io/badge/Download%20APK-197447?style=for-the-badge&amp;logo=android&amp;logoColor=white" /></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22tr.theyusa.v4war%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ftheyusa%2FV4War%22%2C%22author%22%3A%22theyusa%22%2C%22name%22%3A%22V4War%22%7D"><img alt="Add to Obtainium" src="https://img.shields.io/badge/Add%20to%20Obtainium-6438B5?style=for-the-badge&amp;logo=github&amp;logoColor=white" /></a>
  <a href="https://t.me/v4war"><img alt="Telegram" src="https://img.shields.io/badge/Telegram-168AC2?style=for-the-badge&amp;logo=telegram&amp;logoColor=white" /></a>
</p>

[Documentation](https://v4war.theyusa.tr/) · [Plugins](https://github.com/theyusa/v4war-plugins/releases) · [Changelog](CHANGELOG.md)

<p>
  <a href="https://github.com/theyusa/V4War/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/theyusa/V4War/ci.yml?branch=main&style=flat-square&logo=githubactions&logoColor=white&label=CI"></a>
  <a href="https://github.com/theyusa/V4War/releases"><img alt="Latest Release" src="https://img.shields.io/github/v/release/theyusa/V4War?style=flat-square&logo=github&color=2088FF"></a>
  <a href="https://github.com/theyusa/V4War/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/theyusa/V4War/total?style=flat-square&logo=android&logoColor=white&color=3DDC84"></a>
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/License-GPL--3.0-blue?logo=gnu&logoColor=white&style=flat-square"></a>
</p>

</div>

Import a profile or subscription, choose which apps use the VPN, and compare connection latency. You can also share your connection over a hotspot and check your exit IP and DNS from the same app.

## Get started

1. On **Android 7.0 or later**, [download and install the latest stable APK](https://github.com/theyusa/V4War/releases/latest). Choose `arm64-v8a` for most recent phones or `universal` if you’re unsure.
2. Open **Profiles** and tap **+** to scan a QR code, paste a link or import a file.
3. Select a profile, connect from the home screen and approve Android’s VPN request. Check **Tools → Network → IP Lookup** to see your exit IP.

**Telegram** · [@v4war](https://t.me/v4war)

<table>
    <tr>
      <th width="25%" align="center">Bento Home Dashboard</th>
      <th width="25%" align="center">Profiles &amp; core badges</th>
      <th width="25%" align="center">Protocol Plugins (7 Engines)</th>
      <th width="25%" align="center">AdBlock &amp; DNS Guard</th>
    </tr>
    <tr>
      <td width="25%" align="center"><img src=".github/assets/home-screen.png" alt="V4War Home Dashboard" width="200" /></td>
      <td width="25%" align="center"><img src=".github/assets/profiles-list.png" alt="V4War Profiles List" width="200" /></td>
      <td width="25%" align="center"><img src=".github/assets/protocol-plugins.png" alt="V4War Protocol Plugins" width="200" /></td>
      <td width="25%" align="center"><img src=".github/assets/adblock-overview.png" alt="V4War AdBlock &amp; DNS Guard" width="200" /></td>
    </tr>
</table>

**3.1.2 · Pure AMOLED** · Captured on an offline emulator with sample profiles. To see the same badges, open **Profiles → ⋮ → Show** and enable **Security status** and **Core engine**. [Release history](https://v4war.theyusa.tr/changelog)

<details>
<summary>Subscription overrides · Live background</summary>

<table>
  <tr><th>Subscription overrides</th><th>Live background</th></tr>
  <tr>
    <td><a href="https://v4war.theyusa.tr/docs/subscription-overrides"><img src=".github/assets/subscription-overrides.png" alt="Subscription overrides" width="250" /></a></td>
    <td><a href="https://v4war.theyusa.tr/docs/appearance-theme-studio"><img src=".github/assets/live-background.png" alt="Live background" width="250" /></a></td>
  </tr>
</table>
</details>

---

## 📑 Contents

- [Architecture & Dual-Core Engine](#-architecture--dual-core-engine)
- [Supported Protocols & Smart Routing](#-supported-protocols--smart-routing)
- [External Protocol Plugins Ecosystem](#-external-protocol-plugins-ecosystem)
- [18-in-1 Network Toolbox & Diagnostics](#-18-in-1-network-toolbox--diagnostics)
- [Hotspot & Proxy Share Suite](#-hotspot--proxy-share-suite)
- [Material 3 Expressive UI, Theme Studio & Tools](#-material-3-expressive-ui-theme-studio--tools)
- [Build variants and tests](#-build-variants-and-tests)
- [Core updates](#core-updates)
- [Credits, FAQ & License](#-credits)

---

## ⚙️ Architecture & Dual-Core Engine

V4War compiles against **`V4WarCore.aar`**, combining **sing-box 1.15 (`sing-box-lx`)** and **Xray-core** inside a single core runtime with synchronized schema validation (`sing-box.json`), **16 KiB page-size alignment**, and automatic Go heap memory return after instance close or idle:

- **Unified Dual-Core Routing:** Runs `sing-box` for modern TUN/inbound routing alongside on-demand **Xray-core** execution for `XHTTP` (`splithttp`), `mKCP`, `FinalMask`, `VLESS REALITY`, and custom Xray configs — plus **after-VPN `.srs` rule-set downloads** and automatic **`geoip.dat` / `geosite.dat`** fetching.
- **Anti-Censorship & `lx` Tuning:**
  - Built-in **TLS Record Fragmentation** and custom dialer-level **TLS tricks** (mixed-case SNI / ClientHello fragmentation).
  - Advanced **`lx` engine extensions**: `idle_suspend`, `command`, `chain`, sniff guards, and fine-grained transport parameters.
  - **Cloudflare WARP & WARP MASQUE:** Built-in identity registration and egress chaining over **WireGuard**, **AmneziaWG**, or **MASQUE** (`HTTP/3` / `HTTP/2`).
- **Root Inbounds (`TProxy` / `Redirect`):** Dedicated transparent root proxy inbound options alongside standard `Android VpnService` TUN and Proxy-only mode.
- **Intelligent Group-Based Import:** Every profile addition — whether a native share link (`vless://`, `masque://`, `tailscale://`) or an external plugin link (`dnstt://`, `juicity://`, `tor://`) — prompts cleanly with **ImportGroupPicker** so you can place configs into the Default group, Current group, or a **newly created group**.

---

## 🔌 Supported Protocols & Smart Routing

### Native Core Protocols (Zero Extra APK Required)

| Category | Protocols | Key Capabilities |
|---|---|---|
| **Modern Proxies** | `VLESS`, `VMess`, `Trojan`, `Shadowsocks`, `AnyTLS`, `Snell (v4 / v6)` | XTLS Vision, Xray `XHTTP` (`splithttp`), `mKCP`, `FinalMask`, `REALITY`, uTLS, ECH, Clash/sing-box import |
| **QUIC & Next-Gen** | `Hysteria 1/2`, `TUIC`, `MASQUE`, `TrustTunnel` | Congestion control, UDP relay modes, port hopping, Cloudflare **WARP MASQUE** identity generator |
| **Mesh & VPN Tunnels** | `WireGuard`, `AmneziaWG`, `Tailscale / Headscale`, `OpenVPN`, `OpenConnect`, `SSH` | Native Tailscale endpoint (`auth_key`, `control_url` for Headscale, exit nodes, subnet routes, Taildrop toggle), `.ovpn` importer, custom WireGuard reserved/MTU |
| **Base & Helpers** | `SOCKS4/4a/5`, `HTTP(S)`, `ShadowTLS`, `Direct`, `Custom JSON` | Schema-validated built-in JSON editor (`sing-box.json`) |

### Orchestration: Auto Selector & Proxy Chain

- **Auto Selector (`AutoSelectorPlanner`):** Multi-group active probing (`URL test`), jitter/latency/tier priority strategies, **soft-pin failover & automatic failback**, **one-tap lowest-latency selection**, passive per-site real-traffic memory, automatic filtering of uninstalled external plugins, and built-in exclusion of high-latency anonymity profiles (`Tor`) or local plugins behind a group front proxy.
- **Proxy Chain (`ChainBuilder`):** Multi-hop chaining across native protocols, `AutoSelector`, and **external protocol plugins** (`PluginOutbound`), enforcing entry-hop placement for local SOCKS5 plugins with step-by-step **Test Hops** diagnostics.

**Supported Import Formats:** Standard share links, `sing-box` JSON, `v2rayN`, `Shadowsocks` SIP002/008, Clash YAML outbounds, `.ovpn` profiles, and deep links.

---

## 🧩 External Protocol Plugins Ecosystem

To keep the main APK lean, specialized and heavy third-party protocol engines are distributed as modular APKs in **[`theyusa/v4war-plugins`](https://github.com/theyusa/v4war-plugins)**:

| Plugin | Package ID | Category | URI Schemes | Real Native Engine (`arm64-v8a`, `armeabi-v7a`, `x86_64`) |
|---|---|---|---|---|
| **DNSTT** | `tr.theyusa.v4war.plugin.dnstt` | DNS Tunnel | `dnst://`, `dnstt://` | `dnstt-client` (Go DoH / DoT / UDP DNS tunnel) |
| **Juicity** | `tr.theyusa.v4war.plugin.juicity` | QUIC | `juicity://` | `juicity/juicity` `v0.5.0` |
| **Mieru** | `tr.theyusa.v4war.plugin.mieru` | TCP / UDP | `mieru://`, `mierus://` | `enfein/mieru/v3` `v3.41.0` |
| **NaiveProxy** | `tr.theyusa.v4war.plugin.naive` | HTTP/2 · HTTP/3 | `naive://`, `naive+https://`, `naive+quic://` | `klzgrad/naiveproxy` `v154.0.8037.49-5` |
| **MasterDNS** | `tr.theyusa.v4war.plugin.masterdns` | DNS Tunnel | `masterdns://`, `stormdns://` | `masterking32/MasterDnsVPN` `v2026.11.18` |
| **SlipNet** | `tr.theyusa.v4war.plugin.slipnet` | DNS Tunnel | `slipnet://`, `slipnet-enc://`, `slipnet-bundle-enc://` | `slipstream-rust` `v0.1.1` |
| **Tor** | `tr.theyusa.v4war.plugin.tor` | Anonymity Network | `tor://` | GuardianProject `tor-android` `0.4.9.18.1` (`Tor 0.4.9.18`) |

### Key Plugin Capabilities

- **On-Demand Process Guard (`PluginProcessGuard`):** Automatically starts the plugin engine on demand when connecting, URL-testing, speed-testing, or running chain hop probes — with reference-counted shutdown and collision-free loopback ports (`127.0.0.1:<port>`).
- **In-App Downloader, SHA-256 Verification & Permanent Key OTA (`oss` flavor):**
  - Tap **Get Plugin** or **Update** inside **Settings → Protocol Plugins** (or inside a plugin's Settings screen).
  - Downloads APKs directly with live progress, verifies **byte size, SHA-256 digest from `plugins-manifest.json`, and package ID**, and installs **silently via Shizuku** or Android's **System PackageInstaller**.
  - All plugins share a **permanent release signing key**, enabling seamless in-place updates without losing settings.
  - On the **F-Droid flavor** (`BuildConfig.IN_APP_UPDATER = false`), actions cleanly open GitHub Releases in the browser.
- **Full-Screen M3 Expressive Defaults & Per-Profile Overrides:** Configure engine parameters (transport, resolvers, uTLS, MTU, congestion control, multiplexing, concurrency, Tor pluggable transports/bridges, startup timeout) globally in **Protocol Plugins → Settings** or override them per profile inside **Profile Config**.
- **Missing-Plugin Deep Link Flow:** Importing an unsupported plugin URI automatically opens **Protocol Plugins**, switches to `All`, and scrolls directly to highlight the required plugin card.

<details>
<summary>📸 Preview: External Protocol Plugins &amp; Profiles Screen</summary>

<table>
  <tr>
    <th width="50%" align="center">Protocol Plugins Hub</th>
    <th width="50%" align="center">Profiles &amp; Service Badges</th>
  </tr>
  <tr>
    <td width="50%" align="center"><img src=".github/assets/protocol-plugins.png" alt="V4War Protocol Plugins Hub" width="240" /></td>
    <td width="50%" align="center"><img src=".github/assets/profiles-list.png" alt="V4War Profiles Screen" width="240" /></td>
  </tr>
</table>

</details>

---

## 🧰 18-in-1 Network Toolbox & Diagnostics

Accessible from **Tools → Network**, V4War organizes **18 built-in tools** across four expressive categories:

### Sharing & Monitoring
| Tool | Capabilities |
|---|---|
| **Hotspot & Proxy Share** | Unified control center for Auto / Shizuku TUN / Root `iptables` / LAN Proxy sharing over Wi-Fi Hotspot, USB RNDIS, and Ethernet, plus client list & live diagnostic logs |
| **Traffic Usage** | Live proxy vs direct upload/download speed, session vs per-app UID vs device totals, visual usage bars, and per-profile / per-group history |

### Diagnostics & Testing
| Tool | Capabilities |
|---|---|
| **DNS Leak Test** | Compares client public egress vs DNS resolver egress, validates Fake-IP / Strict Route isolation, and inspects Android System Private DNS (DoT) |
| **STUN NAT Behaviour** | Pure Kotlin **RFC 5389 / 5780** NAT classifier (Open, Full-Cone, Restricted-Cone, Port-Restricted-Cone, Symmetric), RTT/jitter/loss metrics, custom STUN presets, and **physical network VPN bypass** |
| **Local Ping** | Measure `TCP`, `UDP`, and `ICMP` latency with a live RTT timeline chart, min/avg/max, jitter, packet loss, and direct physical interface toggle |
| **Connectivity Test** | One-tap availability & region probe across **AI** (ChatGPT, Claude, Gemini, Grok, Perplexity, OpenRouter), **Streaming** (Netflix, YouTube, Disney+, Spotify, Twitch, TikTok), **Social** (Telegram, Discord, X, Reddit), and **Developer** (GitHub, Cloudflare, Google, Wikipedia, Docker, npm) |
| **Traceroute** | Multi-hop ICMP/UDP path trace showing intermediate hops, RTT per hop, and ASN/geolocation details |
| **iPerf3** | Built-in `iperf3` TCP/UDP bandwidth and jitter client for measuring tunnel and physical link throughput |
| **DNS Benchmark** | Benchmarks response times across multiple DoH, DoT, DoQ, and UDP resolvers concurrently with ranked charts |
| **SNI Zero-Rating Scanner** | Tests candidate SNI/hostnames over TLS/HTTPS to detect zero-rated, whitelisted, or CDN-fronted endpoints on restrictive mobile networks |
| **Port Scanner** | Fast concurrent TCP port scanner with service presets and customizable port ranges |
| **DNS Tunnel Resolver Scanner** | Compare DNS resolver compatibility for DNSTT, SlipNet and MasterDNS |
| **WARP Endpoint Finder** | Compare endpoint latency and select a result in a compatible profile editor |

### Lookup
| Tool | Capabilities |
|---|---|
| **IP Lookup** | Side-by-side **Proxy Exit vs Direct Physical Exit** check plus ASN, ISP, organization, country, timezone, and anycast/IP class analysis |
| **DNS Lookup** | Query `A`, `AAAA`, `CNAME`, `HTTPS`, `TXT`, `MX`, `NS`, and `PTR` records via Core, System DNS, or Custom resolvers (`UDP`, `DoH`, `DoT`) |

### Network & System
| Tool | Capabilities |
|---|---|
| **Cellular Network** | Direct shortcut to Android Radio Info diagnostics (`*#*#4636#*#*` / Telephony testing) and preferred network mode controls (LTE / 5G NR pinning) |
| **Network Interfaces** | Live inspection of active networks, System DNS, IPv4/IPv6 addresses, netmasks, MTU, MAC, interface flags, kernel routes, and tether interfaces |
| **GPS Locator** | Real-time GNSS/network coordinate readout, accuracy/altitude/bearing metrics, and location inspection utility |

<details>
<summary>📸 Preview: 18-in-1 Network Tools &amp; Backup Suite</summary>

<table>
  <tr>
    <th width="33%" align="center">Network Tools (1/2)</th>
    <th width="33%" align="center">Network Tools (2/2)</th>
    <th width="33%" align="center">Local Backup &amp; WebDAV</th>
  </tr>
  <tr>
    <td width="33%" align="center"><img src=".github/assets/tools-network.png" alt="V4War Network Tools Top" width="220" /></td>
    <td width="33%" align="center"><img src=".github/assets/tools-network-more.png" alt="V4War Network Tools Bottom" width="220" /></td>
    <td width="33%" align="center"><img src=".github/assets/backup-webdav.png" alt="V4War Backup and WebDAV" width="220" /></td>
  </tr>
</table>

</details>

---

## 🚀 Hotspot & Proxy Share Suite

Share your active VPN tunnel with phones, PCs, and consoles over **Wi-Fi Hotspot**, **USB RNDIS Tethering**, or **Bluetooth PAN** — with or without root:

| Mode | Privilege | How It Works | Key Highlights |
|---|---|---|---|
| **Auto** | Adaptive | Automatically selects `Root → Shizuku → LAN Proxy` | Graceful fallback when Root or Shizuku is unavailable |
| **Shizuku** | Rootless (UID 2000) | AOSP `TestNetworkManager` + `TetheringManager` + `hev-socks5-tunnel` | True transparent TUN tethering without root, dual-stack TUN, upstream drift watchdog, ADB `127.0.0.1:5555` auto-revival, binder-death recovery |
| **Root** | `libsu` (Superuser) | Custom `iptables` chains + `RootTetherHelper` auto-tether | Idempotent rule deduplication, IPv6 leak prevention, configurable fail-closed policy (`Block Traffic` or `Stop Hotspot`) on VPN drop |
| **LAN Proxy** | Unprivileged | Local `SOCKS5` / `HTTP` / `Mixed` inbound socket binding | Zero-config pairing with [theyusa/Throne](https://github.com/theyusa/Throne) desktop, optional credentials, UDP-over-TCP (UoT), one-tap `socks5://` share link |

- 🎛️ **Quick Settings Tile:** `HotspotShareTileService` toggles sharing right from the notification shade with active channel & mode readout.
- 💻 **Zero-Config Desktop Pairing:** Connect your PC running [theyusa/Throne](https://github.com/theyusa/Throne) to your phone's hotspot and enable `Settings → Basic Settings → Hotspot Gateway`.

<details>
<summary>📸 Preview: LAN Sharing & Hotspot Gateway Screen</summary>

<table>
  <tr>
    <th width="50%" align="center">Hotspot Gateway</th>
    <th width="50%" align="center">Local Proxy (HTTP / SOCKS5)</th>
  </tr>
  <tr>
    <td width="50%" align="center"><img src=".github/assets/hotspot-share.png" alt="V4War LAN Sharing & Hotspot Gateway Interface" width="250" /></td>
    <td width="50%" align="center"><img src=".github/assets/hotspot-local-proxy.png" alt="V4War Local Network Proxy (HTTP / SOCKS5)" width="250" /></td>
  </tr>
</table>

</details>

---

## 🎨 Material 3 Expressive UI, Theme Studio & Tools

- **Theme Studio (`Settings → Appearance`):** Live interactive miniature preview card with 5 surface modes — **Pure AMOLED**, **AMOLED**, **Dark**, **Light**, and **System**, 3-tone seed harmonization, Android 12+ **Monet** dynamic colors, and optional live background.
- **Home screen** — Use **Edit home screen** to choose which cards appear alongside the live speed graph.
- **Automated Diagnostics & Optimized Logs:** Categorized diagnostic suite with 3 quick presets (`Quick`, `Full Suite`, `Multi-Profile`), automatic core-restart and Smart Connect switch verification, and privacy-redacted JSON reports. Log viewer defaults to **Warn/Error** with optional DNS query logging and a dedicated **Hotspot** tab.
- **Smart Updates (`oss`):** Self-updating via `v4war-update.json` with SHA-256 checksum & APK signer certificate pinning, release notes viewer, and **Shizuku silent background installation** (`UpdateUserService`).
- **Backup, WebDAV & Security:** Encrypted or desktop-compatible `.v4wbackup` / legacy `.thrbackup` archives, WebDAV cloud sync, automatic credential sanitization (`HotspotBackupSanitizer`), AdBlock rule-sets, Home-screen Widgets, Android TV D-pad navigation, and a local loopback **Debug HTTP API** (`/state`, `/logs`, `/crashes`, `/export`) on debug builds.

<details>
<summary>📸 Preview: Theme Studio, AdBlock &amp; DNS Guard, and Multi-Core Logs</summary>

<table>
  <tr>
    <th width="25%" align="center">Theme Studio</th>
    <th width="25%" align="center">AdBlock Overview</th>
    <th width="25%" align="center">103 Filter Lists</th>
    <th width="25%" align="center">Multi-Core Logs</th>
  </tr>
  <tr>
    <td width="25%" align="center"><img src=".github/assets/appearance-theme-studio.png" alt="V4War Theme Studio Appearance Settings" width="200" /></td>
    <td width="25%" align="center"><img src=".github/assets/adblock-overview.png" alt="V4War AdBlock Overview" width="200" /></td>
    <td width="25%" align="center"><img src=".github/assets/adblock-filters.png" alt="V4War AdBlock 103 Filter Lists" width="200" /></td>
    <td width="25%" align="center"><img src=".github/assets/logs-viewer.png" alt="V4War Multi-Core Log Viewer" width="200" /></td>
  </tr>
</table>

</details>

---

## 📦 Build variants and tests

### Product Flavors & ABIs

V4War builds two product flavors targeting `arm64-v8a`, `armeabi-v7a`, and `x86_64` (plus Universal APK):

| Flavor | `IN_APP_UPDATER` | Behavior |
|---|---|---|
| **`oss`** | `true` | Built-in GitHub updater + in-app plugin APK downloader with SHA-256 verification and Shizuku / PackageInstaller install |
| **`fdroid`** | `false` | Opens the browser for app updates and plugin downloads |

Download pre-built APKs from [**V4War GitHub Releases**](https://github.com/theyusa/V4War/releases) and optional protocol plugins from [**V4War Plugins Releases**](https://github.com/theyusa/v4war-plugins/releases).

### Build & Test from Source

Requires **JDK 21** (or 17) and **Android SDK 35** (`buildToolsVersion = "35.0.1"`, `minSdk = 24`).
Before building locally, place the matching `V4WarCore.aar` (matching `V4WAR_CORE_REF` in [`nb4a.properties`](nb4a.properties)) in `app/libs/V4WarCore.aar` and schema in `app/src/main/assets/schema/sing-box.json`:

```bash
# Sync core assets via GitHub CLI (example)
CORE_REF=$(grep '^V4WAR_CORE_REF=' nb4a.properties | cut -d= -f2)
gh release download "aar-$CORE_REF" -R theyusa/v4war-core -p V4WarCore.aar -D app/libs --clobber
gh release download "aar-$CORE_REF" -R theyusa/v4war-core -p sing-box.json -D app/src/main/assets/schema --clobber

# Compile both OSS & F-Droid flavors
./gradlew :app:compileOssDebugKotlin :app:compileFdroidDebugKotlin

# Run full JVM unit test suite
./gradlew :app:testOssDebugUnitTest

# Build debug / release APKs
./gradlew :app:assembleOssDebug
./gradlew :app:assembleFdroidDebug
```

> CI automatically fetches `V4WarCore.aar`, `routeprofiles`, and `sing-box-dashboard` via `.github/actions/`. See [CONTRIBUTING.md](CONTRIBUTING.md) for full details.

---

## Core updates

The [core sync workflow](.github/workflows/sync-core.yml) checks [v4war-core](https://github.com/theyusa/v4war-core) daily at 05:00 UTC. It runs the OSS unit tests and builds the debug APK before pushing a new core revision to `main`.

---

## 🙏 Credits

Built upon the work of the open-source community:

- **Upstream:** [throneproj/ThroneForAndroid](https://github.com/throneproj/ThroneForAndroid)
- **Cores:** [theyusa/v4war-core](https://github.com/theyusa/v4war-core), [theyusa/v4war-sing-box](https://github.com/theyusa/v4war-sing-box) (based on [Leadaxe/sing-box-lx](https://github.com/Leadaxe/sing-box-lx)) & [theyusa/v4war-xray-core](https://github.com/theyusa/v4war-xray-core)
- **External Protocol Plugins:** [theyusa/v4war-plugins](https://github.com/theyusa/v4war-plugins) (`Tor`, `DNSTT`, `Juicity`, `Mieru`, `NaiveProxy`, `MasterDnsVPN`, `slipstream-rust`)
- **Rootless TUN Engine:** [heiher/hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel)
- **Privilege & Shell Frameworks:** [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) & [topjohnwu/libsu](https://github.com/topjohnwu/libsu)
- **GUI Roots:** [MatsuriDayo/NekoBoxForAndroid](https://github.com/MatsuriDayo/NekoBoxForAndroid), [SagerNet/SagerNet](https://github.com/SagerNet/SagerNet) & [shadowsocks/shadowsocks-android](https://github.com/shadowsocks/shadowsocks-android)
- **Network Tools Inspiration:** [eleutherifer/NekoBoxPlus](https://github.com/eleutherifer/NekoBoxPlus) & [ccding/go-stun](https://github.com/ccding/go-stun)
- **Desktop Companion:** [theyusa/Throne](https://github.com/theyusa/Throne) & [throneproj/Throne](https://github.com/throneproj/Throne)

---

## ❓ FAQ

**How do I share my VPN without Root?** <br/>
Open **Tools → Network → Hotspot & Proxy Share**. Choose **Shizuku** mode for system-wide transparent TUN tethering (works over Wi-Fi Hotspot, USB, and Bluetooth without configuring proxy settings on client devices), or **LAN Proxy** mode to share a `SOCKS5`/`HTTP` proxy link.

**How do I install Tor, DNSTT, Juicity, Mieru, NaiveProxy, MasterDNS, or SlipNet?** <br/>
Open **Settings → Protocol Plugins** and tap **Get Plugin** (on the `oss` build, V4War downloads, verifies SHA-256, and installs the plugin directly; on `fdroid`, it opens the GitHub Release page). Once installed, the protocol appears automatically in the manual `+` profile menu and URI/subscription imports.

**How do I share my VPN with my PC without typing an IP or Port?** <br/>
Install [theyusa/Throne](https://github.com/theyusa/Throne) on Windows or Linux, connect to your phone's hotspot, and turn on **Settings → Basic Settings → Hotspot Gateway**. Your PC connects automatically.

**Where do I report bugs or security issues?** <br/>
Use our [GitHub Issue Templates](https://github.com/theyusa/V4War/issues/new/choose) for bugs/features, and review [SECURITY.md](SECURITY.md) for responsible vulnerability reporting.

---

## 📜 License

Distributed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for full terms.
