# Verification

| Layer | Result |
| --- | --- |
| Profile parser and version handling | 27 JVM assertions passed, covering supported link forms, malformed inputs, SSH pin enforcement, the restricted inline OpenVPN importer, and version ordering. |
| Config acceptance | Eight app-generated fixture configs were accepted by the exact published sing-box 1.14.9 Linux executable. Upstream syntax was also checked in 16 separate protocol fixtures, including OpenVPN. |
| Data transport in the pinned core | A Linux loopback platform-stub harness transferred exact expected HTTP bytes through VLESS and VMess on plain TCP and TLS/WebSocket, mutual-TLS OpenVPN over UDP and TCP, host-key-pinned SSH with password and private key, TLS Trojan, and Shadowsocks. A wrong SSH pin was refused. This is not a test of Android VPN routing. |
| Android build | App source compiled against API 35 and the generated libbox bindings. A local QA APK with ARM64 and x86‑64 libraries passed Android v2/v3 signature checks. A disposable test key was used; this APK is not a distributable update channel. |
| Native Android UI | [Android 11 emulator run](https://github.com/kavianpcx/EmberRoute/actions/runs/48874355334) installed the QA APK and opened the real home screen. The README uses that screenshot. |\n| Android end-to-end | Not yet certified across protocols, Android versions, device architectures, DNS, interface changes, and disconnect. No public binary is being promoted on the basis of the core fixtures. |

To repeat the parser tests, set `EMBER_JSON_JAR` to an org.json JVM JAR and run `scripts/test-profiles.sh`. Also set `EMBER_SING_BOX` to a verified 1.14.9 executable to check the generated fixture configs. Test configs are synthetic and are not service addresses.
