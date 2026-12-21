#!/usr/bin/env bash
# Run on a disposable checkout of the pinned core until its published AAR includes StrategyProbe.
set -euo pipefail
patches="$(cd "$(dirname "$0")" && pwd)"
checkout="$(cd "${1:?expected a scratch v4war-core checkout}" && pwd)"
git -C "$checkout" apply --check "$patches/lite-core.patch"
cd "$checkout/core"
# Use the version and checksum pinned by the core, without editing the shared Go module cache.
go mod download github.com/sagernet/sing-box
src=$(go list -m -f '{{.Dir}}' github.com/sagernet/sing-box)
test -s "$src/protocol/byedpi/strategy.go"
target=$(mktemp -d "$checkout/strategy-sing-box.XXXXXX")
cp -R "$src/." "$target/"
chmod -R u+w "$target"
git -C "$checkout" apply --directory="$(basename "$target")" "$patches/sing-box.patch"
test -f "$target/protocol/byedpi/filters.go"
git -C "$checkout" apply "$patches/lite-core.patch"
go mod edit "-replace=github.com/sagernet/sing-box=$target"
go test github.com/sagernet/sing-box/protocol/byedpi
go test -ldflags=-checklinkname=0 ./internal/probe -run TestStrategy
