# Security and privacy

- Profiles are saved as AES-GCM ciphertext under a key held by Android Keystore. Android app backup is disabled. Active profile material necessarily exists in process memory. The core build disables plaintext profile snapshots.
- The app requires Android's VPN permission. It does not silently install configs, select third-party servers, run SSH commands or accept an unpinned SSH host key. It uses standard Android facilities, not root or hooks.
- The app does not intentionally fall back to a direct outbound. If the tunnel stops, Android can return to normal networking: this preview does not implement always-on lockdown or a kill switch. DNS to resolve your upstream server name uses the device's bootstrap resolver; the default DNS queries inside the established tunnel use Cloudflare DNS over HTTPS. An IP server address avoids the upstream name lookup.
- TCP latency and optional Smart Switch intentionally contact the relevant saved endpoints **before** the tunnel. A TCP result is not proof of protocol authentication or of a protected connection.
- Checking for updates makes an explicit HTTPS request to GitHub. It does not send profiles or credentials, download executable code, or install an update.
- Imports are not a trust boundary. Only import profiles from a provider you trust. Before a public binary release, verify APK provenance and test Android route coverage, DNS behavior, reconnect and disconnect.
