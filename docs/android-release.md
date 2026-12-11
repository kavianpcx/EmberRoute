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

## Maintainer-only GitHub alpha publication

Provision once from a maintainer-controlled computer, not in GitHub Actions. Use
a local GitHub CLI session with permission to administer the repository environment.
In **Settings → Environments**, create `android-release` and restrict deployment
to the **Branch** rule `main` only. Public repositories support environment
protection on GitHub Free; add a required reviewer if that fits how releases are
approved. Protect changes to `main` and review release workflow edits before merging.

For a short-lived fine-grained personal access token, select only this repository
and grant **Environments: read/write** and **Actions: read** (policy verification).
On the trusted computer use `read -rs GH_TOKEN; export GH_TOKEN` to enter the
token without echo or shell history, then `unset GH_TOKEN` after provisioning.
Alternatively use an authenticated maintainer `gh` session. Do not copy the token
into the source, GitHub workflow, or chat.

[GitHub environment settings](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments) ·
[GitHub permissions for environment secrets](https://docs.github.com/en/rest/actions/secrets#create-or-update-an-environment-secret).
Do not place the key in repository-wide secrets, a public workflow artifact, or chat.

```bash
bash scripts/provision-android-release.sh generate "$HOME/.local/share/emberroute-signing"
```

Save an offline copy of the encrypted `emberroute.p12` and save
`recovery-password.txt` separately in your password manager. Check that the
encrypted copy opens with that password. Then install the secret over the
authenticated CLI connection:

```bash
bash scripts/provision-android-release.sh install "$HOME/.local/share/emberroute-signing"
```

This never replaces an existing signing secret. Store the keystore and recovery
password separately after setup. GitHub secrets are not a recoverable backup;
keep the maintainer-controlled copy for future APK updates.

Open **Actions → Publish Android alpha APK → Run workflow** on `main`.
Give it the full current main commit SHA and tag matching the manifest, for example
`v0.1.0-alpha.1`. Native emulator QA runs without production credentials. Signing
uses the exact APK payload from that build, checks it did not change, checks the
pinned certificate, and creates a prerelease with the APK and its SHA-256.
A failed signing or upload never overwrites an existing release; if publication
fails after draft creation, inspect the draft and its asset checksums before editing it.
