#!/usr/bin/env bash
set -euo pipefail
pkg="$(sed -n 's/^PACKAGE_NAME=//p' nb4a.properties | tr -d '\r').debug"
for flavor in oss fdroid; do
  adb install -r app/build/outputs/apk/"$flavor"/debug/*-x86_64-*.apk
  adb shell am start -W -n "$pkg/io.nekohasekai.sagernet.ui.MainActivity" | grep -F 'Status: ok'
  sleep 5
  adb shell pidof "$pkg"
  adb uninstall "$pkg"
done
