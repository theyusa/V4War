#!/usr/bin/env bash
set -euo pipefail

# auto_release_notes.sh <tag> <version-name> [notes-source-file] [artifacts-dir]

TAG="${1:?usage: auto_release_notes.sh <tag> <version> [notes-file] [artifacts-dir]}"
VERSION_NAME="${2:-${TAG#v}}"
VERSION_NAME="${VERSION_NAME#v}"
NOTES_FILE="${3:-}"
ARTIFACTS_DIR="${4:-${ARTIFACTS_DIR:-}}"
PREV_TAG="${PREV_TAG:-${LAST_TAG:-}}"

REPO="${GH_REPO:-theyusa/V4War}"
CORE_REPO="theyusa/v4war-core"
BASE_URL="https://github.com/${REPO}/releases/download/${TAG}"
BUILD_DATE="$(date -u +%Y-%m-%d)"

if [[ -z "$ARTIFACTS_DIR" && -d "dist" ]]; then
    ARTIFACTS_DIR="dist"
fi

read_prop() {
    local key="$1"
    local file="${2:-nb4a.properties}"
    if [[ -f "$file" ]]; then
        sed -n "s/^${key}=//p" "$file" | tr -d '\r' | sed 's/^[[:space:]]*//;s/[[:space:]]*$//' | awk 'NR==1{print}'
    fi
}

PACKAGE_NAME="$(read_prop PACKAGE_NAME || true)"
VERSION_CODE="$(read_prop VERSION_CODE || true)"
CORE_REF="$(read_prop V4WAR_CORE_REF || true)"

IS_PREVIEW=0
RE_PREVIEW='-(pre|beta|alpha|rc)'
if [[ "${TAG,,}" =~ $RE_PREVIEW || "${VERSION_NAME,,}" =~ $RE_PREVIEW ]]; then
    IS_PREVIEW=1
fi

if [[ -z "$PREV_TAG" ]] && git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    if [[ "$IS_PREVIEW" -eq 0 ]]; then
        if git rev-parse --verify "refs/tags/${TAG}" >/dev/null 2>&1; then
            PREV_TAG="$(git describe --tags --abbrev=0 --match 'v[0-9]*' --exclude '*-*' "${TAG}^" 2>/dev/null || true)"
        else
            PREV_TAG="$(git describe --tags --abbrev=0 --match 'v[0-9]*' --exclude '*-*' 2>/dev/null || true)"
        fi
    else
        if git rev-parse --verify "refs/tags/${TAG}" >/dev/null 2>&1; then
            PREV_TAG="$(git describe --tags --abbrev=0 "${TAG}^" 2>/dev/null || true)"
        else
            PREV_TAG="$(git tag --sort=-creatordate 2>/dev/null | awk -v t="$TAG" 'found == 0 && $0 != t { out=$0; found=1 } END { if (found) print out }' || true)"
        fi
    fi
fi

CHANNEL_LABEL="Stable"
if [[ "$IS_PREVIEW" -eq 1 ]]; then
    CHANNEL_LABEL="Preview"
    echo "# 🧪 V4War ${TAG}"
    echo
    if [[ "$PACKAGE_NAME" == *.debug ]]; then
        echo "> [!NOTE]"
        echo "> Preview build for testing. Uses package ID \`${PACKAGE_NAME}\`, so it installs alongside the stable app."
    else
        echo "> [!NOTE]"
        echo "> Preview build for testing. Expect faster updates and occasional breaking changes."
    fi
else
    echo "# 🚀 V4War ${TAG}"
fi

VERSION_DISPLAY="\`${VERSION_NAME}\`"
if [[ -n "$VERSION_CODE" ]]; then
    VERSION_DISPLAY="${VERSION_DISPLAY} (base code \`${VERSION_CODE}\`)"
fi

echo
echo '<div align="center">'
echo
echo "[![Release Downloads](https://img.shields.io/github/downloads/${REPO}/${TAG}/total?style=flat-square&logo=github)](${BASE_URL})"
echo
echo "</div>"
echo
echo "## ℹ️ Build Info"
echo
echo "| Field | Value |"
echo "|---|---|"
echo "| Version | ${VERSION_DISPLAY} |"
echo "| Channel | ${CHANNEL_LABEL} |"
if [[ -n "$PACKAGE_NAME" ]]; then
    echo "| Package ID | \`${PACKAGE_NAME}\` |"
fi
if [[ -n "$CORE_REF" ]]; then
    CORE_SHORT="${CORE_REF:0:8}"
    echo "| Core AAR | [\`${CORE_SHORT}\`](https://github.com/${CORE_REPO}/releases/tag/aar-${CORE_REF}) |"
fi
echo "| Build Date | \`${BUILD_DATE} UTC\` |"
echo

CAT_FEAT=""
CAT_FIX=""
CAT_CORE=""
CAT_BUILD=""
CAT_OTHER=""
COMMIT_COUNT=0

append_line() {
    local current="$1"
    local line="$2"
    if [[ -z "$current" ]]; then
        printf '%s' "$line"
    else
        printf '%s\n%s' "$current" "$line"
    fi
}

categorize_commits() {
    local line sha subject lower item
    local re_feat='^(feat|feature|add|new|implement|support)([(:[:space:]]|$)'
    local re_fix='^(fix|bug|bugfix|hotfix|crash|patch|resolve)([(:[:space:]]|$)'
    local re_core_prefix='^(perf|core)([(:[:space:]]|$)'
    local re_core_kw='(v4war-core|sing-box|xray|nb4a\.properties|adblock|wireguard|amnezia|warp|tun|dns)'
    local re_build_prefix='^(build|ci|chore|refactor|docs|style|test|deps|bump|revert)([(:[:space:]]|$)'
    local re_build_kw='(workflow|fdroid|gradle|release_notes|prebuild)'

    while IFS= read -r line; do
        line="${line%$'\r'}"
        [[ -z "$line" ]] && continue
        sha="${line%% *}"
        if [[ "$sha" == "$line" ]]; then
            continue
        fi
        subject="${line#* }"
        [[ -z "$subject" ]] && continue
        lower="${subject,,}"
        if [[ "$lower" == merge\ * ]]; then
            continue
        fi
        item="* ${subject} ([\`${sha}\`](https://github.com/${REPO}/commit/${sha}))"
        COMMIT_COUNT=$((COMMIT_COUNT + 1))

        if [[ "$lower" =~ $re_feat ]]; then
            CAT_FEAT="$(append_line "$CAT_FEAT" "$item")"
        elif [[ "$lower" =~ $re_fix ]]; then
            CAT_FIX="$(append_line "$CAT_FIX" "$item")"
        elif [[ "$lower" =~ $re_core_prefix || "$lower" =~ $re_core_kw ]]; then
            CAT_CORE="$(append_line "$CAT_CORE" "$item")"
        elif [[ "$lower" =~ $re_build_prefix || "$lower" =~ $re_build_kw ]]; then
            CAT_BUILD="$(append_line "$CAT_BUILD" "$item")"
        else
            CAT_OTHER="$(append_line "$CAT_OTHER" "$item")"
        fi
    done
}

RAW_COMMITS=""
if [[ -n "$NOTES_FILE" && -s "$NOTES_FILE" ]]; then
    RAW_COMMITS="$(cat "$NOTES_FILE")"
elif git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    if [[ -n "$PREV_TAG" ]] && git rev-parse --verify "${PREV_TAG}^{commit}" >/dev/null 2>&1; then
        RAW_COMMITS="$(git log --no-merges --pretty=format:'%h %s' "${PREV_TAG}..HEAD" -n 50 2>/dev/null || true)"
    fi
    if [[ -z "$RAW_COMMITS" ]]; then
        RAW_COMMITS="$(git log --no-merges --pretty=format:'%h %s' -n 15 2>/dev/null || true)"
    fi
fi

if [[ -n "$RAW_COMMITS" ]]; then
    categorize_commits <<< "$RAW_COMMITS"
fi

echo "## 📦 What's Changed"
echo
if [[ "$COMMIT_COUNT" -eq 0 ]]; then
    echo "* Maintenance release."
    echo
else
    if [[ -n "$CAT_FEAT" ]]; then
        echo "### ✨ Features"
        echo "$CAT_FEAT"
        echo
    fi
    if [[ -n "$CAT_FIX" ]]; then
        echo "### 🐛 Bug Fixes"
        echo "$CAT_FIX"
        echo
    fi
    if [[ -n "$CAT_CORE" ]]; then
        echo "### ⚡ Core & Networking"
        echo "$CAT_CORE"
        echo
    fi
    if [[ -n "$CAT_BUILD" ]]; then
        echo "### 🛠️ Build, CI & Maintenance"
        echo "$CAT_BUILD"
        echo
    fi
    if [[ -n "$CAT_OTHER" ]]; then
        echo "### 📌 Other Changes"
        echo "$CAT_OTHER"
        echo
    fi
fi

echo "---"
echo
echo "## ⬇️ Download"
echo
echo "Choose the APK for your device's CPU. **Most phones (2015+) use \`arm64-v8a\`.**"
echo

find_apk_for_abi() {
    local dir="$1"
    local abi="$2"
    local exact="${dir}/V4War-${VERSION_NAME}-${abi}.apk"
    if [[ -f "$exact" ]]; then
        printf '%s' "$exact"
        return 0
    fi
    local candidate
    for candidate in "${dir}"/*-"${abi}".apk; do
        if [[ -f "$candidate" ]]; then
            printf '%s' "$candidate"
            return 0
        fi
    done
    return 1
}

lookup_sha256() {
    local dir="$1"
    local path="$2"
    local fname
    fname="$(basename "$path")"
    if [[ -f "${dir}/SHA256SUMS" ]]; then
        local found
        found="$(awk -v f="$fname" '$2 == f || $2 == "*" f { print $1; exit }' "${dir}/SHA256SUMS" || true)"
        if [[ -n "$found" ]]; then
            printf '%s' "$found"
            return 0
        fi
    fi
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$path" | awk '{ print $1 }'
    fi
}

format_size() {
    local path="$1"
    local bytes
    bytes="$(wc -c < "$path" | tr -d '[:space:]')"
    awk -v b="$bytes" 'BEGIN { printf "%.1f MB", b / 1048576 }'
}

HAS_LOCAL_APKS=0
if [[ -n "$ARTIFACTS_DIR" && -d "$ARTIFACTS_DIR" ]]; then
    for abi in arm64-v8a universal armeabi-v7a x86_64; do
        if find_apk_for_abi "$ARTIFACTS_DIR" "$abi" >/dev/null 2>&1; then
            HAS_LOCAL_APKS=1
            break
        fi
    done
fi

emit_abi_row() {
    local abi="$1"
    local label="$2"
    local badge_label="$3"
    local default_name="V4War-${VERSION_NAME}-${abi}.apk"
    local badge="[![${abi}](https://img.shields.io/badge/APK-${badge_label}-3DDC84?style=flat-square&logo=android&logoColor=white)]"

    if [[ "$HAS_LOCAL_APKS" -eq 1 ]]; then
        local apk_path
        if apk_path="$(find_apk_for_abi "$ARTIFACTS_DIR" "$abi" 2>/dev/null)"; then
            local apk_name size sha short_sha
            apk_name="$(basename "$apk_path")"
            size="$(format_size "$apk_path")"
            sha="$(lookup_sha256 "$ARTIFACTS_DIR" "$apk_path" || true)"
            short_sha="${sha:+${sha:0:12}}"
            echo "| ${label} | ${size} | \`${short_sha:-n/a}\` | ${badge}(${BASE_URL}/${apk_name}) |"
        fi
    else
        echo "| ${label} | ${badge}(${BASE_URL}/${default_name}) |"
    fi
}

if [[ "$HAS_LOCAL_APKS" -eq 1 ]]; then
    echo "| Architecture | Size | SHA256 | Download |"
    echo "|---|---|---|---|"
else
    echo "| Architecture | Download |"
    echo "|---|---|"
fi

emit_abi_row "arm64-v8a" "ARM64 — modern phones *(recommended)*" "arm64--v8a"
emit_abi_row "universal" "Universal — all devices" "universal"
emit_abi_row "armeabi-v7a" "ARMv7 — 32-bit devices" "armeabi--v7a"
emit_abi_row "x86_64" "x86_64 — emulators" "x86__64"

echo
echo "> 🔐 Verify integrity with [SHA256SUMS](${BASE_URL}/SHA256SUMS)."

if [[ "$HAS_LOCAL_APKS" -eq 1 && -s "${ARTIFACTS_DIR}/SHA256SUMS" ]]; then
    echo
    echo "<details>"
    echo "<summary>SHA256SUMS</summary>"
    echo
    echo '```text'
    cat "${ARTIFACTS_DIR}/SHA256SUMS"
    echo '```'
    echo "</details>"
fi

if [[ -n "$PREV_TAG" && "$PREV_TAG" != "$TAG" ]]; then
    echo
    echo "**Full Changelog:** [\`${PREV_TAG}...${TAG}\`](https://github.com/${REPO}/compare/${PREV_TAG}...${TAG})"
fi
