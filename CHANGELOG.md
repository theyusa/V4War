#### 3.1.5

* Bump release version to `3.1.5` (`VERSION_CODE=142`).
* **Multi DNS Grouping & Standby Stability:** Enable `dns_group_enable` by default and extend `type: "group"` support to `direct_dns` (2+ servers) so locked/standby devices no longer trigger duplicate parallel DNS race timeouts.
* **Home Widget Reset & Latency Probe:** Add a **Reset Connections** action button next to **Switch** on the large status widget (`widget_status_large`) and automatically trigger a background URL test after connecting to a non-Smart-Connect profile while a widget is placed so latency populates immediately instead of staying `—`.
* **Smart Connection Exhausted-Pool Recovery:** Reset stalled upstream sockets (`resetNetworkManually()`) before rechecking in place when all Smart Connect candidates are already in the running pool.
* **Root & Per-App UID Hardening:** Add `PackageManager` fallback lookup, explicit empty Per-App include protection, and defense-in-depth self-UID exclusion in `RootTunOptions` (with multi-user unit tests), and force the `gvisor` TUN stack when Per-App routing excludes V4War (`a5fc64af`). Verified Root TUN and TProxy lifecycle (IPv4/IPv6 capture, kill-switch hold, clean rule teardown) on a rooted Android 14 emulator.
* **UI Refresh Across Network Tools (20 Locales):** Redesign **Network Interfaces** (card layout with flicker-free pulsing skeleton loader), **MTU Optimizer** (interactive ruler view with Cloudflare/Google/Quad9 logos and hardened probing), **Tools** (6 morphing categories, Backup integration, and collapsible top-right search bar), and **SNI Checker** (refined chain cards with colored steps, cleaner layout without timing bars, and hidden empty initial cards), translated across all 20 locales.
* **AdBlock Engine, SRS & Diagnostics:** Redesign the AdBlock UI, optimize filter compilation with **SRS** ad-blocking support, keep rule compilation off VPN process startup and propagate load errors (`b245c981`), separate filter exceptions (`@@||`) and reject invalid updates (`756f3fe5`), fix `$badfilter` parsing with isolated automated diagnostics (`c1f306c7`), add resilient filter generations and DNS rule quality (`f2dc8213`), add routing rule policies and diagnostics (`22e3bd34`), add optional **CNAME uncloaking** (`f486b48a`), expose temporary exceptions and contextual logs (`cef3eb15`), and harden AdBlock logging (`5882883d`).
* **Diagnostics, Overflow Menus & Localization:** Polish diagnostics progress/preflight, overflow menus, and subscription dialogs (`34ccfe6a`); complete missing AdBlock and main UI translations in 18 locales (`5ea0b2c8`); and align Android with the verified core interface (`5098e2f`) along with VPN, statistics, and subscription stability fixes (`acedc109`).
* **CI Verification:** Allow cold CI verification of the pinned core and both Android flavors (`oss` and `fdroid`) (`44c6ca75`).

#### 3.1.4

* Bump release version to `3.1.4` (`VERSION_CODE=141`).
* **Automatic MTU Optimization & Live PMTU Tool:** Add an optional **Automatic MTU optimization** switch under **Settings → VPN / TUN** (`AutoMtuResolver`) plus a dedicated **MTU Optimizer** tool (`Tools → Network → MTU Optimizer`, also linked directly from VPN settings) that measures the real network Path MTU via Don't Fragment binary-search probing and offers one-tap application of **Recommended (protocol-aware)**, **Full Path MTU**, or **Jumbo 9000**.
* **TLS `skip-cert-verify` Across All Protocols:** Parse `skip-cert-verify`, `skip_cert_verify`, `allow-insecure`, and `insecure` aliases consistently across VMess (v2rayN), sing-box TLS, Xray TLS, and MASQUE imports, fixing `x509` IP certificate verification errors on public subscriptions.
* **Hardened In-Memory `.zip` Subscriptions & Smart Naming:** Add `ZipConfigExtractor` to safely unpack `.zip` subscription feeds (e.g., Hiddify Manager `/wireguard/` & `/openvpn/` bundles) and local `.zip` archives entirely in memory with zip-bomb, path-traversal, nested-archive, executable, and binary-payload protection; infer clean subscription group names from `#fragment` (`#theyusa`), GitHub repo names (`openproxylist`), `Profile-Title`, and `Content-Disposition` headers instead of raw IPs or `raw.githubusercontent.com`.
* **Redesigned Import & Subscription Report Dialogs:** Upgrade `URL detected` with a clean URL preview card and Material 3 Expressive icon action cards showing the detected group name, and redesign `SubscriptionReportDialog` with colored summary count pills (`+N`, `~N`, `−N`, `⚠`, `✕`), warning/error callout cards, and collapsible diff sections.
* **Faster URL Tests & Stalls Panel:** Raise default `test_concurrent` from `4` to `10` and remove the redundant timeout retry pass in `UrlTestRunner`; add a dedicated **Stalls** column, progress bar segment, and histogram bar so stalled servers are tracked separately from failures and excluded from "Remove unavailable".
* **Profile List, Toolbar & Card Polish:** Synchronize Profile list display toggles 1:1 between **Settings → Appearance → Profile list** and **Profiles → Menu → Show**; fix the clipped `+` pill button and `PillToolbar` layout loop; eliminate the empty gap when addresses are hidden and keep traffic/speed indicators neatly aligned across multi-badge cards.
* **Route Settings & Active Rule Matches:** Rename the Route Settings tile and screen title to **Route settings**, fix `SettingsFragment` toolbar title synchronization, and switch **Active Rule Matches** (`RouteInspector`) to `SingBoxApiClient` gRPC-web with clear guidance for ByeDPI and disabled API states.
* **Clean Log Export & Manual Sync Hygiene:** Deduplicate exported logs in `LogExport` by exporting `core.log` once instead of duplicating `sing-box.log`/`xray.log`/`app.log`, and switch `sync-core.yml` to manual-only dispatch without automatic Pre-release publishing.

#### 3.1.3

* **Hotfix (Root Mode Crash):** Fix `CannotPostForegroundServiceNotificationException: Bad notification for startForeground` when starting VPN in Root Mode by replacing the deleted legacy `"service-proxy"` notification channel ID in `RootTunService` with `SagerNet.CHANNEL_SERVICE_PROXY` (`service-proxy-v2`).
* **Android 14–17 Service & Receiver Hardening:** Pass `FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED` with guarded fallback in `TetherWatchService.startForeground` on API 34+, and migrate `ServiceNotification` and `PackageCache` dynamic broadcast receivers to `ContextCompat.registerReceiver(..., RECEIVER_NOT_EXPORTED)`.
* **Release & CI Hygiene:** Stop `ci.yml` from auto-publishing GitHub Pre-releases on every push to `main`, fix `\vert{}` Markdown table separators in `auto_release_notes.sh`, and diff stable release notes against the previous stable tag.

#### 3.1.2

* Bump release version to `3.1.2` (`VERSION_CODE=139`).
* Expand **Hotspot & Tethering Sharing** across both Shizuku and Root: add **Ethernet** (`USB-to-Ethernet`) and improved **USB** tethering channel control with per-channel route badges, add a **Do Nothing (Allow Direct Internet)** option on VPN disconnect alongside Block Traffic and Turn Off Hotspot, and add structured diagnostic logging (`HotspotShareLogger`).
* Fix **Smart Connect Home Widgets** to show the active selected member's name, country flag, and live latency (`ms`) and refresh immediately whenever Smart Connect switches servers.
* Add curated built-in regional rule-set presets under **Routing → Get Profile** — **Iran** (`Bypass Iran (FDeghy)`), **Russia** (`Bypass Russia (MetaCubeX)`, `Bypass Russia (SagerNet)`), and **China** (`Bypass China (MetaCubeX)`, `Proxy GFW (MetaCubeX)`), each pairing offline TLD rules with mirror-backed `.srs` sets; display distinct **protocol summaries** (`VLESS · VMess · Trojan · Hysteria2...`) on Group / Subscription cards; fix profile card upload/download traffic clipping beside multi-badge rows; and restore optional **Keep CPU awake (VPN WakeLock)** under **Settings → General → Battery** (localized across all 20 languages).
* Align `V4WAR_CORE_REF` to `c76cbf7` (`v4war-xray-core` full `with_lite_protocols` outbound/transport parity adding `hysteria`, `masque`, `wireguard`, `http`, and `loopback` + `v4war-sing-box` DNS rule-match race fix), add **WireGuard / AmneziaWG `.conf` export** (with automatic Google DNS fallback), import **Clash `type: naive`** nodes into the NaiveProxy plugin, and hide the keyboard when scrolling search results.
* Add **Persistent Local Subscription Overrides** under **Groups → Edit Subscription → Subscription** (**TLS Fragment override**, **uTLS fingerprint override**, and **Remote DNS override**) that apply cleanly at config build/test time across both sing-box and Xray outbounds without mutating server records and persist across every subscription refresh.
* Add 10 new **Live Background** themes (`Floating circles`, `Ripples`, `Mesh`, `Star flight`, `3D shapes`, `Snowflakes`, `Wave grid`, `Particle links`, `Lava`, and `Random on launch` — localized across all 20 languages), unify smooth **ScreenMotion** dock/fragment/sheet transitions and haptic feedback across screens, and refine profile card badge & traffic layout (`layout_profile.xml`, `TypeLineLayout`).
* Skip the 32 KB `checkStall` download during URL tests on local **ByeDPI** profiles so ByeDPI latency checks stay fast without unnecessary HTTP traffic.
* Harden long-running tunnel stability across all protocols: enable automatic HTTP/2 & gRPC keepalive (`idle_timeout: 15s`, `ping_timeout: 10s`) on both sing-box and Xray transports to prevent silent NAT/ISP tunnel freezes, default **ByeDPI** to `prefer_ipv4` when unset to prevent `network is unreachable` stalls on IPv4-only Wi-Fi with IPv6 TUN enabled, lower screen-on wake recovery threshold to 30s, and auto-reset upstream connections with a single retry when active `UrlTest(current)` detects a stalled tunnel.
* Add **WARP Endpoint Finder** pick mode directly inside WireGuard/AmneziaWG, MASQUE, and MASQUE Client profile editors, label manual WireGuard creation as **WireGuard / AWG**, bypass cross-process cache for Per-App VPN keys and clear `SettingsStore` cache after backup restore, and trim whitespace-only profile names in the route server picker.
* Add **UI Scale** controls under Appearance (**Display scale** `75%–150%` and **Font size** `75%–175%` with Material 3 Expressive slider dialogs across all 20 locales), improve profile card typography, eliminate Appearance scroll stutter via state caching and lazy palette wheel rendering, center `PillToolbar` action icons across all pill-toolbar screens, and render profile Protocol, Core (`Xray` / `sing-box` / `Plugin`), and Security cipher (`TLS` / `Reality` / `Noise` / `AWG` / cipher) as separate colored pill badges.
* Harden CI build stability by configuring `kotlin.daemon.jvmargs=-Xmx4g` and running `oss` and `fdroid` flavor builds sequentially to prevent runner `OutOfMemoryError`.

#### 3.1.1

* Bump release version to `3.1.1` (`VERSION_CODE=138`) and align `V4WAR_CORE_REF` to `0c8e990` (native Go scanner, pure-Go WireGuard WARP endpoint prober, non-blocking `SetScreenOff` wake-refresh, and Wireshark-compatible RFC `.pcap` capture).
* Redesign home screen widgets (`1×1`, `3×1`, `4×1`, `4×2`) with Material 3 Expressive shapes, direct foreground connect/disconnect without opening the app, live speed & latency cards, and 900 ms `renderKey` throttling.
* Complete native localization across all 20 supported languages (`ar`, `be`, `de`, `en`, `es`, `fa`, `fr`, `id`, `it`, `ja`, `ko`, `nb-NO`, `nl`, `pt-BR`, `ru`, `tr`, `uk`, `zh-CN`, `zh-HK`, `zh-TW`), including 59 Material theme palette names and automated `UiResourcesTest` format-argument coverage checks.
* Reorganize Settings for clarity: group App Behavior, Language, Notifications, Battery, and Network Actions under **General**, rename **Appearance & Personalization**, expose **VPN / TUN** and **Proxy** directly, add in-app **Settings Search**, and restore alternating `Primary ↔ Tertiary` icon accent rhythm for multi-hue palettes (Fruit Salad, Rainbow, Expressive).
* Polish UI transitions and layouts: eliminate the cold-load dark flash on first-time language switching, remove duplicate `Activity.recreate()` flashes on theme/color switches, fix instant icon recoloring on Theme Studio and Color Picker cards, add smooth Settings sub-screen fade transitions, move the About slogan to the top-right hero header, open Telegram/GitHub/Docs with one tap, and fix `ConcatAdapter` stable IDs and floating pill layout warnings.
* Harden routing and rule-sets: split regional presets (IR/CN/RU/TR) into separate offline-TLD and geoip/geosite rules to fix sing-box AND-traps, add per-rule **Match any (`OR/AND`)** logic (Room DB v21 → v22), enable 6-mirror offline rule-set prefetching when VPN is off, add **Cached & custom rule-sets (`.srs`) Manager** (local import, size/date inspection, single-set mirror update, delete), add **Block QUIC (UDP 443)** covering both default and explicit proxy rules, and add configurable rule-set update intervals.
* Add profile **History & quality** tracking (`ServerQualityHistory` + `ProfileVersionStore`), **Show Security status / Core engine (Xray / sing-box)** toggles in Profiles menu, **Subscription User-Agent** presets, **Enable PCAP capture** under Core settings, and prioritize Wi-Fi/Ethernet default routes over standby cellular `rmnet` on the Home network card while VPN is active.
* Add **Carrier Hotspot Quota Bypass** (`DUN` APN bypass + selectable IPv4/IPv6 `TTL 64/65` badge) directly in the Hotspot Sharing dashboard with full Root (`iptables`/`ip6tables`) and Shizuku support.
* Wire **Route Inspector** (`Route → Menu → Live rule hits`) to display live per-rule hit counts, outbound tags, and traffic totals via Clash API, and connect the native Go WireGuard (`Noise_IKpsk2`) **WARP endpoint prober** (`CoreScanner`) with automatic QUIC/UDP fallback.
* Upgrade the **Haptic Feedback** engine to use hardware predefined effects (`TICK`, `CLICK`, `HEAVY_CLICK`, `DOUBLE_CLICK`) and Android 13+ `USAGE_TOUCH` routing on motors without Composition primitives, alongside refreshed UI/route/platform icons, `V4Switch`, and `EmptyStateIcon`.
* Improve **Reachability & Connectivity Test** accuracy by sending standard browser `Sec-Fetch-*` headers (resolving false `HTTP 400` responses on WhatsApp/Facebook) and unescaping X.500 certificate DNs in `WebTrace`.

#### 3.1.0

* Upgrade the native networking core to `sing-box` 1.15 (`v1.15.0-lx.1-rc.14` / beta.6) and aligned `xray-core` with Android-only CI workflows and `GOWORK=off` reproducible builds.
* Return freed Go heap pages to Android after core shutdown and idle/recycled Xray gate sweeps to reduce retained memory after switching away from large profile pools.
* Allow multi-line titles on Material Alert Dialogs so long headings never truncate with ellipses, and shorten live diagnostic confirmation titles.
* Move WARP settings back under Routing settings to keep main connection settings uncluttered.
* Verify 16 KiB ELF page alignment across `arm64-v8a`, `armeabi-v7a`, and `x86_64` libraries and keep diagnostic/app-proxy regressions passing on OSS and F-Droid builds.
* Add Smart Connect soft-pin failover with automatic failback, track last switch reason and timestamp, and add a one-tap lowest-latency selector button.
* Overhaul Automated Diagnostics with an empty default selection, categorized 5-group test chooser, three quick presets (`Quick`, `Full Suite`, `Multi-Profile`), automatic `core-restart` and `selector-transition` checks with selection restore, and stable Smart Connect restart verification; introduce 3-tone clickable action bottom sheets and Home menu shortcuts for Favorite and Recent profiles.
* Refresh Network Tools and Hotspot UI: revamp Connectivity Test with bundled service web checks, add DNS Leak probe and verdict view, add Local Ping options panel, add SNI Zero-Rating domain list, redesign the LAN/Hotspot Sharing dashboard with smoother motion, polish Home card sizing, and unify user feedback banners via `UserMessage`.
* Harden protocol plugin updates and lifecycle: prefer manifest SHA-256/size metadata on same-version releases, check real version comparison before showing update status, avoid false warnings during deliberate plugin shutdowns, and sweep stale `.part`/`.bak` files before new downloads.

#### 3.0.9

* Optimize the Logs screen for everyday use: default `log_level` to `warn` and AdBlock DNS query logging to off to prevent log bloat, and add a DNS query logging toggle in Logs → Settings.
* Automatically sync the log viewer filter chips (`Debug`, `Info`, `Warning`, `Error`) with the configured `log_level` and verbose core log setting, both on open and when changed.
* Fix Logs screen layout symmetry across tabs, segmented source buttons, level chips, and search controls; rename the `Share` (`Paylaşım`) log tab to `Hotspot`.
* Reduce idle log polling overhead using lightweight file-size and timestamp checks.
* Redact profile names, bracketed outbound tags, and URL hosts in exported logs when destination hiding is enabled.

#### 3.0.8

* Fix AdBlock blocking V4War's own encrypted DNS diagnostics (`dns.google` DoT/DoH) by always including the app package in the effective AdBlock bypass list while keeping third-party DoH-bypass blocking intact.
* Redesign Diagnostics into two tabs (Performance Profile and Automated Diagnostics) with cleaner button symmetry, simplified test names, and a single collapsible selected-test selector.
* Add a built-in V4War settings combination matrix (`settings-matrix-config`) covering IPv6, Fast Fail, FakeIP, TUN stack, MTU, HTTP Proxy, and App Proxy modes.
* Allow running Direct HTTPS and sequential multi-profile HTTPS comparisons together in a single offline diagnostic plan.
* Remove the four crashing Home menu tool cards while keeping their full tool activities accessible from the Tools menu.

#### 3.0.7

* Add automated diagnostics for active VPN HTTPS, UDP/TCP/DoT/DoH DNS transports, Android A/AAAA resolution, isolated Direct HTTPS and DoQ, generated Xray profiles, and anonymous multi-profile comparison matrices.
* Add preflight compatibility filtering, explicit live-test consent, cooperative cancellation, typed DNS failure stages, and redacted JSON report export.
* Add read-only device observation checks (Android VPN link agreement, background CPU/PSS sampling, 30-second timed measurements, 5-minute resource history, and Smart Connect health checks).
* Add individual member selection inside Smart Connect groups so automatic pools can be restricted to chosen profiles without modifying the underlying group.
* Support manual transition observations for network recovery, core restart, and Smart Connect member switching.

#### 3.0.6

* Add detailed 4-layer `AppProxyTrace` diagnostics across `DataStore`, generated TUN configuration, `TunOptions`, and `VpnService.openTun()` with UID resolution logging.
* Unify Kill Switch app selection with `VpnPackagePolicy` and `getPackageUid` validation to eliminate inconsistencies between `Select Only` and `Bypass Selected` modes.
* Harden service notification teardown across `VpnService`, `ProxyService`, and `RootTunService` to prevent duplicate receiver leaks and late foreground updates.
* Add MASQUE `rc.12+` `disable_capsule_context_id` support while remaining backward compatible with legacy `capsule_include_context_id` profiles.
* Harden native `byedpi` UDP peer tracking, Xray idle dialer cleanup, immutable TLS certificate snapshots, and probe/TUN descriptor lifecycle cleanup.

#### 3.0.5

* Improve IPv6 connection recovery and adaptive Direct DNS/TCP IPv4 fallback based on physical network capability without affecting explicit family strategies or FakeIP.
* Retry failed interface updates with generation checks and report same-network DNS server changes for cleaner recovery after Wi-Fi/mobile transitions.
* Preserve rule scope, ordering, and inverted IP rules when generating Direct exclusions and DNS routing rules on TUN.
* Honor the automatic network reset preference inside the core and prevent earlier proxy/reject routes from being bypassed by LAN exclusions.
* Add the isolated diagnostic scenario DSL, configuration checks, synthetic native route verification, and bounded journal/session lock foundations.

#### 3.0.4

* Restore in-app installation and updates for all seven official protocol plugins. V4War now checks each APK against the dedicated plugin certificate and the installed plugin's signature.
* Use one installation of each official plugin across debug and stable builds. Both builds check the package name and signing certificate during discovery.
* Distinguish an untrusted download from a signature mismatch with an installed plugin. Keep the main app's update key separate.
* Use the existing IP address parser for ByeDPI DNS checks.
* Android build `136999` supersedes the withdrawn 3.0.3 release.

#### 3.0.3 (withdrawn)

* Release V4War 3.0.3 on the stable channel (`VERSION_CODE=135`, Android build `135999`).
* Choose from three navigation dock styles and preview each one before applying it.
* Inspect a single URL with custom HTTP headers, a port selector and a choice of crt.sh or Cert Spotter. View TLS certificate details even when the transparency log is unavailable.
* Improve CDN detection for links in HTTP headers and page content.
* Redesign the ByeDPI strategy editor, improve connection checks and add DNS fallback.
* Retry timed-out probes and protect profiles from removal after temporary network failures.
* Fix Mieru 1.2.0 endpoint resolution, preserve Snell multi-user credentials and keep paired ShadowTLS subscription hops together.
* Respect TLS certificate pins, validate imported profiles and retry missing Android UDP owner lookups.
* Update V4WarCore to `d0c1727` and remove the local ByeDPI patches.

#### 3.0.2

* Bump release version to `3.0.2` (`VERSION_CODE=134`)
* Choose, resize, and reorder Home cards and run network diagnostics directly from the dashboard
* Test matching servers in Smart Connect without starting the VPN or removing profiles that fail a check
* Show the selected profile consistently and add an optional Profiles shortcut with editing, sorting, and filtering controls
* Add Matrix and Circuits live backgrounds with localized settings
* Check Netflix web access before reporting that the service is blocked
* Update V4WarCore to current main (`311fe93`) with the native ByeDPI outbound
* Add native IKEv2 VPN support and profile editing; filter subscription names and validate HTTP/SSH endpoints
* Add TCP keep-alive dial options and `chain` / `front` / `landing` routing support for native ByeDPI
* Add the DNS resolver scanner and QUIC WARP endpoint finder
* Harden Room I/O, compound test locking, resolver scanner and IDN handling, IKEv2 link checks, and RootRules
* Harden WARP setup and detours, DNS handling, scanner and traceroute tests, and Xray certificate pinning
* Refresh settings, menus, logs, and native/plugin protocol icons; restore neutral settings icon styling
* Complete native localizations for all 19 project languages
* Fix DNS detour generation for empty direct profiles
* Stop VPN startup with a clear error if no selected app is available or if both include and exclude lists are set
* Keep full connection configurations and their credentials out of app and core debug logs
* Pass SOCKS credentials to Xray for DNSTT and SlipNet
* Keep plugins on the port configured by the core and prevent older sessions from stopping a new plugin process
* Apply VPN exclusions for active plugins only, so reserving a port no longer changes app routing
* Verify plugin signing certificates and clear incompatible settings when switching outbound types

#### 3.0.1

* Bump release version to `3.0.1` (`VERSION_CODE=133`)
* Dual-core unified `V4WarCore` (Sing-box + Xray) with native `Tailscale`, `MASQUE` (+ WARP MASQUE), `Snell` v4/v6, `TrustTunnel`, `OpenVPN` (`.ovpn`), `OpenConnect`, and Xray `mKCP` / `FinalMask` / `XDrive` support
* Modular External Protocol Plugins hub (`Juicity`, `Mieru`, `NaiveProxy`, `DNSTT`, `MasterDNS`, `SlipNet`, `Tor`) with in-app SHA-256 verified OTA installer, per-profile plugin overrides, Auto Selector filtering, Chain compatibility, and Tor persistent state & circuit stability improvements
* Add AdBlock & DNS Guard, rootless Shizuku / Root Hotspot & Proxy Share, and 16-in-1 Network Toolbox
* Reset Home dashboard traffic, speed, connection counters, and latency status when switching profiles
* Overhaul README documentation, update F-Droid Fastlane metadata, and add lossless EXIF-stripped screenshots

#### 2.1.4

* Bump release version to `2.1.4` (`VERSION_CODE=129`)
* Eliminate `ISagerNetService` (`urlTest`) Binder thread stalls: asynchronous `startUrlTest` + `cbUrlTestResult`, visible error/timeout states on `StatsBar`, custom full-config outbound tag support, and skipping `ExitIp.refresh()` on failed tests
* Unblock DNS & network monitoring: dedicated bounded `LocalResolverImpl` callback executor, non-blocking `DefaultNetworkListener` per-registration callbacks, off-actor interface update retries, and stable `SubscriptionScheduler` / `RemoteRouteUpdater` periodic policies
* Optimize Shizuku Hotspot Share: remove Shizuku Bluetooth PAN support (preserving Root mode), temporarily deactivate USB tethering (`USB_TETHER_ENABLED = false`), eliminate per-tick `dumpsys` forks via `TetheringEventCallback` + `SoftApCallback` caching, isolate per-package `testtun*` ownership, guard API 30+ hidden reflection and `/proc/net/*` SELinux denials, and fix rapid stop/start bind races
* Improve UI & startup responsiveness: move `SagerNet`, `MainActivity`, `ConfigurationFragment`, `LanSharingActivity`, `FirstStartPrompts`, and `TetherWatchService` blocking I/O/Binder/Room work off the Main thread and eliminate layout-pass `requestLayout()` / speed relayout churn

#### 2.1.3

* Bump release version to `2.1.3` (`VERSION_CODE=128`) with aligned APK filenames and `v4war-update.json` metadata
* Sync upstream Throne 2.0.7 features (Service check, Route path lookup, Auto Selector priority tiers, hop-by-hop chain testing, profile pinning, multi-profile QR sharing, QUIC Opener, WARP TLS fragmentation, subscription filters, parallel DNS queries, WireGuard MTU 1280 default, and updated sing-box/Xray core)
* Adapt newly synced upstream screens, Auto Selector status cards, Route Tester, and menu icons to V4War Material 3 Expressive / AMOLED theme
* Include Hotspot & Proxy Share (Wi-Fi Hotspot, USB RNDIS, Bluetooth PAN, Quick Settings tile, Shizuku TUN, Root `iptables`, LAN Proxy), 10-in-1 Network Toolbox, and Shizuku silent app updater

#### 2.0.7

* Add Service check **1**
* Add Route path lookup to routing profiles **2**
* Add priority tiers and learning from real connections to the Auto Selector **3**
* Add hop-by-hop chain testing and allow an Auto Selector as a chain hop
* Add profile pinning
* Add QR code sharing for multiple profiles
* Add QUIC Opener **4**
* Add TLS fragmentation for WARP registration
* Add basic subscription filters
* Allow multiple DNS servers, queried together
* Use MTU 1280 for WireGuard files without an MTU
* Improve XHTTP and Clash import compatibility
* Update sing-box and Xray
* Fix subscription traffic not showing without a total
* Fixes and Improvements

**1**:
Checks which AI, streaming and social services work through a profile and what kind of IP it exits from.

**2**:
Shows which rule and outbound an app, domain or IP would take.

**3**:
With Choose set to In priority order, the selector stays on the highest tier that has a working profile, e.g. a preferred group first and another as fallback.

**4**:
Helps HTTP/3 profiles (MASQUE, Hysteria2, TUIC) on networks that block QUIC by its first packet.

#### 2.0.6

* Add DNS tunnels: DNSTT/VayDNS, MasterDNS/StormDNS and XDNS **1**
* Add mKCP transport to Xray
* Add S3 storage to XDRIVE
* Improve WARP MASQUE over HTTP/3
* Update sing-box, Xray and Go
* Fix log export crashing in a loop
* Fixes and Improvements

**1**:
Refer to the [documentation](https://throneproj.github.io/advanced/dns_tunnels/) for more details.

#### 2.0.5

* Add per-group routing profiles **1**
* Add routing profile import from subscriptions **2**
* Add AmneziaWG mode to WARP
* Add compact profile rows and compact group cards **3**
* Add Allow apps to bypass VPN **4**
* Allow excluding countries in the Auto Selector **5**
* Start the Auto Selector as soon as enough profiles work
* Reconnect to the replacement when a subscription update removes the running profile **6**
* Add Clear test results and Clear traffic statistics to the profile menu
* Show Xray logs in the app log
* Fix Xray profiles stalling for about a minute after a network change
* Fix Xray XHTTP connection leak
* Fix connections not recovering after a network loss
* Fix AmneziaWG on devices with UDP GSO, again
* Fix the per-app proxy switch not turning off
* Fixes and Improvements

**1**:
A group can connect with its own routing profile instead of the one chosen in the Routing menu. Set it in the group's settings.

**2**:
A subscription that provides a routing profile (Happ format) can save it as its group's own routing profile on every update. Turn it on with Use the subscription's routing profile in the group's settings. DNS settings from the subscription are never used.

**3**:
Turn them on in Settings › Appearance. Compact rows show only the profile's name and latency; compact group cards show a usage bar and the time left instead of the subscription link and details.

**4**:
Off by default, in Settings › General. When on, apps that ask can connect outside the VPN, such as Google push notifications (FCM). An always-on VPN with Block connections without VPN ignores it.

**5**:
Put ! before a country code in Only countries to leave that country out, e.g. !RU uses every country but Russia.

**6**:
When an update replaces the running profile, Throne connects to the single new profile with the same name and type. If there is none, it stays stopped.

#### 2.0.4

* Add DNS settings to routing profiles **1**
* Add enable/disable toggle for route rules
* Extend the Multiplex preset and allow custom per-profile Multiplex settings **2**
* Update Xray and add XDRIVE transport **3**
* Share WebDAV backups with Throne desktop **4**
* Add Resolve domain to the profile menu and resolve through the core
* Improve performance with large profile lists, search, subscriptions and logs
* Make cloning a remote routing profile create a local copy **5**
* Move Speed test current connection to the stats bar's long-press menu
* Update sing-box
* Fix rule-set list crash on older devices
* Fix subscription updates failing while disconnected in Proxy mode
* Fix AmneziaWG on devices with UDP GSO
* Fix status bar exit country differing from the IP & country test
* Fixes and Improvements

**1**:
A routing profile can use its own remote and direct DNS servers instead of the ones in Settings › DNS.

**2**:
Multiplex in a profile is now Keep default, On, Off or Custom. Custom gives the profile its own mode (max streams or max connections), padding and TCP Brutal speeds. Xray Multiplex adds max connections, XUDP concurrency and UDP/443 handling.

**3**:
For security reasons, XDRIVE profiles have no share link; import the server's JSON configuration instead.

**4**:
WebDAV backups now use the same backup list as Throne desktop, so backups from all your devices show up together with their device, platform, app version and contents. Backups can be deleted from the list, downloads are checked against it, and each device can be given a name in WebDAV settings.

**5**:
Every update of a remote routing profile replaces its rules, so edits made to it are lost. Its clone is a local copy that is never updated and keeps your edits.

#### 2.0.3

* Add multi-group Auto Selector **1**
* Add input validation to editors and imports **2**
* Add live graphs
* Add core performance profiling in Settings › Diagnostics
* Add log filter
* Add TLS and HTTP version settings for subscriptions
* Add per-subscription update interval
* Add persistent group sorting
* Add TLS fragment options to route rules
* Add cipher suites and the unsafe fingerprint
* Add AmneziaWG QUIC signature generator
* Allow customizing the exit country lookup **3**
* Keep route rules attached to subscription profiles after updates
* Remove Xray forced deprecations
* Fix Auto Selector with Xray profiles
* Fix subscription auto-update after reboot
* Fix subscription URLs with credentials
* Fix TUIC and Hysteria2 link import
* Fix dashboard on older WebView versions
* Fix WireGuard startup memory usage
* Fixes and Improvements

**1**:
An Auto Selector can now track several groups at once.

**2**:
Editors now point out invalid fields, and imports report what was skipped. Extra Core, Chain and Auto Selector profiles are no longer imported.

**3**:
The exit country lookup can be turned off or switched to another service in Settings › Testing.

#### 2.0.2

* Add sing-box dashboard, bundled and enabled by default **1**
* Add automatic Xray geo asset download (geoip.dat / geosite.dat)
* Add subscription info card to subscription groups
* Add include/exclude name filters to subscriptions
* Add network type (Wi-Fi / mobile data) and metered network conditions to route rules
* Add package name regex and "Unknown apps" to route rules
* Add exit IP and country to the status bar
* Add ECH support for Xray and `ech=` share links
* Add certificate SHA-256 pinning
* Allow connecting without rule-sets that could not be downloaded **2**
* Allow editing the running profile
* Allow changing the DNS inbound port
* Make the system HTTP proxy optional and off by default **3**
* Enforce go Tun stack **4**
* Skip unsupported nodes on import
* Fix URL test with Xray balancer configs
* Fix log level setting being ignored
* Fix ECH DNS loop
* Fix XHTTP/TLS share link import
* Fix IPv6 FakeIP range
* Log URL test errors
* Use a monochrome notification icon
* Fixes and Improvements

**1**:
The in-app Clash panel is replaced by the official sing-box dashboard, served by the core's sing-box API (Settings › Core). It ships with the app and opens from the side menu while connected.

**2**:
When a connection fails because remote rule-sets cannot be downloaded, Throne offers to connect without them. They are then downloaded through the proxy and kept for later connections.

**3**:
The local mixed inbound used to be set as the VPN's system HTTP proxy automatically. It is now a separate switch in Inbound settings, off by default, and unavailable while inbound authorization is on.

**4**:
As on desktop, the go Tun stack of sing-box replaces the system/gVisor stacks, giving better performance and fewer compatibility issues.

#### 2.0.1

* Fixed DNS issues and updated the Throne kernel. (Thanks @Mahdi-zarei)
* Completed i18n.
* Fixed some UI issues.

#### 2.0.0

**ThroneForAndroid v2.0.0 — A New Chapter 🚀**

We are thrilled to announce **v2.0.0**, a milestone release that brings a fundamental architectural shift and deep convergence with the **Throne Desktop** ecosystem.

By transitioning to the unified `throneproj/sing-box` core, this version addresses long-standing legacy limitations, resolves numerous open feature requests, and paves the way for seamless cross-platform feature parity.

**🌟 What's New & Major Highlights**

**1. Architectural Evolution: Core Convergence**
* **Unified Core Logic:** Ported core features directly from Throne Desktop, including embedded Xray support, native speed testing (`urlTest`), and advanced protocol routing.
* **Streamlined Migration:** Re-implemented data nodes and parsing logic to align with Throne Desktop, paving the way for smooth profile import/export between devices.

**2. Cleaner Architecture & Feature Deprecations**
* **Plugin System Removal:** Legacy NekoBox plugins have been officially deprecated and removed. With our comprehensive built-in core capabilities, external plugins are no longer necessary, drastically reducing maintenance overhead and improving security.

**3. Android-Native Enhancements**
* Maintained Android-exclusive workflow essentials such as **Per-App Proxy / Bypass Rules**.
* Preserved the intuitive mobile UI while running a desktop-grade networking engine under the hood.

**⚠️ Important Breaking Changes & Migration Notes**

* **New Signing Key & Package Conflict:** Starting with v2.0.0, release APKs are signed with a new signing key to mark a clean separation from pre-v2 builds. Since the package name remains `com.nb4a.throne`, installing v2.0.0 directly over a pre-v2 release will trigger a signature conflict error. **You must uninstall the older release before installing v2.0.0.**
* **Dual Installation & Migration Tip:** If you need to keep your old configuration accessible side-by-side during the migration, the legacy preview debug builds do **not** conflict with the new release key. You can download the last legacy debug APK from [GitHub Actions Run #34730820603](https://github.com/throneproj/ThroneForAndroid/actions/runs/34730820603) to run both versions simultaneously and export your profile details.
* **Config Reset:** Due to sweeping changes in config parsing and node structures, legacy local configurations will not auto-migrate. Please re-import your subscription/profiles upon upgrading.
* **Network Stack Recommendation:** System stack (LWIP/System) is currently undergoing refinement. We strongly recommend using **`gvisor`** as your primary TUN network stack in this release for optimal stability.

**Acknowledgments**

A massive thank you to all contributors and community members for testing, reporting issues, and helping us shape the future of **ThroneForAndroid**!

#### 1.6.4

* 手动颜色主题加入了纯白/暗夜模式，并兼容OLED开关开启纯黑版本
* 主题修改即时生效
* 支持订阅并发更新
* 合并了Own v2.6.0中IPv6等多项修复性改进

#### 1.6.3

* 增加了`OLED暗色模式`
* **尝试**吸纳了[OwnBox v2.5.0](https://github.com/Own716/OwnBoxForAndroid)中对Snell、TLS分片、Hysteria等多项修复性改进

T4A更新至此，已经积累了大量改动。为了确保不因为配置残留导致的异常，本次更新上移了软件版本号。
这意味着：
* 更新后你的订阅和规则会丢失，请**提前导出备份文件**！
* 退回老版本必须卸载重装。

#### 1.6.2

* 修复了关于页URL问题

#### 1.6.1

* **加入了`XHTTP`支持**
* 加入了`自定义图标`功能 **1**
* 修复了切换UI有概率闪退的bug
* 调整了UI细节
* 调整了副版本命名格式：`pc[当前对齐的Throne版本号]-[基于此第几次修改]`

**1**:
受限于Android应用规范，图标替换以创建快捷方式的方式实现。

#### 1.5.11

* 改进了`授权协议`的UI
* 此release标志着新Action工作流运行成功

#### 1.5.10

* 修复了`链式代理`相关的节点切换导致的闪退问题
* 修复了关于页的UI逻辑问题
* 规范LICENSE为`GPL v3.0`正文本身
* 完善了日志记录

🎉ThroneForAndroid（T4A）已正式转移至 `throneproj` 组织名下！ 🚀

即日起，T4A 将作为 Throne 生态的官方 Android 客户端 开展后续迭代。我们将与桌面端进一步紧密协同，持续推进跨平台功能对齐与优化，为大家带来更加统一、丝滑的使用体验。特别感谢 Throne 开发组与社区每一位小伙伴的支持！

#### 1.5.9

* 同步了Throne v1.2.4的`URL 测速`解决方案
* 移除了TCPing和ICMPing代码残留

#### 1.5.8

* 修复了路由资源更新toast不显示的问题
* 改进了OpenSpec执行效率

#### 1.5.7

* 新增了WireGuard协议支持

#### 1.5.6

* 优化了 `扫描二维码` 页面布局，加入了从相册导入的功能。

#### 1.5.2

* **尝试**修复了数据/WiFi切换导致的界面卡顿问题

#### 1.5.1

* 增强了日志记录，方便后继debug
* 完善了singbox内核CI/CD构建

#### 1.5.0

* 备份工具加入了**从Throne电脑版导入**选项，初步兼容Throne v1.2.3的`.thrbackup`格式
* 优化了默认的`屏蔽 QUIC`规则，使其更精确
* 修复了备份页的文字UI细节

#### 1.4.12

* 更新内核到singbox v1.13.16，对齐Throne v1.2.3

#### 1.4.11

* 优化了代码，缓解了订阅自动更新失败的问题
* 进一步清理了移植官核的残留冲突代码
* **尝试**增强了长时间使用的稳定性

#### 1.4.9

* 重构了`URL Test`相关代码，改善了部分订阅中的异常问题。

#### 1.4.8

* 改进了关于`URL Test`的日志保留
* 进一步优化了`URL Test`实现
* **尝试**修复有些订阅会更新失败问题

#### 1.4.7

优化了HTTP代理逻辑，向Throne对齐：
* `禁用混合入栈`就是纯TUN
* 关闭`禁用混合入栈`时就是`127.0.0.1`可连接的
* 允许用户自行设置账密

#### 1.4.6

* 修复了`日志级别`失控的问题

#### 1.4.5

* 解决了`URL Test`闪退的问题

#### 1.4.3

Throne for Android（T4A）从今日起使用sing-box官方内核！

* **大量重构**了内核接驳代码，切换到了Throne同款的sing-box v1.13.15
* 解决了原neko魔改内核导致的dns路由泄露问题
* **暂时**移除了官核没有的并发拨号功能
* **疑似**加入了双网络加速功能
* sniff方式同步sing-box最新版：`探测结果用于目标地址`已废弃
* 路由规则兼容Throne系命名（如`geosite-cn`）
* 简化版本号命名方式

#### 1.4.2-m20-16

* 为预览版提示加入`不再显示`功能

#### 1.4.2-m20-15

* 重构了订阅解析，支持sing-box系订阅加载 **1**
* 调整了默认UA，默认请求Singbox系订阅

**1**:
由于个人订阅节点种类有限，此次改动在一大半的节点种类上尚未经过测试，有bug请及时反馈！

#### 1.4.2-m20-14

* **加入了`禁用混合入站`功能**，Throne同款
* 修复了版本更新检查异常
* 疑似修复了订阅自动更新失效 **1**
* 修复了按键导航栏在某些取色下会不恰当变黑的问题

**1**:
长期稳定性需要大家众测一下，如果稳定没问题请在下方点点赞，谢谢！

#### 1.4.2-m20-10

* 重构HTTP后端，兼容HTTP/2节点

#### 1.4.2-mod-20

本分支正式以Throne for Android命名！

* 同步了Throne的名字和logo
* 合入上游1.4.2-mod-20的UI改进
* 移除了关于页非必要的内容

#### 1.4.2-m20-9

* 调整版本号格式，方便独立feat迭代
* 修复了“路由”和“规则”页在启用SagerNet底栏时挡住最下方内容的问题

#### 1.4.2-mod-19

* 加入了Android 12+的系统主题色同步功能
* 合并上游rules解决方案（2026.07.26）
