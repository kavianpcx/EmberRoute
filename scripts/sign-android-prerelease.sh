#!/usr/bin/env bash
# Keep the release keystore in a private temporary directory and never print it.
set +x
set -euo pipefail
umask 077
: "${EMBER_RELEASE_BUNDLE:?Missing Android signing environment secret}"
: "${EMBER_SIGNER_SHA256:?Missing pinned Android signing certificate}"
unsigned="${1:?Usage: scripts/sign-android-prerelease.sh UNSIGNED OUTPUT TAG}"
output="${2:?Missing destination APK}"
tag="${3:?Missing release tag}"
[[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+-alpha\.[1-9][0-9]*$ ]] || { echo 'Only Android alpha tags are allowed.' >&2; exit 1; }
scratch="$(mktemp -d)"
trap 'rm -rf -- "$scratch"' EXIT
export EMBER_RELEASE_SCRATCH="$scratch"
python3 - <<'PY'
import base64, json, os, re
from pathlib import Path

try:
    bundle = json.loads(os.environ["EMBER_RELEASE_BUNDLE"])
    store = base64.b64decode(bundle["store"], validate=True)
    password = bundle["pass"]
    if not 1024 <= len(store) <= 32768 or not re.fullmatch(r"[a-f0-9]{64}", password):
        raise ValueError()
    dest = Path(os.environ["EMBER_RELEASE_SCRATCH"])
    (dest / "release.p12").write_bytes(store)
    (dest / "password").write_text(password + "\n")
except Exception:
    raise SystemExit("Invalid Android signing bundle.") from None
PY
unset EMBER_RELEASE_BUNDLE
tools="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/35.0.0"
work="$scratch/EmberRoute.apk"
"$tools/zipalign" -c -P 16 4 "$unsigned"
"$tools/apksigner" sign --ks "$scratch/release.p12" --ks-type PKCS12 \
  --ks-key-alias emberroute --ks-pass "file:$scratch/password" \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --v4-signing-enabled false --out "$work" "$unsigned"
bash "$(dirname "$0")/verify-release-apk.sh" "$work" "$EMBER_SIGNER_SHA256"
badging="$("$tools/aapt2" dump badging "$work")"
grep -Fq "versionName='${tag#v}'" <<<"${badging%%$'\n'*}" || { echo 'Release tag does not match the Android manifest.' >&2; exit 1; }
python3 - "$unsigned" "$work" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as unsigned, zipfile.ZipFile(sys.argv[2]) as signed:
    # v2/v3 use a signing block; apksigner can remove empty directory entries.
    names = sorted(e.filename for e in unsigned.infolist() if not e.is_dir())
    if names != sorted(e.filename for e in signed.infolist() if not e.is_dir()) or len(set(names)) != len(names):
        raise SystemExit("Signing unexpectedly changed the APK payload entries.")
    for name in names:
        if unsigned.read(name) != signed.read(name):
            raise SystemExit("Signing unexpectedly changed the APK payload.")
PY
cp -- "$work" "$output"
