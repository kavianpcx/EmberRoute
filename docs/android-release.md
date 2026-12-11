# Release EmberRoute for Android

The APK from Android QA is installed on a disposable emulator and signed with a disposable key. Do not distribute that APK: it will not update over a build signed with the permanent release key.

1. Make or select an Android signing keystore you control and save an offline backup. Use the same signer for every future direct APK release. Keep the key and its passwords out of Git, logs, chat, and public build artifacts.
2. Build the exact source whose Android smoke test passed. Set `EMBER_KEYSTORE`, `EMBER_ALIAS`, `EMBER_STOREPASS`, and `EMBER_KEYPASS` in your private build environment; use `scripts/build-core.sh` and `scripts/build-apk.sh`.
3. Compare the signed package with the SHA-256 fingerprint from your production certificate:

   ```bash
   bash scripts/verify-release-apk.sh build/EmberRoute.apk "$EMBER_SIGNER_SHA256"
   ```

A direct APK and its SHA-256 can then be added to the release. Use an alpha label while protocol and device coverage is limited. Do not describe the Windows/macOS SOCKS preview as a system-wide VPN.

[Android app signing documentation](https://developer.android.com/studio/publish/app-signing)
