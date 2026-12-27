# S12 Device Results

## Current checkpoint — 2026-12-27

ADB daemon started and `adb devices -l` returned an empty device list. No new device result, installation, user profile modification or traffic capture. Earlier diagnostic report filenames and outcomes are supplied by the user in the stabilization brief; the original files were not inspected in this checkpoint. Prior runs should be correlated by report timestamp before combining observations.

| Historical configuration | Observed outcome from supplied brief | Remaining limitation |
|---|---|---|
| Generated/native fixtures | 10/10 scenarios, 85/85 checks | configuration / local runtime only |
| VPN off | 86 successful assertions, 3 BLOCKED | missing VPN prerequisites |
| Direct VPN | 19 PASS, 2 INCONCLUSIVE, 94/96 checks | DoT and DoH unexplained |
| VLESS VPN | 18 PASS, 3 INCONCLUSIVE, 93/96 checks | DoT/DoH and resource history |
| Wi-Fi → mobile | VPN HTTPS after transition | 9067 ms includes manual action |
| Same VLESS restart | new instance and HTTPS | 11486 ms includes manual action; cleanup not proven |
| Smart Connect | first health INCONCLUSIVE, later 16 ms BLOCKED | no synchronized UI/runtime evidence |
| Brave with Smart Connect | some members fail with C10 QUIC error | same-profile standalone A/B not completed |

## Next controlled session

Use debug APK and existing profiles. First preserve current selected/running profile and VPN settings. Use current Wi-Fi and active Smart Connect with ordinary application UI. Choose only Smart Connect pool and active member health; observe its phase and capture a timestamped report together with current Smart Connect UI. If recent sample unavailable, wait for normal probing to settle, then repeat once. Do not start bulk live tests without consent. Follow C10 A/B and DoT/DoH classification with same profile and network. Do not change VPN/kill switch automatically.

## Current checkpoint build and install

Both full Android JVM variants passed 757/757 (129 suites, 102 diagnostics tests each). Both APK assemblies passed after setting HOST_OS=windows, OS=Windows_NT for the invocation. Eight APKs passed ZIP alignment. Phone later connected, `a63fe691` (API 33, arm64-v8a); the existing and replacement debug APK certificates matched. Backup `app/build/diagnostics-device-backup/installed-debug-20261227-201959.apk` retained. User confirmed VPN stopped; replacement `adb install -r` succeeded. APK SHA256 ECBC1AAD3D101394C839C4657D0B3F74D72EF7A18C59C4C06EBC59AF6D8CC2F0. Runtime test results still pending.

## Historical artifacts recovered from connected phone

Nine requested `automated-diagnostics-*.json` reports were copied from Download into `app/build/diagnostics-device-backup/reports` for local analysis. All scenario outcomes match the supplied historical summary. The three DoT failures lasted 9, 22 and 17 ms, and the three DoH failures 28, 18 and 27 ms. These are quick failures, not evidence of a 5–8 second network timeout. The previous Smart Connect 16 ms report contains a single zero-ms BLOCKED assertion and the earlier Smart Connect report contains a 1 ms INCONCLUSIVE assertion. Historical reports do not include the same-time core/selector identities needed to determine the exact cause. No raw profile information from the device is included here.

## Live Smart Connect reproduction on the first updated debug APK

At approximately 20:22 local device time, Android 13 screenshot showed VPN active and the single Smart Connect health scenario completed 0/1. Opening Test sonuçlarını görüntüle displayed `INCONCLUSIVE`, 0 ms, `Smart Connect core is starting or probing`. The card retained the report, while the user observed a short start/stop layout flash. Screenshots are stored locally in the build diagnostics backup, no profile names in the diagnostic result.

Source review established a concrete contract mismatch: Lite Core `mobile/autoselector.go:newURLTestAutoSelectorStatus` emits `idle` between probe runs and `alive` for successful member history. Android `DiagnosticRuntimeSummary` required `ready` and `AutoSelectorStatus.Member.isUsable` required `ok` or `degraded`; therefore the native healthy idle state could never pass this gate. The same inconsistency affected selector transition prerequisites. Native status also omits LastSwitchMs, so transition-time attribution remains pending. A Kotlin normalization and matching-evidence regression are being verified; no native code or profile configuration changes required for this mismatch.

`AutoSelectorPlanner.eligibleMembers` explicitly excludes the selector's own profile ID and `Tracked` deduplicates member IDs across groups. `plan()` can build directly from eligible members even if the persisted `selector.pool` list is empty, especially when all eligible members fit the build limit (ranking not required). This explains how the historical log could show 65 built and 0 cached-ranked members. Actual 65 member identities have not been exported or counted manually.

## Second Smart Connect checkpoint on device — successful

After verifying both new APK signing certificates matched, user authorized stopping VPN, applying replacement, and reconnecting same Smart Connect profile. Previous installed APK saved to `app/build/diagnostics-device-backup/installed-debug-20261227-203122.apk`; replacement OSS arm64 SHA256 `DA4FEDBB3159AB1EDEAE384DD7DA465A2C5DC1B2B44075B414C20BA74A907413`. `adb install -r` succeeded. Same selected profile displayed Smart Connect, connected and 65/65 active. Within the same observation session the new diagnostic returned PASS (1 ms), 65 measured, 65 alive, 65 qualified, no in-flight/unmeasured/cooldown/suspect members and positive age 152916 ms. Report `automated-diagnostics-1798392824870.json` copied locally. This directly validates the corrected health contract on Android 13, not UDP/browser behavior. The new card kept status/reason visible inline.

Before the second update, consented DoT/DoH tests with current Smart Connect both attempted traffic and returned TLS_HANDSHAKE_FAILED at TLS_HANDSHAKE (18 ms and 32 ms). Report `automated-diagnostics-1798392520230.json` copied. Exact TLS failure cause remains unproven.

Resource history on same connected profile: report `automated-diagnostics-1798392898398.json`, PASS in 1 ms, summarizing 224 s of existing continuous samples, CPU mean 0.7%, peak PSS 403.3 MiB, delta +101.6 MiB, combined traffic 1.9 KiB/s. This is a passive history query, not a fresh five-minute capture; no memory-leak conclusion. User confirmed they expected a timed measurement, so a clearly labeled fresh observation workflow is a remaining feature.

User identified a Trojan HTTPUpgrade HC member that fails Brave QUIC when automatically chosen in Smart Connect but works as an individually connected profile. Need precisely attributed comparison; Smart Connect URLTest may select TCP and UDP separately. No root cause of C10 claimed yet.

### Automatic C10 reproduction preparation

The user clarified the known HTTPUpgrade Trojan HC issue occurs specifically under automatic selection. The manual pin control was stopped before browser traffic testing and explicitly reverted with the normal `Otomatiğe dön` action; UI confirmed 65/65 responding and no manual-pin indicator. No standalone profile was selected. Added individual member selection to the Smart Connect editor so a new temporary selector can be composed from only suspected profiles without modifying the original profile or using manual pinning. Actual automatic TCP/UDP selection and browser error still need device evidence.

### Membership APK and initial RAM measurements

Final both Android variants 760/760 successful (129 suites, 103 diagnostics each), 8/8 APK alignment. Third debug APK SHA256 `2D388B9018471C9B04ACB48FE3216925AE5E7607033417CFED7BC1EE089231B6`, previous APK backed up to `app/build/diagnostics-device-backup/installed-debug-20261227-205036.apk`. Same certificate/package confirmed and install-r succeeded with user permission. New editor displayed `Profil seç (1/65)` with all 65 available profile entries and selectable count. User handles test profile configuration; no user profile was created/deleted by agent.

User reported RAM increasing from about 400 MB historically to peaks around 600 MB. Device ADB PSS samples were captured per process (KiB converted to MiB). Raw aggregate metrics are stored locally in `app/build/diagnostics-device-backup/memory-samples.jsonl`.

| State | Main PSS MiB | Background PSS MiB | Total PSS MiB | BG FD count | Notes |
|---|---:|---:|---:|---:|---|
| Original 65-member automatic, sample 1 | 139.8 | 380.5 | 520.3 | 472 | BG Private Other 253.8 MiB, 55 threads |
| Original 65-member automatic, sample 2 | 137.4 | 380.7 | 518.0 | 512 | BG PSS stable over 35s, FD count varied |
| Shortly after VPN stop, original process alive | 243.4 | 378.7 | 622.1 | 267 | Main foreground graphics rose to 81.1 MiB; BG allocation retained immediately after stop |
| Fresh process after APK update, VPN off | 198.1 | 146.6 | 344.7 | 113 | Main graphics 79.6 MiB, initial fresh bg |

The 622 MiB foreground sample includes substantial main-process graphics and a recently stopped core process. FD count dropped considerably after stop, but PSS did not decrease immediately. Cannot infer leak from these samples. Capture Go heap/metrics and repeated stop/restart measurements with consistent foreground state, pool size and traffic. Do not assume private-other PSS is all Go heap or RSS/PSS are interchangeable.

User displayed a historical gallery screenshot of the original 65-member automatic Smart Connect: HTTPUpgrade Trojan HC was the traffic-carrying member, 65/65 answered, no manual pin indicator. The phone UI was Gallery, not a simultaneous live selector screenshot. Current app log showed a newly generated two-member pool. User reported the error seems absent now. This is an important controlled comparison but does not prove H3 negotiation or C10 resolution. On the current 2-member pool, ADB samples totaled 325.2 MiB and 303.4 MiB PSS (background 203.2 MiB and 183.1 MiB respectively); pool size confirmed by app startup log, not the historical screenshot. Original 65-member snapshots were ~518–520 MiB combined. Memory-causality/cleanup and Go allocation profiling remain pending.

### Go heap and lifecycle comparison

Three foreground 30-second performance captures succeeded with trace, contention and app logs disabled. Same installed APK and app PIDs, HC (2) → oto (65) → HC (2); ordinary profile switch and automatic mode restored. Go runtime end metrics:

| Pool | Live Go heap MiB | Goroutines | Released Go heap MiB |
|---|---:|---:|---:|
| HC before large pool | 17.8 | 223 | 28.7 |
| oto 65 | 47.5 | 2367 | 36.4 |
| HC after returning | 42.8 | 1647 | 71.0 |

Large-pool goroutine profile includes 712 Xray pipe reads and 348 net/http persistent connection read loops (overlapping cumulative stack counts). After return, 456 background FDs vs 389 before the large pool, down from 596. Combined PSS measured 394.0, 469.4 and 522.1 MiB respectively after each profile at varying UI/traffic moments. `dumpsys` missed bg PSS in two transient samples, which were discarded. The final Go live heap and goroutine counts demonstrate retained resources at the observed moment, but do not establish permanent growth or identify the ownership bug. The source-verified Xray retained cancellation callback (XR-03), pooled HTTP transport lifecycle and Xray pipe teardown are concrete follow-up targets. No crypto or transport defaults altered. Capture archives kept locally under the ignored build diagnostics folder.
