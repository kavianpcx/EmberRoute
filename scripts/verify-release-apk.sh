#!/usr/bin/env bash
# Verify one APK against the maintainer's pinned production signing certificate.
set -euo pipefail
apk="${1:?Usage: scripts/verify-release-apk.sh APK EXPECTED_CERT_SHA256}"
cert="${2:?An Android release certificate SHA-256 is required}"
cert="${cert//:/}"
cert="${cert,,}"
[[ $cert =~ ^[0-9a-f]{64}$ ]] || { echo 'Invalid Android release certificate fingerprint.' >&2; exit 1; }
tools="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/35.0.0"
out="$("$tools/apksigner" verify --verbose --print-certs "$apk")"
grep -Eq '^Verified using v2 scheme.*: true$' <<<"$out" || { echo 'The APK lacks a verified v2 signature.' >&2; exit 1; }
[[ $(grep -Ec '^Signer #[0-9]+ certificate SHA-256 digest:' <<<"$out") == 1 ]] || { echo 'Expected exactly one Android release signer.' >&2; exit 1; }
digest=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' <<<"$out")
[[ ${digest,,} == "$cert" ]] || { echo 'The APK signer does not match the pinned Android release certificate.' >&2; exit 1; }
if grep -Eiq '^Signer #[0-9]+ certificate DN:.*(Android Debug|local QA|QA only|disposable CI|Test only)' <<<"$out"; then
  echo 'A debug or QA-only certificate cannot sign the public APK.' >&2
  exit 1
fi
badging="$("$tools/aapt2" dump badging "$apk")"
grep -Eq "^package: name='app\.emberroute' versionCode='[1-9][0-9]*' versionName='[0-9]+\.[0-9]+\.[0-9]+(-alpha\.[0-9]+)?'" <<<"$badging" ||
  { echo 'Unexpected APK package or version.' >&2; exit 1; }
printf '%s\n' 'Verified EmberRoute APK, version and pinned release signature.'
