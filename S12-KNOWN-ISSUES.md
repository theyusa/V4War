# S12 Known Issues

| Priority | Issue | Current evidence | Completion condition |
|---|---|---|---|
| P0 | Smart Connect health BLOCKED while UI apparently active | Historical screenshot/report not simultaneous. Current source confirms asynchronous runtime attachment and sample collection; exact core matching and stale sample rejection added. | Same-time device UI and diagnostic evidence; verify selected-but-disconnected, startup, probing and healthy phases. |
| P0 | C10 Brave ERR_QUIC_PROTOCOL_ERROR | Historical Direct/individual VLESS work, some Smart Connect members fail. HTTP health does not prove UDP/QUIC. | Same profile standalone and inside Smart Connect A/B, outbound/bridge identification, actual response or fallback evidence, regression and device retest. |
| P1 | DoT/DoH INCONCLUSIVE | Historical failures on Direct and VLESS. Stage-specific, sanitized messages added. | Device reproduction with new reason and independent endpoint control. |
| P1 | Incompatible selections and short result visibility | Conflicting plan dialog now lists selected tests; state retains finished report. | Device UI check, planning by current prerequisites, status/evidence totals, no silent skips. |
| P1 | Android API 33 HTTP/3 | Platform engine uses API 35+. | Evaluate existing native QUIC backend, real TUN attribution, negotiated H3 and fallback proof. |
| P2 | Large profile pool | Bounded 2–8 HTTPS matrix only. | Consented protocol-specific, correctly attributed, cancellable tests of 65 members, with rate limits and leases. |
| P2 | Session ownership and restoration | Journal and fake rollback tests exist; production adapter incomplete. | Verify service ownership/restore and crash behavior before enabling temporary service changes. |
| P2 | Native audit and alignment | RC8 pin with RC11 wireguard; local AAR built from different source. CR-01 unlocked resolver transport and CR-03 unchecked route walker branches confirmed by source. CR-06 notification lifecycle race confirmed. | Reproduce, fix and test individual findings, align pins, rebuild native artifacts reproducibly. |
| P3 | 16 KiB runtime and Go full platform coverage | Historic alignment passes; Go platform limitations documented. | Device runtime and supported-platform full suites. |

No device was connected during initial checkpoint; runtime items remain pending. Existing profile data remains untouched.
