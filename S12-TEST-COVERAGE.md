# S12 Test Coverage

- Built-in coverage inventory is in S12-DIAGNOSTICS-AUDIT.md. It separates generated config, stripped native route checks, passive observations, VPN traffic, external probes and DNS resolution.
- Existing coverage checkpoint: 102 diagnostics JVM tests per variant within 757 total. Mock/native acceptance tests are not physical-device proof.
- Added negative assertions to DiagnosticRuntimeSummaryTest for ranking phase, unavailable/stale sample marker and starting phase. Exact native instance identity and Android elapsed-time behavior still require runtime verification.
- Existing DNS wire parser tests reject malformed answer, mismatched transaction/question, unrelated records and incomplete answers. New DoT/DoH stage classification must be exercised using controlled handshake, certificate, HTTP status/content type and transport failures.
- Pending fault injection: backend falsely returning successful attempt, actual outbound mismatch/direct fallback, API 33 H3 negotiation, profile or network change, Smart Connect process restart, rollback after process death, loopback/bridge UDP response, large-pool cancellation and lease cleanup. Some cancellation and fake journal tests already exist.
- Prior Go platform limitations and release reproducibility concerns recorded in STABILIZATION.md and S12-KNOWN-ISSUES.md.

## Current verification

Both complete JVM variants: 129 suites, 757 tests, 102 diagnostics tests, zero failed/error/skipped each. All eight debug APKs built and passed 16 KiB ZIP alignment. No native source or AAR changes. This establishes Android regression/packaging evidence; physical runtime results tracked separately.

Second checkpoint: full OSS and F-Droid 758 tests each, 103 diagnostics each, zero failures/errors/skips. Eight APK alignment checks passed. Native `idle`/`alive` normalization and missing/old active-member measurement negative tests verified. Actual Android 13 Smart Connect PASS on 65/65 pool, DoT and DoH TLS handshake failure stage confirmed, historical resource query 224s verified. C10/actual UDP route attribution open.

- Two additional Smart Connect membership regressions verify selected IDs constrain native generated automatic pool, legacy group-wide behavior, JSON round trip, manual check scope, no fallback to all members when explicit selection is empty or missing. Full OSS/F-Droid 760 tests each, no failures/errors/skips, 8/8 APK ZIP alignment. Device picker 1/65 observed on new debug APK.

- Stabilization checkpoint: 767 JVM tests per variant, including 110 diagnostic tests, covering plan exclusions, typed DNS transport errors, UDP candidate evidence and fresh resource sampling. Eight debug APKs passed 16 KiB ZIP alignment.
- Android 13 x86_64 emulator, VPN off: default local plan 10/10 tests and 85/85 assertions. Mixed plan 10 passed and one blocked due to Android API level, with the blocked HTTP/3 row recorded in the result. These runs did not invoke a live probe.
- Xray DNS regression 20 repetitions under the race detector. Xray transport and core race suites passed on Windows. Lite Core DNS and route regressions passed 20 repetitions under the race detector, and its Windows internal and mobile race suites passed with the candidate workspace. Candidate native ELF alignment verified for arm64-v8a, armeabi-v7a and x86_64.

- Subsequent native lifecycle checkpoint: reproduced the shared Xray socket settings race and passed the two egress tests 30 times with `-race`. The broader Xray transport race run still reports server TLS certificate refresh races in HTTPUpgrade, SplitHTTP and WebSocket. Lite Core internal and mobile packages passed with `-race`; the four protector tests passed 20 times. The Linux TUN constructor regression reproduced three open pipe descriptors and passed 30 times after keeping just the two caller-owned descriptors.
- SplitHTTP QUIC fixture `ef28d402` waits for server shutdown using a channel. The loopback test passed 10 times. A separate race rerun still reproduced the server TLS refresh race.

- Xray `18b9565e`: live file replacement rejects an incomplete certificate/key pair, publishes a valid replacement without changing in-use certificates or the input config, and verifies parallel CA-issued handshakes. Both regressions passed 10 times with `-race`. The HTTPUpgrade, SplitHTTP and WebSocket packages and the full transport/core race run passed after the TLS fix.
- Xray `f8a55f90`: loopback UDP close detaches the lifetime callback, owner cancellation closes open connections, and the redirect connection keeps its concrete type. The three tests passed 30 times with `-race`. This verifies cleanup of isolated probe sockets. It does not establish the cause of the physical-device 65-member memory retention.

- Exact-version native candidate APKs were built in an isolated export of Android `1aaf4a98` with the candidate AAR and generated schema. Both OSS and F-Droid passed 767 JVM tests each. All eight APKs passed package ID, debug-signature, ZIP alignment, packed native ELF alignment, and schema digest checks. Each packaged `libv4war.so` matched the candidate library after independently applying the NDK strip step. The OSS x86_64 APK installed and passed the Android 13 emulator's default local plan, 10 tests and 85 checks. APKs and checksums are in `app/build/p53/verified`. Physical-device runtime remains open.
