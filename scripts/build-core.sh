#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
export GOBIN="$root/build/bin"
export PATH="$GOBIN:$PATH"
mkdir -p "$GOBIN"
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK path}"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to NDK 28.0.13004108}"
go install github.com/sagernet/gomobile/cmd/gomobile@v0.1.13
go install github.com/sagernet/gomobile/cmd/gobind@v0.1.13
cd "$root/build"
if [[ ! -d core/.git ]]; then
  git clone --depth 1 --branch v1.14.9 https://github.com/SagerNet/sing-box.git core
fi
cd core
test "$(git rev-parse HEAD)" = 45705f2fd5aaece9b64ee55802b5ec04e658c6a0
git diff --exit-code
# Avoid writing app profile credentials to a plaintext crash snapshot.
patch -p1 < "$root/scripts/no-profile-snapshot.patch"
trap 'git checkout -- experimental/libbox/log.go' EXIT
gomobile bind -v -o "$root/build/libbox.aar" -target android/arm64,android/amd64 \
  -androidapi 26 -javapkg io.nekohasekai -libname box \
  -ldflags '-s -w -X github.com/sagernet/sing-box/constant.Version=1.14.9 -checklinkname=0' \
  -tags 'with_gvisor,with_quic,with_wireguard,with_utls,with_openvpn,badlinkname,tfogo_checklinkname0' ./experimental/libbox
