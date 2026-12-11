# EmberRoute Desktop — development preview

Start/stop a real sing-box-managed **local SOCKS5 proxy**. This is not a system-wide VPN, installer, or published Windows/macOS application. Apps must be configured individually. No elevation, operating-system proxy changes, or bundled servers. Closing/crashing the launcher forcibly may leave a running child; use **Stop** before closing. No profile is saved by the UI. A restricted temporary file stores the running configuration until stop, exit, or a startup error. If the launcher is killed abruptly, remove its `emberroute-profile-*` temporary directory after the correct child has stopped.

1. Install Go 1.24 or newer. From this directory, build with `go build -buildvcs=false -trimpath -o EmberRoute` (on Windows, use `-o EmberRoute.exe`).
2. Download your OS/architecture archive from the [pinned sing-box 1.14.9 release](https://github.com/SagerNet/sing-box/releases/tag/v1.14.9). **Keep it compressed**. The launcher checks its exact pinned SHA-256 before using it. It does not auto-download software.
3. Run `./EmberRoute -engine-archive /path/to/official-archive` (`./EmberRoute.exe` in Windows PowerShell). Open the address printed in the terminal.
4. Paste one sing-box outbound or OpenVPN endpoint JSON object. Start, then configure another app to use the displayed SOCKS settings. Click **Stop** when done.

This preview accepts the Android starter's equivalent individual JSON objects for VLESS, VMess, Trojan, Shadowsocks, pinned SSH, and TLS OpenVPN. Share-link and .ovpn file parsing are Android-only for now. JSON connections require the core and service-side configuration; an accepted configuration is not proof of traffic. Local authentication limits access to the named SOCKS session. DNS or traffic from other apps is not protected by this preview; there is no TUN, kill switch, always-on mode, automatic fallback, auto-updater, or device/OS parity claim.

## QA before offering a package

- Unit tests: `go test -v`.
- Actual native loopback test: set `EMBER_TEST_ARCHIVE` to the official 1.14.9 archive for that native runner, then `go test -v -run TestTransport`. This validates archive trust, real authenticated SOCKS traffic through a local Shadowsocks fixture, mismatched credential rejection, and teardown. No remote hosts are contacted.
- Run the shell entry point and exercise **Start**/**Stop** in the local UI natively. Then test the other intended transports, application DNS behavior, reconnect/state handling, app packaging, uninstall, Authenticode or Apple signing/notarization as applicable. A cross-compile alone is not a native smoke test.
- The prototype is offered under GPL‑3.0-or-later like EmberRoute. See the parent repository's LICENSE/NOTICE, and the upstream core source for corresponding source and notices.
