#!/usr/bin/env bash
# Use a private copy. Never edit the module cache or the project's go.mod.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root/core/src/main/golang"
stage="${1:?supply an empty staging directory}"
module=github.com/metacubex/mihomo
version="$(go list -m -f '{{.Version}}' "$module")"
if [[ "$version" != v1.19.36 ]]; then
    echo "Review the Android DNS adapter before updating Mihomo ($version)." >&2
    exit 1
fi
go mod download "$module"
source_dir="$(go list -m -f '{{.Dir}}' "$module")"
test -f "$source_dir/dns/patch_android.go"
mkdir "$stage/mihomo"
cp -R "$source_dir/." "$stage/mihomo"
chmod -R u+w "$stage/mihomo"
cp go.mod "$stage/android.mod"
cp go.sum "$stage/android.sum"
go mod edit -modfile="$stage/android.mod" -replace="$module=$stage/mihomo"
cp "$root/patches/system_dns.go" "$stage/mihomo/dns/patch_android.go"
