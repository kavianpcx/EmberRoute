# EmberRoute

A free, **open-source** Android client for your own server profiles. One button to connect. No account or bundled servers.

## Screenshot

<img src="docs/emberroute-home.png" width="300" alt="EmberRoute Android app: black home screen with a power button, plus icon, and Home, Configs, and Settings tabs">

1. Open **Profiles → Add a profile** to paste a link, scan a QR code, add an HTTPS subscription, import a file, or enter server details.
2. Tap **Connect** and approve Android’s system prompt.
3. Use **Test TCP latency** while disconnected to check whether the server’s port responds.

The developer preview accepts VLESS, VMess, Trojan, Shadowsocks, SSH, and a limited OpenVPN format. The source is available now; there’s no public APK yet.

[Build and profile guide](docs/guide.md) · [Test results](docs/testing.md) · [GPL‑3.0-or-later](LICENSE)

Android CI verified that a controlled VLESS connection carried traffic through Android’s VPN and stopped carrying it after disconnect. Other protocols should not be assumed to have passed that same native test. See the [config guide](docs/configs.md) and [Android release signing](docs/android-release.md).
