#!/usr/bin/env bash
# Run only from a trusted maintainer machine, not from CI.
set +x
set -euo pipefail
umask 077
repository=kavianpcx/EmberRoute
environment=android-release
mode="${1:-}"
keydir="${2:?Usage: scripts/provision-android-release.sh generate|install PRIVATE_ABSOLUTE_DIRECTORY}"
[[ "$keydir" == /* ]] || { echo 'Use a private absolute path outside the repository.' >&2; exit 1; }
path="$(python3 -c 'import pathlib,sys; print(pathlib.Path(sys.argv[1]).resolve())' "$keydir")"
source="$(cd "$(dirname "$0")/.." && pwd -P)"
case "$path/" in "$source/"*) echo 'Do not store a signing key inside the repository.' >&2; exit 1;; esac
export EMBER_PROVISION_DIR="$path"
store="$path/emberroute.p12"
password="$path/recovery-password.txt"
if [[ "$mode" == generate ]]; then
  mkdir -m 700 -- "$path" || { echo 'Choose a new private signing directory; no key was overwritten.' >&2; exit 1; }
  openssl rand -hex 32 > "$password"
  keytool -genkeypair -storetype PKCS12 -keystore "$store" -storepass:file "$password" \
    -alias emberroute -keyalg RSA -keysize 3072 -sigalg SHA256withRSA \
    -dname 'CN=EmberRoute Android Release' -validity 12000
  printf '%s\n' 'Signing key created. Back up the encrypted .p12 offline and the recovery password separately in a password manager before install.'
  exit
fi
[[ "$mode" == install ]] || { echo 'Specify generate or install.' >&2; exit 1; }
[[ -f "$store" && -f "$password" && ! -L "$store" && ! -L "$password" ]] || { echo 'Private signing files not found.' >&2; exit 1; }
gh auth status >/dev/null 2>&1 || { echo 'Sign in with the maintainer GitHub account using gh auth login first.' >&2; exit 1; }
cert="$(keytool -exportcert -storetype PKCS12 -keystore "$store" -storepass:file "$password" -alias emberroute | openssl dgst -sha256 -r | cut -d' ' -f1)"
[[ "$cert" =~ ^[a-f0-9]{64}$ ]] || { echo 'Cannot read signing certificate.' >&2; exit 1; }
# Never create an unrestricted secret or overwrite an existing signing identity.
git_env="$(gh api "repos/$repository/environments/$environment" --jq '.deployment_branch_policy.custom_branch_policies')"
[[ "$git_env" == true ]] || { echo 'Configure the android-release environment with an explicit main-branch deployment policy first.' >&2; exit 1; }
branches="$(gh api --paginate "repos/$repository/environments/$environment/deployment-branch-policies" --jq '.branch_policies[] | "\(.type):\(.name)"')"
[[ "$branches" == branch:main ]] || { echo 'Only the main branch may deploy to android-release.' >&2; exit 1; }
stored_cert="$(gh variable list --repo "$repository" --env "$environment" --json name,value --jq '.[] | select(.name == "EMBER_ANDROID_CERT_SHA256") | .value')"
if [[ -n "$stored_cert" && "$stored_cert" != "$cert" ]]; then
  echo 'The environment already uses a different signing certificate. Nothing was changed.' >&2; exit 1
fi
secrets="$(gh secret list --repo "$repository" --env "$environment" --json name --jq '.[].name')"
if grep -Fxq EMBER_ANDROID_SIGNING <<<"$secrets"; then
  echo 'A production signing secret already exists. Nothing was changed.' >&2; exit 1
fi
read -r -p 'Do you have the encrypted store and password backed up separately? Type BACKED-UP to continue: ' approval
[[ "$approval" == BACKED-UP ]] || { echo 'No credential was uploaded.' >&2; exit 1; }
if [[ -z "$stored_cert" ]]; then
  gh variable set EMBER_ANDROID_CERT_SHA256 --repo "$repository" --env "$environment" --body "$cert"
fi
python3 - <<'PY' | gh secret set EMBER_ANDROID_SIGNING --repo "$repository" --env "$environment"
import base64, json, os, re
from pathlib import Path
src = Path(os.environ["EMBER_PROVISION_DIR"])
password = (src / "recovery-password.txt").read_text().strip()
if not re.fullmatch(r"[a-f0-9]{64}", password):
    raise SystemExit("Invalid release keystore password format.")
print(json.dumps({"store": base64.b64encode((src / "emberroute.p12").read_bytes()).decode(), "pass": password}, separators=(",", ":")))
PY
printf 'Android signing secret installed; public SHA-256: %s\n' "$cert"
