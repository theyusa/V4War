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
