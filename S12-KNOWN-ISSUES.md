# S12 Known Issues

Status: active stabilization. Android checkpoint `94538d09` follows `bae74e74` (device-verified Smart Connect diagnostic correction) and `b9cfae0f` (probe classification and audit). No native source or AAR changes in these checkpoints. Existing parent core gitlink mismatch preserved.

| Priority | Issue | Current evidence | Completion condition |
|---|---|---|---|
| P0 verified | Smart Connect health incorrectly BLOCKED/INCONCLUSIVE | Actual device result isolated native `idle`/`alive` versus Android `ready`/`ok` mismatch. Exact running box, fresh sample, recent positive URL history and bounded readiness handling added. Android 13 65/65 health PASS and report saved. | Continue regression coverage for startup, suspension and process transitions; URL health is only URL evidence. |
| P0 | C10 Brave ERR_QUIC_PROTOCOL_ERROR | User identified HTTPUpgrade Trojan HC, automatic mode only; old 65-member gallery screenshot showed that selected member. New 2-member HC pool (sing-box and Xray) created using new member picker; user reports error currently absent. | Capture actual failing automatic case with TCP/UDP outbound selection/flow attribution and negotiated protocol; compare same target and same network, verify cause and fix. |
| P1 | DoT/DoH INCONCLUSIVE | Both short live attempts reproduced TLS_HANDSHAKE_FAILED, 18 and 32 ms, on Android 13. Classified reason/stage in JSON. | Distinguish handshake close/protocol/certificate/network causes using sanitized controlled comparison; verify genuine DoT/DoH success. |
| P1 partial | Incompatible plans and disappearing result controls | Conflict dialog lists names, steady button position and persistent inline status/evidence summary verified in current app. Individual profile membership picker verified 65 choices and 2-member native pool. | Automatic compatible plan preflight, grouped selection, recorded exclusions, localization of probe messages, user-visible verification of quick-run animation. |
| P1 | Android API 33 HTTP/3 | Platform engine requires API 35+. Go QUIC dependency exists, TUN-compatible backend remains unimplemented. | Scoped native/Android backend, negotiated H3 and fallback evidence, actual outbound/cross-UID attribution. |
| P2 | Large profile pool | Existing bounded HTTPS matrix only evaluates 2–8 profiles. New Smart Connect profile picker constrains automatic members, not a protocol test matrix. | Consented protocol-specific batch, rate limits, leases, cleanup, capability evidence for 65 members. |
| P2 | RAM and resource management | 65-member app combined PSS ~518–520 MiB in background samples; shortly after stopping VPN ~622 MiB with substantial foreground graphics. FDs dropped. New 2-member pool ~303–325 MiB in background samples. | Captured 17.8 → 47.5 → 42.8 MiB live Go heap and 223 → 2367 → 1647 goroutines across 2 → 65 → 2. Trace Xray pipes and HTTP pools through repeated teardown and a longer quiescence window. |
| P2 | Session ownership and restoration | Journal and fake rollback tests exist; production adapter incomplete. | Verify service ownership/restore and crash behavior before enabling temporary service changes. |
| P2 | Native audit and alignment | RC8 pin with RC11 wireguard; local AAR built from different source. CR-01 unlocked resolver transport and CR-03 unchecked route walker branches confirmed by source. CR-06 notification lifecycle race confirmed. | Reproduce and independently fix high-priority SB, XR, CR findings from supplied audit; align pins, rebuild native artifacts reproducibly and validate both variants. |
| P2 | Log/report privacy | Structured diagnostic aggregate reports verified on device; general LogRedactor best-effort keys/IP/URL redaction and configurable log export present. Profile name/bracket/tag redaction gap and destination hiding defaults still need focused verification. | Tests for profile names/tags, credentials, IPs, URLs and actual export options; default safe export. |
| P3 | 16 KiB runtime and Go full platform coverage | 760/760 JVM unit tests each OSS/F-Droid, 8/8 APK alignment. Historic Go platform limitations documented. | Real 16 KiB device runtime and supported-platform native full suites, race tests and release reproducibility. |

## Order of remaining work

1. Follow up the verified residual Go resources after 65 → 2 using Xray bridge and HTTP pool lifecycle regression tests.
2. Reproduce automatic C10 with a small selected pool without pinning. Expose TCP/UDP candidate relation and backend/actual flow evidence. Find and test the root cause before changing routing policies.
3. Complete diagnostics reason taxonomy, fresh timed resource measurement, automatic plan and scoped protocol backend.
4. Independent native audit remediation, native artifact regeneration only with verified source, dependency pins, ABI and schema consistency.
5. Final JVM/native/runtime and release checks, with device data preserved.
