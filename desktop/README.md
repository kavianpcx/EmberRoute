# EmberRoute Desktop

## Windows VPN candidate: Wintun

This branch implements real Windows IPv4/IPv6 TUN routing, not an app-by-app SOCKS proxy.
It is still a candidate until full native routing, DNS, disconnection, and recovery are verified
on an isolated Windows machine. A successful build or a ready adapter does not prove
that a provider profile can carry traffic.

- Build with Go 1.27.4 and the pinned module checksums:
  `go build -buildvcs=false -trimpath -tags with_gvisor,with_openvpn,with_utls,with_purego -o EmberRoute.exe .`
- Windows defaults to this mode with no `-engine-archive`. The reviewed sing-box/Wintun
  code is compiled in. No driver download or command shell is triggered by Connect.
- Download and launch only a trusted build. Start as a normal user; the app shows
  whether it needs administrator rights. For VPN routing, explicitly reopen as
  Administrator and then separately confirm the system-wide routing change.
  EmberRoute does not auto-elevate. The local development shell requires an origin,
  random session token, and explicit user confirmation for Connect.
- Disconnect in the app before closing. Disconnection cancels the core, waits for
  its close method and checks adapter removal; a timeout is not shown as successful
  disconnection. There is no always-on or kill-switch guarantee. A forced process
  kill or lack of elevation is not the tested normal teardown path.
- The tunnel config stays in memory, disables profile logging, uses only the chosen
  profile as outbound, and routes default DNS via that outbound. If supplied a
  server hostname, it needs normal host DNS to initially resolve it; use a numeric
  endpoint and correct protocol verification name when your provider supports it.
  No claim is made about IPv4, IPv6 or DNS leakage until isolated native tests pass.

## SOCKS development preview (non-Windows or explicit `-engine-archive` on Windows)

Start/stop a real sing-box-managed **local SOCKS5 proxy**. This is not a system-wide VPN, installer, or published Windows/macOS application. Apps must be configured individually. No elevation, operating-system proxy changes, or bundled servers. Closing/crashing the launcher forcibly may leave a running child; use **Stop** before closing. No profile is saved by the UI. A restricted temporary file stores the running configuration until stop, exit, or a startup error. If the launcher is killed abruptly, remove its `emberroute-profile-*` temporary directory after the correct child has stopped.

1. Install Go 1.24 or newer. From this directory, build with `go build -buildvcs=false -trimpath -o EmberRoute` (on Windows, use `-o EmberRoute.exe`).
2. Download your OS/architecture archive from the [pinned sing-box 1.14.9 release](https://github.com/SagerNet/sing-box/releases/tag/v1.14.9). **Keep it compressed**. The launcher checks its exact pinned SHA-256 before using it. It does not auto-download software.
3. Run `./EmberRoute -engine-archive /path/to/official-archive` (`./EmberRoute.exe` in Windows PowerShell). Open the address printed in the terminal.
4. Open **Configs**, import and select a profile, then click **Connect**. Configure another app with the SOCKS settings shown on **Home**. Click **Disconnect** when done.

This preview accepts the Android starter's equivalent individual JSON objects for VLESS, VMess, Trojan, Shadowsocks, pinned SSH, and TLS OpenVPN. The Configs section below describes desktop share-link support; .ovpn file parsing is Android-only for now. JSON connections require the core and service-side configuration; an accepted configuration is not proof of traffic. Local authentication limits access to the named SOCKS session. DNS or traffic from other apps is not protected by this preview; there is no TUN, kill switch, always-on mode, automatic fallback, auto-updater, or device/OS parity claim.

## QA before offering a package

- Unit tests: `go test -v`.
- Actual native loopback test: set `EMBER_TEST_ARCHIVE` to the official 1.14.9 archive for that native runner, then `go test -v -run TestTransport`. This validates archive trust, real authenticated SOCKS traffic through a local Shadowsocks fixture, mismatched credential rejection, and teardown. No remote hosts are contacted.
- Run the shell entry point and exercise **Start**/**Stop** in the local UI natively. Then test the other intended transports, application DNS behavior, reconnect/state handling, app packaging, uninstall, Authenticode or Apple signing/notarization as applicable. A cross-compile alone is not a native smoke test.
- The prototype is offered under GPL‑3.0-or-later like EmberRoute. See the parent repository's LICENSE/NOTICE, and the upstream core source for corresponding source and notices.


## Configs

- Choose **Import** and paste a VLESS / Trojan TCP or WebSocket link, a VMess share link with TCP or WebSocket, a Shadowsocks SIP002 link, or a supported individual JSON outbound. TLS server verification is not turned off. Unknown share-link variants and options are rejected, not silently discarded. SSH and TLS OpenVPN use individual JSON, not direct SSH URLs or .ovpn files.
- Choose **Import collection** to organize newline-separated links, base64-encoded subscription contents, or a JSON array with supported profile objects/links. Each collection can be replaced in place from copied text or a file. Remote subscription URLs are not fetched. Nothing is imported when any item fails validation.
- Choose **Share** on a profile to copy its original link (or compact JSON), generate a QR locally, or export individual JSON. These contain credentials; share only with trusted recipients. No third-party service receives the QR payload.
- Select a config, then **Connect**. See the loopback proxy address and authentication details on **Home**. **Disconnect** shuts down the proxy. The layout adapts to narrow windows with bottom navigation; this does not create mobile apps.
- Configs are session-only. Refreshing or closing the page clears the library. You can reopen the same private address and disconnect a still-running proxy. This preview does not store a password vault.

The local QR encoder is [go-qrcode](https://github.com/skip2/go-qrcode) (MIT), pinned in go.mod and go.sum.

Optional browser smoke once the executable is built: run **python desktop/test_ui.py [launcher] [pinned Linux engine archive]** with Playwright/Chromium installed. Tests use synthetic configs and loopback endpoints.
