# S12 Diagnostics Reliability Audit — 2026-12-27

Status: incremental audit, S12 open. The inventory covers all 31 built-in scenario IDs. Each row describes the current acceptance boundary at scenario level. Previous physical-device observations are summarized in S12-DEVICE-RESULTS.md.

## Baseline and data flow

- Android `fix/routing-app-proxy`, HEAD `00cd3bf4`; application checkpoint `4f4c47b5`. Parent points to core `23178edf`, local core HEAD `77c461f`; existing modified gitlink preserved.
- AAR SHA256 `9082CA1DBEDB33EEB38BBF36F166AF40B91A9C093F94735695D67E70BC46BF60`; schema SHA256 `3010B7044C69ED64981D14A37990B75BF321608FDD0D69A64DDEA04BFD2B12C4` verified. Fork `e2d033cac` changes just `transport/masque/tunnel_version_lx_test.go`.
- Core go.mod still replaces sing-box with RC8 `13e3f73ad545` and wireguard-go with `39a5e884ae60`. AAR production source checkpoint differs from declared pin. Resolve dependency provenance before release. Do not automatically advance parent gitlink.
- Previous regression 757 JVM tests per variant including 102 diagnostics, eight aligned APKs, as recorded in STABILIZATION.md. Native full race run has platform-blocked packages; no 16 KiB runtime certification.
- Android ADB returned no attached device in this session. No installations, profile selection or user-setting mutation.
- Main-process AutomatedDiagnosticsPanel → AutomatedDiagnosticsController → CoreServiceClient bind → ICoreService.runDiagnosticScenario in `:bg` → AutomatedDiagnostics token gate and live journal guard → DiagnosticScenarioRunner → immutable generated fixtures or concrete background probes → gomobile Mobile APIs or Android Network sockets. The JSON result returns through AIDL and is retained in the main-process controller. VPN and CoreService both use `:bg`; UI receives selector callbacks and may display older state. BoxInstance attaches CoreRuntime only after successful native box.start; detaches before close. ProxyInstance calls AutoSelectorRuntime.onStarted afterward; monitor attachment and first sample are asynchronous. Same process is established by manifest, not evidence that snapshots were simultaneous.

## Registry inventory

Evidence abbreviations: CFG = CONFIGURATION, LOCAL = LOCAL_RUNTIME, DEVICE = DEVICE_STATE, VPN = VPN_TRAFFIC, EXT = EXTERNAL_NETWORK, DNS = DNS_RESOLUTION. All live Android sockets originate from V4War UID; native isolated test traffic uses the app background process UID. Neither establishes Brave's UID routing. J = prior JVM coverage, D = device outcome cited in brief; pending means no matching observed runtime result supplied.

| Test ID | Visible test / feature | Evidence | Preconditions | Expected behavior / actual scope | False PASS / false FAIL risks and limitation | Required follow-up | Automated | Device |
|---|---|---|---|---|---|---|---|---|
| fast-fail-config | Fast Fail configuration | CFG | synthetic Direct | generated flags match overlay | no packets, no fallback latency; malformed fields | negative config fixtures | J | historical PASS |
| transport-policy-config | Fast Fail, QUIC and MASQUE policy | CFG | generated fixtures | QUIC rejection and MASQUE H2/H3 settings | no QUIC negotiation or UDP response | C10 live A/B | J | historical PASS |
| dns-cache-config | DNS cache configuration | CFG | synthetic Direct | cache flags and capacity | no cache hit or persistence test | runtime cache faults | J | historical PASS |
| dns-topology-config | DNS topology and persistence | CFG | synthetic Direct | generated server and routing structures | no upstream identity, malformed evidence | live upstream/cache proof | J | historical PASS |
| app-proxy-config | App proxy configuration | CFG | synthetic packages | exact package lists | actual Android UID policy unverified | independent UID instrumentation | J | historical PASS |
| tun-config | TUN configuration | CFG | synthetic Direct | generated stack, MTU and proxy flags | OS can differ, no TUN traffic | Android builder/packet evidence | J | historical PASS |
| core-generated | Native core configuration | LOCAL | JNI available | accepts private generated config | accept does not establish start or connectivity | native negative and lifecycle tests | J | historical PASS |
| route-metadata | Native IP, port and app routing | LOCAL | stripped native route walker | synthetic metadata resolves expected tag/action | simulated package/protocol, no traffic | real route attribution | J | historical PASS |
| quic-policy-route | Native QUIC policy and explicit route precedence | LOCAL | stripped route fixture | synthetic QUIC policy precedence | no response, sniff or fallback behavior | C10 actual UDP and QUIC | J | historical PASS |
| route-walk | Native route precedence | LOCAL | stripped native walker | expected route action | runtime rules and real metadata can differ | negative route/no-default fixture | J | historical PASS |
| device-vpn-state | Android VPN and core state | DEVICE | running VPN | stable verified owner/core observation | stale or concurrent lifecycle state | synchronized generation proof | J | historical PASS |
| resource-history | Recent resource and traffic trends | DEVICE | recent continuous samples | reports aggregate CPU/PSS/traffic | no leak threshold, insufficient history | long-running baselines | J | PASS/INCONCLUSIVE |
| resource-timed | Fresh resource and traffic observation | DEVICE | same running core and at least 30 seconds of new samples | passive CPU, core-reported memory and traffic trends | rejects stale, interrupted or incomplete capture | physical-device duration and repeated teardown baseline | J | JVM regression |
| selector-health | Smart Connect pool and active member health | DEVICE | running selector ready recent sample | active member in healthy sampled state | stale snapshot or attachment race, HTTP health != UDP | exact box association and freshness, device repro | J | BLOCKED/INCONCLUSIVE |
| device-resources | Background process resource sample | DEVICE | stable running core | measures process CPU/PSS | single sample; main process absent | repeated total process/native measurement | J | historical PASS |
| core-restart | VPN core restart observation | VPN | user restarts same profile | new instance and HTTPS after restart | manual interval not recovery latency, old resources unknown | lifecycle cleanup evidence | J | historical PASS |
| selector-transition | VPN Smart Connect member transition | VPN | ready selector, two members, no balance | HTTPS before/after observed member change | no per-flow outbound attribution or automatic failover | pinned A/B and tag evidence | J | pending |
| network-recovery | VPN network transition recovery | VPN | active VPN, manual network switch | observed transition and HTTPS | total duration includes user action | separate recovery latency | J | historical PASS |
| vpn-http3 | VPN HTTP/3 and TCP fallback | VPN | Android 15+ backend, VPN | 204 and negotiated H3 | endpoint/backend availability, no per-member attribution | API 33 native TUN backend evaluation | J | blocked on API 33 |
| vpn-https | Active VPN HTTPS | VPN | verified VPN network | bound HTTPS response | routing may choose direct or another member | actual flow attribution | J | historical PASS |
| vpn-dns-transport-udp | VPN UDP DNS | DNS | VPN network, fixed Google resolver | validated transaction and matching A response | DNS interception possible; endpoint/firewall dependency | attribution + alternate controlled endpoint | J | historical PASS |
| vpn-dns-transport-tcp | VPN TCP DNS | DNS | VPN network | matching framed answer | intercepted resolver, endpoint unavailable | upstream/flow attribution | J | historical PASS |
| vpn-dns-transport-dot | VPN DNS over TLS | DNS | VPN/TCP 853, trusted TLS | validated TLS and DNS response | generalized exceptions, public endpoint policy | classified failure stage, synchronized repeat | J | INCONCLUSIVE |
| vpn-dns-transport-doh | VPN DNS over HTTPS | DNS | VPN/TCP 443, trusted TLS | HTTP 200 MIME and validated DNS response | generalized errors; policy or TLS failure | classified stage, synchronized repeat | J | INCONCLUSIVE |
| vpn-dns-aaaa | VPN DNS AAAA resolution | DNS | Android resolver/VPN | matched AAAA result or warning | answer is not IPv6 connection; cache/endpoint dependent | actual IPv6 transfer | J | historical PASS |
| vpn-dns-a | VPN DNS A resolution | DNS | Android resolver/VPN | matched A result | upstream identity and leak unverified | resolver path evidence | J | historical PASS |
| direct-doq | Isolated Direct DNS over QUIC | DNS | VPN/core/kill switch off | isolated native explicit QUIC DNS lookup | not TUN; endpoint/backend dependency | validated device exchange | J | pending |
| direct-https | Isolated Direct HTTPS | EXT | VPN/core/kill switch off | isolated native Direct URL test | not Android VPN traffic | native status and timing evidence | J | pending |
| profile-matrix-https | Profile HTTPS comparison | EXT | 2–8 saved eligible profiles, VPN off, consent | sequential isolated profile URL tests | HTTPS only, no exact actual route or UDP proof | large bounded batch and protocol capability evidence | J | pending |
| selected-profile-https | Selected profile HTTPS | EXT | unchanged eligible profile, VPN off, consent | isolated generated profile URL test | chain and fallback attribution not proven | per-flow outbound proof | J | pending |
| current-outbound-https | Current core outbound HTTPS | EXT | active core | native outbound URL test | not Android TUN, selection may differ from UDP | tag and negotiated protocol evidence | J | historical PASS |

## Release-blocking investigations

1. Smart Connect: startup attachment race is confirmed by code; its relationship to historical 16ms BLOCKED is unverified. A fresh matching snapshot is required. Selector measuring/suspended/starting is inconclusive, not a successful connectivity verdict. Persisted ranked pool count and built member count are different fields; the log was relabeled. Actual eligible counts and self inclusion still need controlled verification.
2. C10: run same failing and working profiles individually and inside Smart Connect, same Wi-Fi, Brave URL and timestamp. Collect only redacted app traffic route/tag and UDP response evidence. HTTP URL health cannot show QUIC reachability. Confirm actual route for TCP and UDP, native vs Xray bridge, packet encoding, fallback and IPv6. No global QUIC or IPv6 disable. Pending device/controlled endpoint.
3. DoT/DoH: error classification added at socket/connect/TLS/HTTP stage without raw exception text. Root cause of previous failures remains pending device evidence.
4. UI: incompatible manual or matrix plans now use a persistent dialog naming selected scenarios. Existing report is retained in controller and available from Results after completion; user-reported disappearing window requires device reproduction. Automatic planning and category totals remain pending.
5. Capability matrix: extend incrementally only with bounded concurrency, consent, exact outbound evidence, timeout, resource leases and cleanup. Existing native test can establish isolated outbound behavior but not TUN/browser equivalence. Android API 33 HTTP/3 backend research pending.
6. Secondary audit is read-only historical evidence; revalidate each reported native and Android finding against the current revision before fixing. Prioritize SB-01, XR-01/02/03, CR-01/02/03/04/05/06, release reproducibility and diagnostic lifecycle. XR and sing-box dependency pins require aligned source and reproducible rebuild. No native changes in this checkpoint.

### Native selector status contract finding

`core/core/mobile/autoselector.go` reports URLTest `idle` or `probing`, member state `alive`, `dead` or `untested`. UI expects ready/ok. Actual phone returned starting/probing despite a running selector. Normalize `idle` to ready only after a completed, measured round, `alive` to ok; require a real positive and recent active-member measurement, bound waiting for transient samples to 6s, preserve exact running native identity. This does not establish UDP or QUIC support. Core does not populate LastSwitchMs in this bridge, so existing transition scenario still lacks a native timestamp. Planner excludes the selector's own ID and deduplicates members. `plan.build` can be filled from eligible candidates without a persisted ranking, explaining the misleading 65-of-0 message; actual pool membership count remains unverified.
