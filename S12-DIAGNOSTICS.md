# S12 Android Automated Diagnostics

Status: implementation checkpoint ready for user-operated Android validation; end-to-end S12 completion is not claimed. Android OSS and F-Droid only. Root, Hotspot and desktop runtime validation are outside this phase.

## Architecture
One versioned declarative JSON scenario engine for built-in and imported tests. No arbitrary shell, JavaScript or Python execution. Separate pure configuration checks from actual Android VPN traffic tests. Never report a configuration-only assertion as runtime success.

## Test registry
- CORE: lifecycle, JNI, restart, resource cleanup.
- DIRECT: IPv4/IPv6, TCP, UDP, TLS, HTTP.
- DNS: direct/remote/underlying DNS, bootstrap, DoH/DoT/DoQ, cache, persistence, optimistic refresh, groups, survival, FakeIP, AAAA, hosts, DNS routing, AdBlock and leak checks.
- ROUTING: domain/IP/CIDR/rule sets, logical rules, precedence, sniffing, TUN exclusions, LAN bypass and kill switch.
- APP-PROXY: allowlist/denylist, empty lists, missing packages, own-package handling, app routing precedence, VPN builder policy and actual traffic from a separately identified test UID where available.
- VPN: user-selected real profiles, capability checks, compatible sing-box/Xray comparison.
- FAST-FAIL: enabled/disabled, TCP-only vs UDP-capable outbound, explicit Direct/Proxy/Block precedence, IPv6 recovery, C10 regression.
- QUIC: real HTTP/3, refusal, retransmission, TCP fallback and MASQUE H2/H3.
- NETWORK: loss/recovery, Wi-Fi/mobile transitions, DNS/address changes, automatic reset policy.
- SELECTOR: selection, chain, load balance, cooldown and failover.
- PERF: CPU, memory, latency, throughput and resource growth.
- SETTINGS: extendable typed allowlist for relevant GeneratorSettings and BuildContext fields, including MTU, TUN stack, DNS, IPv6, multiplexing, TLS and transport options. No unrestricted DataStore mutation.

## Safety contract
Use immutable configuration copies first. Real VPN sessions require exclusive ownership, explicit consent, durable recovery journal, mandatory rollback and verified cleanup. Never alter or delete original profiles. User supplies real server profiles through aliases; imported JSON cannot supply credentials or read arbitrary files. Restrict operations, targets, execution duration, repeats, matrix expansion and output size. Reject unknown schema versions, fields and actions. Show target endpoints and changes before execution. Security-sensitive changes require separate consent. Never silently bypass Android VPN lockdown or expose normal user traffic. Do not claim cross-UID app routing verification without an independent test UID. Unsupported prerequisites produce BLOCKED/SKIP/INCONCLUSIVE rather than PASS.

## Implementation order
1. Pure Kotlin scenario model, strict parser, typed settings registry and bounded execution engine; JVM regression tests.
2. ConfigGenerator integration using isolated GeneratorSettings, BuildContext and RoutingInput. Built-in DNS, Fast Fail, routing and app proxy configuration assertions.
3. Session ownership, recovery journal, rollback and cancellation tests before any live settings mutation.
4. Android runtime probes, route evidence, user profile selection and network recovery.
5. UI, custom JSON import/paste, matrix execution, progress and cancellation.
6. Structured redacted report export with test IDs, evidence level, timing, build versions and rollback status. No automatic uploads.
7. Both Android variants, unit tests, APK builds and user-operated device verification.

Existing reusable components: DiagnosticsFragment, DiagnosticsCapture, CoreDiagnostics, DnsBenchmarkEngine, SettingsRegistry, SettingsMapper, GeneratorSettings, BuildContext, RoutingInput and LogRedactor. Existing URL-test BuildTestConfig does not exercise normal routing and cannot substitute for VPN runtime validation.

Initial implementation must not modify production VPN settings or install APKs. Remote dependency pinning and parent gitlink remain separate release blockers. Local commits only; no push.

### S12 checkpoint: session safety foundation
- DiagnosticSession serializes diagnostic owners, journals selected/running profile IDs before any action, restores on success/error/cancellation, verifies state, and retains the journal on cleanup failure or a cooperative restore timeout (60 s default).
- AndroidDiagnosticSessionJournal uses an app-private AtomicFile, synchronous file flush, read-back verification and cross-process file lock. No credentials or mutable settings are stored. The Android adapter and startup recovery entry point are NOT wired; no real VPN/service settings are changed yet. Android AtomicFile/crash behavior still needs device validation.
- OSS and F-Droid targeted JVM regressions passed; runtime session tests use a fake service and journal. Normal VPN start/stop paths still need to participate in ownership before live testing is enabled.

### S12 built-in configuration checkpoint
Four configuration-only suites: Fast Fail, DNS cache, per-app exact package lists, TUN/HTTP proxy. Custom JSON accepts bounded package arrays. Both Android targeted suites passed. Live service ownership and device traffic still pending.

### S12 native core checkpoint
Added bounded native configuration acceptance and synthetic route-walk checks through the existing background CoreService AIDL. Generated Direct configurations are isolated from the shared cache database. Custom JSON can append ordered domain/suffix rules and assert local route outcomes. No VPN traffic or persistent preferences are changed. Native assertions without a backend are BLOCKED. Both Android variants: 22 targeted JVM tests each, all passed; actual JNI execution on Android is still unverified.

### S12 UI and reporting checkpoint
- Added a dedicated Material diagnostics card, English/Turkish labels, selectable built-in test plans, bounded custom JSON paste/import and preview. The existing performance capture stays intact.
- Main-process run controller survives view recreation, shows scenario progress and supports token-scoped cooperative cancellation. A native call already in progress must finish.
- Structured per-step timing, evidence levels and planned assertion counts; redacted JSON report can be viewed, saved or shared. Reports are held in memory until export.
- Both targeted Gradle test tasks passed with six additional report and gate regression tests. Actual Android UI, live VPN ownership and traffic probes remain pending.

### S12 opt-in active VPN HTTPS probe
- Added a separate live test, not selected by default. Explicit consent displays the fixed HTTPS endpoint before any traffic. The test observes the existing VPN and never starts, stops or changes a profile.
- Android 11+ must expose the app's active VPN network with V4War as owner; otherwise BLOCKED. The connection is bound to that network without redirects or fallback. A changed VPN/core/network yields INCONCLUSIVE. This verifies only this app UID's HTTPS connectivity, not routing through a specific outbound or other applications. DNS/connect timing is not an absolute end-to-end deadline.
- Reports distinguish attempted from verified VPN traffic. Custom JSON cannot trigger the live request. Five additional targeted JVM tests passed in each variant (33/33 OSS and 33/33 F-Droid). Actual Android execution remains pending.

### S12 isolated Direct and active outbound probes
- Added opt-in isolated Direct HTTPS and active core outbound HTTPS checks using the existing native test engine and tag ownership. These checks provide external-network evidence, not Android TUN or HTTP status verification.
- Direct checks require no running VPN/core or kill switch; no temporary VPN, profile switch or persistent configuration mutation is performed.
- Native completion is awaited before releasing exclusive test ownership. Reports separate external traffic from VPN traffic; consent explains the external endpoint and limitations.
- Focused OSS and F-Droid diagnostic unit tests passed. Actual device traffic, lifecycle recovery and visual verification remain pending.

### S12 typed scalar settings
- Imported scenarios support bounded integer TUN MTU (1280..9000), DNS cache capacity (1024..262144), and exact TUN stack choices (auto, gvisor, mixed, system). All changes are immutable overlays.
- Assertions distinguish requested settings from generated effective values and reject wrong JSON types; the own-package exclusion regression verifies forced gVisor without modifying the service.
- Built-in DNS and TUN suites now exercise scalar changes. Four additional JVM tests passed in both variants.

### S12 synthetic route metadata
- Extended declarative route rules to literal IPv4/IPv6 CIDR, TCP/UDP, exact ports, allowlisted protocol and package identifiers. Added structured assert_route_query metadata; inputs are bounded and normalized without hostname lookups.
- Built-in native metadata suite uses production RouteProfile and ConfigGenerator, then the stripped native route walker. It is synthetic local-runtime evidence only, including QUIC and package matching; no actual HTTP/3 or cross-UID traffic is claimed.
- Both variants passed 44 diagnostic unit tests, including three new tests for input validation, rule ordering and metadata delivery. Android JNI execution remains pending.

### S12 device observations and VPN DNS checkpoint
- Added opt-in read-only Android VPN/core/link observation and one-second background-process CPU/PSS sample. Separate DEVICE_STATE evidence; no test traffic, no performance threshold or resource-leak claim. Unstable or unverified VPN state does not PASS.
- Added consented VPN DNS A lookup pinned to the verified V4War Android network (Android 11+), using DnsResolver cache-bypass flags and a bounded cancellation signal. Only response code and IPv4 answer count are reported; no resolved addresses. DNS result is separate from VPN HTTPS/external traffic and does not prove upstream identity or DNS leak prevention.
- Full OSS and F-Droid JVM suites: 706 tests each, including 51 diagnostics, zero failures/errors/skips. Both debug variants assembled; all eight APKs passed zipalign -c -P 16 4. No device installation or runtime execution.
- Remaining: production session ownership and recovery integration before any service mutation; profile alias selection/matrix; real UDP/QUIC/H3, AAAA/transport-specific DNS and leak evidence; network recovery, selector/failover and long-running performance. Current registry is a verified implementation checkpoint, not the completed end-to-end S12 plan.

### S12 bounded matrix and repeat execution
- JSON schema v1 accepts optional matrix (array of allowlisted setting objects) and repeat (integer). Up to eight expanded cases, 128 total steps and eight native checks per scenario. Every case restores the immutable baseline plus fresh routing before applying row settings.
- Expanded cases and assertion counts are visible in the preview and report. Custom plans remain configuration/native-only; no live step can be imported.
- Both variants passed 55 targeted diagnostics tests including four matrix regressions.

### S12 profile, DNS, recovery and runtime observations
- Opt-in selected-profile HTTPS probes use the actual selected profile and ordinary test generator with a private cache-free native instance. The selected profile must remain unchanged, VPN and kill switch must be inactive, and Xray, full custom configurations and external plugins are blocked. No profile identity enters the report.
- Android VPN DNS AAAA lookup reports resolver response and answer count. Empty successful AAAA responses warn rather than assert IPv6 connectivity failure.
- Manual underlying-network recovery scenario verifies VPN HTTPS before and after an observed transition, with a 30-second observation window and 2-second settling interval. Unchanged networks cannot pass. No network settings are changed.
- Read-only selector health and 30-second to five-minute resource/traffic history summarize existing samples, reject stale or interrupted data, and exclude names, tags and raw errors. They do not force failover or generate throughput traffic.
- Full OSS and F-Droid regression: 720 tests each, including 65 diagnostics, zero failures/errors/skips. Both debug builds and all eight APK 16 KB ZIP alignments passed. No device runtime validation or installation performed.
### S12 VPN HTTP/3 and DNS transport checkpoint
- Added opt-in HTTP/3 using a fresh Android 15+ platform HTTP engine bound to the verified VPN network. HTTP 204 with HTTP/3 is required for PASS; TCP fallback warns, unverified negotiation is inconclusive, and redirects/cache/body anomalies do not pass. Device runtime remains untested.
- Added fixed-endpoint VPN UDP/TCP DNS, DoT and DoH. Requests are network-bound, encrypted transports verify TLS identity, and DNS evidence is separate from HTTPS. Strict bounded wire validation verifies transaction, question, section boundaries, IN-class A records and CNAME chains; extended response errors, malformed or unrelated records cannot pass. Does not establish upstream DNS or absence of leaks.
- Targeted OSS and F-Droid diagnostics: 74 tests each, zero failures/errors/skips. Previous full checkpoint remains 720 per variant; no device install or live probe was performed.

### S12 isolated Direct DNS over QUIC checkpoint
- Reuses existing Mobile.resolveDomains and its explicit dns-direct transport selection: a fresh private box with one QUIC DNS server, numeric AdGuard endpoint, TLS server name and verification, cache disabled, no alternate resolver or listener. The old DNS benchmark version-negotiation probe is not used as DoQ evidence.
- Direct-only; requires no running VPN, core or kill-switch hold before and after the lookup. A stable successful native lookup with matching domain and valid addresses supplies DNS evidence, not VPN or leak evidence. Native config rejection is BLOCKED; native failures are inconclusive, and cancellation awaits native completion. No core/AAR changes.
- Both targeted variants passed 77 diagnostic tests; three new configuration, verdict and consent regressions. The actual QUIC exchange, Android JNI and native cleanup require device verification.

### S12 isolated Xray profile checkpoint
- The selected-profile probe accepts ordinary generated Xray configs when the native test generator provides authenticated loopback SOCKS bridges on ports held by its PortLease. Strict bridge validation rejects wildcard listeners, unowned/duplicate ports, weak or absent credentials, extra Xray services and opaque custom configs. Standard geo assets must already be installed; no download or plugin lifecycle is initiated. Auxiliary services are blocked and test logging/cache persistence are disabled.
- Native Direct/current/selected probe cancellation now follows the scenario run token in addition to TestEngine's stop callback. It cooperatively discards a cancelled verdict and retains tags/port leases until native OnDone; it does not call a global abort that could stop unrelated work. No service mutation; Xray runtime and cleanup remain pending device verification.
- Both targeted variants passed 80 diagnostic tests, including three generated-profile and unsafe bridge regressions. No core/AAR change, installation or live traffic execution.

### S12 bounded saved-profile comparison checkpoint
- Added an opt-in HTTPS comparison of two to eight distinct saved profiles, selected locally using the existing profile picker. Each case uses an isolated ordinary generated sing-box or supported Xray test configuration, not a service start or a change to the selected profile.
- Local profile-content fingerprints reject edited or deleted targets before and after testing. The report uses numbered aliases only; profile names, database IDs and fingerprints are not exported. Group and global configuration are not frozen across cases, so settings must remain unchanged during the comparison.
- Cases run sequentially with existing native test ownership, port leases and cooperative cancellation; consent and progress use English/Turkish resources. This checks outbound HTTPS connectivity, not UDP support, negotiated MASQUE transport or Android TUN behavior.
- Both OSS and F-Droid passed 83 targeted diagnostic JVM tests each, with zero failures, errors or skips. Actual device execution is pending.
### S12 live lock and selector transition checkpoint
- Opt-in live diagnostics now acquire a cross-process app-private no-backup journal lock. An unfinished or unreadable restore journal, or concurrent holder, produces BLOCKED before traffic. Observation-only tests neither write nor clear restore points; unconfirmed/configuration plans do not acquire the lock. Cancellation and exception paths release the lock.
- This is diagnostic-to-diagnostic ownership only. Normal production VPN controls remain unchanged. No production mutation/recovery adapter is enabled; automatic service start/stop/settings changes remain blocked until ownership and recovery can be verified on Android.
- Added a separate consented selector-member transition probe: stable ready non-balancing pool, fixed VPN/core, baseline HTTPS, a newer member-switch timestamp and unchanged member set, two seconds of stability within 45 seconds, then post-transition VPN HTTPS. No forced failure, pinning or switching. A transition is not proof of automatic failover, balancing or the traffic's particular outbound. IDs and names stay private.
- Both variants passed 90 targeted diagnostic JVM tests each, zero failures/errors/skips; device runtime is still pending.
### S12 DNS topology and persistence configuration checkpoint
- Added a generated-config suite for FakeIP v4/v6 ranges and A/AAAA routing, DNS and FakeIP cache persistence flags, hosts preferred-by routing, and DNS group topology with one/two fixed HTTPS resolver fixtures. No arbitrary DNS addresses are imported and no requests are issued.
- Typed boolean overlays expose hosts, FakeIP AAAA disable and a bounded single/pair DNS fixture. The structural assertions reject missing/malformed records, duplicate tags, dangling or repeated group members and incorrect rule parameters; malformed evidence cannot pass a negative assertion.
- Both OSS and F-Droid passed 94 targeted diagnostic JVM tests each, zero failures/errors/skips. These verify configuration projection only, not persistence across an actual restart, upstream DNS routing or leak prevention.
### S12 user-operated core restart observation checkpoint
- Added an opt-in live scenario that verifies baseline VPN HTTPS, observes an ordinary reconnect within 60 seconds, requires a distinct native core instance and two seconds of stable verified VPN context, then verifies HTTPS again. The same selected/running profile ID and unchanged saved-profile content stamp are checked; any conflicting mode or profile is inconclusive. A network loss alone is not a restart.
- No service control, automatic restore, profile mutation or protection bypass is issued. The scenario does not verify the old core's native resource release, global/group configuration identity or DNS leak prevention. Core/VPN process death can still interrupt the report.
- Both variants passed 97 targeted diagnostic JVM tests each, zero failures/errors/skips. Actual device behavior remains pending.
### S12 synthetic transport policy and cancellation checkpoint
- Added allowlisted synthetic Direct, SOCKS4 TCP-only and SOCKS5 UDP-capable configuration fixtures using documentation-range addresses. Matrix cases reset to Direct; imported scenarios cannot supply arbitrary endpoints or initiate traffic.
- Added configuration assertions for Fast Fail TCP lookahead and unqualified QUIC rejection, six MASQUE builder policy cases, and native synthetic route assertions for TCP-only versus UDP-capable default and explicit routes. These establish builder/rule behavior only, not negotiated MASQUE or device QUIC behavior.
- A cancellation received during a synchronous live probe now produces CANCELLED rather than PASS while preserving traffic-attempt evidence.
- Both OSS and F-Droid passed 102 targeted diagnostic JVM tests each, zero failures/errors/skips. The user-operated Android verification sequence and remaining gates are documented in S12-DEVICE-PLAN.md.

### S12 full Android regression and packaging checkpoint (2026-12-27)
- Code checkpoint: 4f4c47b5 on fix/routing-app-proxy. Full OSS and F-Droid JVM regression passed: 129 suites, 757 tests, including 102 diagnostic tests per variant; zero failures, errors and skips. Both debug assemble tasks succeeded. All eight ABI/universal APKs passed Android build-tools 35.0.1 zipalign -c -P 16 4. This is packaging alignment evidence, not 16 KiB device runtime evidence.
- APK outputs: app/build/outputs/apk/oss/debug and app/build/outputs/apk/fdroid/debug. Version 3.0.4. No installation or live traffic performed.
- Existing V4WarCore.aar SHA-256 remains 9082CA1DBEDB33EEB38BBF36F166AF40B91A9C093F94735695D67E70BC46BF60. Existing core checkout 77c461f differs from recorded parent gitlink 23178edf34360be705dfc4a647d11186277d30f1; deliberately preserved. This mismatch remains a release reproducibility blocker.
- Kotlin daemon startup was retried and sequential Gradle execution succeeded; Gradle 9 compatibility deprecation warnings remain. No build configuration or core dependency was changed. C10, real service ownership/recovery, leak/failover/negotiation and real-device validation remain open. See S12-DEVICE-PLAN.md for the next stage.

#### Verified APK SHA-256 values
- V4War-3.0.4-arm64-v8a-debug.apk: 7CD37AE67A3F9E30CD07B69707CD8DD6867AF6FB7AFE383F70AFC1C3B8EA35AE
- V4War-3.0.4-armeabi-v7a-debug.apk: D9D25CEF0E9A4B9B0970DFE810F6C607031A3FBD5865E3708287B1CC541CE25B
- V4War-3.0.4-universal-debug.apk: AEF9BF3B301A749A05AE47A30D304F41A664DE3BD57C8D8BC6B86F2EF4561720
- V4War-3.0.4-x86_64-debug.apk: ABF29C80AEC5A9DF73F648E4B398CE7ACB7BAED92C1FE6F848414C28DE1D9CA2
- V4War-3.0.4-fdroid-arm64-v8a-debug.apk: 94EE4ABB0FB534D5653EF26E1321E0CA95986E0501EC7BD9C39D4927F2E757D7
- V4War-3.0.4-fdroid-armeabi-v7a-debug.apk: F6251C985976D1C45B1FDFFD559271C9D01A38EBD53EA94E90772FB853063DDB
- V4War-3.0.4-fdroid-universal-debug.apk: 0B45ECCF2CFF2AC2304697D9BAB13353C5344BACB4EB05F3E4B832C42440F363
- V4War-3.0.4-fdroid-x86_64-debug.apk: 1267ED338F87324559D3831866B0D824C92C427B233DD874EB96F0916DA91A94

### S12 reliability checkpoint — 2026-12-27

- Revalidated Android HEAD 00cd3bf4, local Lite Core 77c461f, parent gitlink 23178edf, AAR/schema digests and sing-box e2d033cac test-only diff. Declared RC8 replacement remains behind local RC11 AAR source. See S12-DIAGNOSTICS-AUDIT.md for the 30-scenario inventory and S12-KNOWN-ISSUES.md for release blockers.
- Smart Connect health now associates its snapshot with the exact running native box; samples older than 15 seconds and startup/probing/suspended states cannot pass. Log distinguishes built count from persisted ranked pool count. Root cause of historical BLOCKED still requires synchronized device evidence.
- DNS transport now reports safe error stage and reason for connection/TLS/HTTP/body failures. TLS identity verification unchanged. HTTP/3 engine cleanup handles LinkageError; incompatible manual/matrix plans show a persistent dialog with selected names. Turkish and English Smart Connect labels aligned.
- Fresh source regression: OSS 757/757 and F-Droid 757/757 (129 suites, 102 diagnostics tests per variant; zero failures/errors/skips). Initial APK assembly failed due to missing Windows NDK host environment; repeated assemble with invocation-local HOST_OS=windows and OS=Windows_NT succeeded. Eight debug APKs passed `zipalign -c -P 16 4`. AAR and schema unchanged.
- ADB phone later connected: API 33 arm64-v8a, debug package/version/code verified, installed previous APK backed up, SHA256 signing certificates matched. With explicit user confirmation that VPN was stopped, `adb install -r` succeeded for OSS arm64 APK SHA256 ECBC1AAD3D101394C839C4657D0B3F74D72EF7A18C59C4C06EBC59AF6D8CC2F0. No profile/settings changes or uninstall. Smart Connect live result pending.

### Second runtime checkpoint

- Android device reproduced native phase/state mismatch on first updated APK, then second APK verified 65/65 active and health PASS (1 ms, recent URL history) on API 33. Native URLTest `idle`/`alive` normalized with completed-round and positive-measurement evidence. Tests reject unmeasured/old member health. Bounded 6-second wait for transitional sample, cancellable. UI maintains control positions, shows status totals, evidence breakdown and single-check details inline. Passive scope text corrected.
- OSS and F-Droid full regression 758/758 each, including 103 diagnostic tests each. 8/8 APK ZIP align passed. New device APK signature matched, install-r and same profile reconnect verified with user consent. Refer to S12-DEVICE-RESULTS.md for report names. DoT/DoH now both classified as TLS_HANDSHAKE_FAILED; exact cause pending. CPU 224s history returned PASS, fresh timed observation still pending. C10 remains open.

### Smart Connect explicit member selection follow-up

The user wants a small automatic-mode reproduction pool drawn from the existing groups rather than a temporary manual pin. Added an optional local profile-ID membership restriction, exposed directly below the group picker in Smart Connect settings as `Profil seç` / `Select profiles`. The list shows display name/type and group; choose an exact subset or `Tümünü kullan` to keep tracking every eligible group member. Existing profiles without `included_profile_ids` retain group-wide behavior. The same restriction applies to generated URLTest members, ranking and manual check plans; if every explicit ID disappears, the plan becomes invalid rather than expanding to all profiles. The original Smart Connect was returned to automatic mode before this change. No C10 root cause claim.

## Stabilization checkpoint

- The test picker explains compatibility and offers a compatible selection. A mixed plan gets a review with runnable and excluded counts. Excluded rows retain their reason and status in the report. Start, progress and results appear before the detailed plan list on small screens.
- Historical resource summaries and fresh measurement have separate entries. The fresh scenario samples at least 30 seconds of CPU, core-reported memory and traffic counters from the same live core. Stale samples, core restarts and incomplete windows cannot pass. The observation sends no test traffic.
- DoT and DoH can report more specific TLS peer, certificate, EOF, protocol and socket failures. An invalid HTTP status or content type in DoH is a failed protocol check. The previous physical-device DoT/DoH failures still need a retest.
- Automatic Smart Connect exposes the relationship between its current TCP member and estimated UDP candidate. Actual per-flow routing and Brave HTTP/3 negotiation remain separate acceptance checks for C10.
- Reproduced native faults have regression fixes. Xray `29f7979e` uses the supplied DNS client on fallback and `714999a5` fixes a separate race in the test fixture. Lite Core `3847d2a` guards shared DNS transport access, backs off after failed DNS queries, and returns a controlled route diagnostic error when no default outbound exists.
- Built a local native AAR candidate from Lite Core `3847d2a`, Xray `714999a5` and sing-box `e2d033cac`. SHA-256 `0177E85BB652C7F9FF7EC25A5AFEE6B98DB3654196253D8515178E4EC6252C5A`. All three ABI libraries have 16 KiB ELF LOAD alignment and the schema digest matches. The standard debug APKs still use the tracked AAR. Physical-device runtime, tracked pin alignment and release reproducibility are open.

## Exact-version local native candidate

- Exported Lite Core `c614c59` from Git. The exported module pins sing-box `ea13aa8208b5` and Xray `f8a55f90fc4b` as Go module versions resolved from local Git commits. Tests and the AAR build ran with `GOWORK=off` and `GOPROXY=off` after filling the module cache. `go mod verify` passed.
- Candidate `app/build/s12-native-candidate-3847d2a/pin-preflight/dist/V4WarCore.aar` has SHA-256 `53A63A53C61ABB29A6EF94E52BD1ACCE5CB474035E5B1344450EB1DC2C783B3F`. It contains `classes.jar` and 16 KiB-aligned ELF LOAD segments for arm64-v8a, armeabi-v7a and x86_64. The generated schema retains SHA-256 `3010B7044C69ED64981D14A37990B75BF321608FDD0D69A64DDEA04BFD2B12C4`.
- The candidate was built from a clean source export with a temporary module file. The tracked module pins, Android core gitlink and bundled AAR still refer to their prior revisions. Remote reproducibility and APK/device acceptance stay open.

- Membership picker final Android regression: both OSS and F-Droid 760/760 JVM tests, 129 suites, 103 diagnostics each, zero fail/error/skip. Eight APKs passed `zipalign -c -P 16 4`. Two additional tests cover exact automatic pool generation, JSON round-trip, manual test scope, and prevention of implicit group expansion after selected members disappear. Debug APK installed with matching existing signature/package and backup. Device editor displayed 65 individual profile choices and selection count (1/65 observed). User is creating a new test selector.
