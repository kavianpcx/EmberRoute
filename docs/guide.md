# EmberRoute

A free, open-source Android tunnel client built around one **Connect** button. Add your own server profile; EmberRoute does not sell plans, provide servers, or require an account.

**Status: developer preview.** The source is public. Do not rely on this preview for privacy-critical use. A ready-to-install public APK will appear under [Releases](https://github.com/kavianpcx/EmberRoute/releases) only after Android routing and signing are verified. No APK from a different app or test key is published as EmberRoute.

## Quick start

1. Open **Profiles → Add a profile**.
2. Paste a supported share link, pick a configuration file, or enter server details manually. Use a server you own or are authorized to use. Check the hostname before saving.
3. Go to **Connect**, tap **Connect**, and approve Android’s system prompt. To stop it, tap **Disconnect** in the app or notification.

**Tunnel ready** means the Android tunnel opened, not that every remote destination is reachable. **Test TCP latency** measures a TCP connection to the chosen endpoint while disconnected. It is not ICMP ping, authentication, or an end-to-end tunnel test. UDP profiles are not checked with a TCP probe.

### راهنمای فارسی

۱. از **Profiles → Add a profile** لینک، فایل یا مشخصات سرورت رو اضافه کن.

۲. توی صفحهٔ **Connect** دکمهٔ اتصال رو بزن و اجازهٔ اندروید رو تأیید کن.

۳. برای قطع اتصال، **Disconnect** رو بزن. برای اندازه‌گیری تأخیر پورت سرور، اول اتصال رو قطع کن و **Test TCP latency** رو بزن.

در بخش **Settings**، گزینهٔ **Smart Switch** فقط قبل از اتصال، در صورت در دسترس نبودن سرور TCP انتخابی، می‌تونه یک کانفیگ ذخیره‌شدهٔ دیگر پیشنهاد بده. خودش بی‌اجازه کانفیگ رو عوض نمی‌کنه و به اینترنت مستقیم برنمی‌گرده. **Check for updates** فقط صفحهٔ انتشار پروژه رو پیشنهاد می‌ده و چیزی رو خودکار نصب نمی‌کنه.

## Profile formats

| Protocol | How to add it |
| --- | --- |
| VLESS | Link or manual TCP configuration; JSON for additional supported sing-box fields. Link importer handles TCP and WebSocket, with TLS or supported REALITY fields. |
| VMess | Classic base64 JSON share link (alterId 0) or manual TCP configuration; link import supports TCP/WebSocket. |
| Trojan | TLS share link, manual input, or JSON. |
| Shadowsocks | Single sing-box outbound JSON object. |
| SSH | Manual entry or JSON. Supply username, a password or key, and the trusted server’s **public host key**. The server must allow ordinary TCP forwarding. SSH is not a UDP tunnel. |
| OpenVPN | Single sing-box TLS endpoint JSON, or a limited inline `.ovpn` profile with one remote, CA, client certificate/key and `verify-x509-name <name> name`. TCP and UDP are selectable. Unsupported file directives are rejected, not ignored. |

JSON means **one outbound or endpoint object**, not an entire sing-box or Xray project. Bulk subscriptions, VPN configuration through an APK, arbitrary upstream protocol/transport combinations, HTTP streaming capture, automatic in-session switching, always-on/kill-switch, and additional platforms are not part of this preview. An APK installs EmberRoute; it is not a configuration format. Never paste passwords or private keys into GitHub issues.

## Build from source

Android 8 or newer is the intended target; ARM64 and x86‑64 are built. On a Linux build host, install JDK 21, [Go 1.27.4](https://go.dev/dl/), [Android SDK](https://developer.android.com/studio#command-line-tools) platform 35, build-tools 35.0.0, NDK 28.0.13004108, and `git`, `patch`, `zip`, and `unzip`. Set `ANDROID_HOME` and `ANDROID_NDK_HOME`, then run:

```bash
./scripts/build-core.sh
./scripts/build-apk.sh
```

This produces an **unsigned** APK under `build/`. For private developer testing, use your own signing key; set `EMBER_KEYSTORE`, `EMBER_ALIAS`, `EMBER_STOREPASS` and `EMBER_KEYPASS` before the second command. Do not use throwaway debug credentials for a public update line.

The [verification notes](testing.md) separate profile, core transport, and Android testing. See the [security notes](security.md) before relying on routing. The design follows [NN/g’s progressive disclosure guidance](https://www.nngroup.com/articles/progressive-disclosure/): advanced options stay off the connect screen until needed.

## License

[GPL‑3.0-or-later](../LICENSE). EmberRoute embeds [sing-box](https://github.com/SagerNet/sing-box) under its open-source license, but is a separate app. See [NOTICE](../NOTICE) for attribution and the pinned corresponding core source.
