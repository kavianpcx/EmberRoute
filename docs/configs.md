# Configs on Android

- **+** accepts supported share links, a single local JSON/OpenVPN profile, manual server details, or an HTTPS subscription. **Scan QR** accepts a camera scan or a chosen image. Scanned input is presented for review; a QR code never starts a tunnel or fetches a subscription automatically.
- A subscription is a plain or Base64-encoded list of compatible VLESS, VMess, Trojan and Shadowsocks URLs. The app groups supported entries together, skips malformed or unsupported rows, and keeps the previous group if a refresh fails. Redirects, non-HTTPS requests and embedded HTTP authorization are not supported. The device limit is 12 subscriptions and 96 combined profiles.
- **Options → Share config** offers a link, an on-screen QR, or copying to the clipboard. The app preserves compatible imported share URLs. For manually configured/imported-only profiles, the generated `emberroute://profile/` link is intended for EmberRoute. Treat both links and QR codes as passwords. Before sharing, the app asks for confirmation and marks clipboard content as sensitive where Android supports it.
- **Ping all** samples TCP endpoint reachability; it does not mean that VPN authentication works, and skips UDP-only profiles.
- QR support uses checksum-pinned ZXing Core 3.5.3. On Android the camera permission is optional if you import a QR image instead.
