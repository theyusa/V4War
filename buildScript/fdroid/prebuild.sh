#!/bin/bash
set -e

# Build app/libs/V4WarCore.aar and the sing-box schema asset from the third_party/v4war-core submodule
# pinned to V4WAR_CORE_REF in nb4a.properties (gomobile + gobind on PATH, JDK 17, ANDROID_HOME/ANDROID_NDK_HOME set).
V4WAR_CORE_REF=$(sed -n 's/^V4WAR_CORE_REF=//p' nb4a.properties | tr -d '\r[:space:]')
test -n "$V4WAR_CORE_REF"
CORE_DIR="$PWD/third_party/v4war-core"
if [ ! -d "$CORE_DIR" ]; then
  echo "ERROR: missing submodule directory $CORE_DIR" >&2
  exit 1
fi
CORE_HEAD=$(git -C "$CORE_DIR" rev-parse HEAD | tr -d '\r[:space:]')
if [ "$CORE_HEAD" != "$V4WAR_CORE_REF" ]; then
  echo "ERROR: $CORE_DIR HEAD ($CORE_HEAD) does not match nb4a.properties V4WAR_CORE_REF ($V4WAR_CORE_REF)" >&2
  exit 1
fi

go install github.com/sagernet/gomobile/cmd/gomobile@v0.1.13
go install github.com/sagernet/gomobile/cmd/gobind@v0.1.13
export PATH="$(go env GOPATH)/bin:$PATH"

DEST="$PWD/app/libs"
(cd "$CORE_DIR" && DEST="$DEST" bash script/build_android.sh)

SCHEMA="$PWD/app/src/main/assets/schema/sing-box.json"
mkdir -p "$(dirname "$SCHEMA")"
TAGS=$(sed -n 's/^TAGS="\(.*\)"$/\1/p' "$CORE_DIR/script/build_android.sh")
test -n "$TAGS"
(cd "$CORE_DIR/core" && CGO_ENABLED=0 go run -trimpath -ldflags=-checklinkname=0 -tags "$TAGS,with_purego" ./cmd/schemagen -o "$SCHEMA")

# Bundle the throneproj/routeprofiles snapshot pinned by commit SHA (same source as .github/actions/routeprofiles).
ROUTEPROFILES_RULESET_REF="4194a3d7c23e99252038f8e786d81c8a8d789426"
ROUTEPROFILES_RULESET_SHA256="3e9c0b4b7e06383835aecd2f985d7c028f3d914f80ed641a97e3f4aef0a0f1a8"
ROUTEPROFILES_PROFILE_REF="c0b4aafeda58d85bb607c7895f39dcdeb3e943ba"
ROUTEPROFILES_PROFILE_SHA256="fa12b67410ecb3ad49a35e73069688631f0bc7f5409f8ee6d3d93545bcfe1e9a"
ROUTES="$PWD/app/src/main/assets/routeprofiles"
rm -rf "$ROUTES"
mkdir -p "$ROUTES/profile"
curl -fsSL --retry 3 -o "$ROUTES/srslist.h" "https://raw.githubusercontent.com/throneproj/routeprofiles/${ROUTEPROFILES_RULESET_REF}/srslist.h"
echo "${ROUTEPROFILES_RULESET_SHA256}  ${ROUTES}/srslist.h" | sha256sum -c -
test -s "$ROUTES/srslist.h"

TMP_DL="$(mktemp -d)"
trap 'rm -rf "$TMP_DL"' EXIT
curl -fsSL --retry 3 -o "$TMP_DL/profile.tar.gz" "https://codeload.github.com/throneproj/routeprofiles/tar.gz/${ROUTEPROFILES_PROFILE_REF}"
echo "${ROUTEPROFILES_PROFILE_SHA256}  ${TMP_DL}/profile.tar.gz" | sha256sum -c -
tar -xzf "$TMP_DL/profile.tar.gz" --strip-components=1 -C "$ROUTES/profile"

# Bundle the sing-box dashboard pinned by commit SHA (same source as .github/actions/sing-box-dashboard).
DASHBOARD_REF="d6dfb9e652e1b6e9c34eb43d253cb5c33541081c"
DASHBOARD_SHA256="5c118887427a8b2d29957a25464ce8db20a1e9ca6a0bd738ab6e22a018922661"
DASHBOARD="$PWD/app/src/main/assets/sb-dashboard"
rm -rf "$DASHBOARD"
mkdir -p "$DASHBOARD"
curl -fsSL --retry 3 -o "$TMP_DL/dashboard.tar.gz" "https://codeload.github.com/SagerNet/sing-box-dashboard/tar.gz/${DASHBOARD_REF}"
echo "${DASHBOARD_SHA256}  ${TMP_DL}/dashboard.tar.gz" | sha256sum -c -
tar -xzf "$TMP_DL/dashboard.tar.gz" --strip-components=1 -C "$DASHBOARD"
find "$DASHBOARD" -type f -name '.*' -delete
test -z "$(find "$DASHBOARD" -type d -name '_*')"
test -s "$DASHBOARD/index.html"
python3 buildScript/dashboard_css.py "$DASHBOARD"

# F-Droid builds stable tags: the same versionCode as the GitHub release (VERSION_CODE * 1000 + 999).
grep -q '^v4war.build=' gradle.properties || printf '\nv4war.build=999\n' >> gradle.properties
