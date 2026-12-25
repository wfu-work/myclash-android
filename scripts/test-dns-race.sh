#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
stage="$(mktemp -d "${TMPDIR:-/tmp}/myclash-dns.XXXXXXXX")"
trap 'rm -rf "$stage"' EXIT
"$root/scripts/stage-mihomo.sh" "$stage"
# Exercise the Android adapter on the host with the Go race detector.
dns="$stage/mihomo/dns"
rm "$dns/system_common.go"
sed '1d' "$dns/patch_android.go" > "$dns/host_adapter.go"
cp "$root/patches/system_dns_test.go" "$dns/host_adapter_test.go"
cd "$root/core/src/main/golang"
go test -race -count=3 -modfile="$stage/android.mod" github.com/metacubex/mihomo/dns
