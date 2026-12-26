#!/usr/bin/env bash
set -euo pipefail

apk=${1:?Usage: tools/verify-apk.sh path/to.apk}
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
aapt="${sdk:?Set ANDROID_HOME or ANDROID_SDK_ROOT}/build-tools/36.0.0/aapt"
permissions=$("$aapt" dump permissions "$apk")
printf '%s\n' "$permissions"

if grep -qE 'android.permission.QUERY_ALL_PACKAGES|android.permission.BIND_ACCESSIBILITY_SERVICE|android.permission.READ_EXTERNAL_STORAGE|android.permission.MANAGE_EXTERNAL_STORAGE' <<< "$permissions"; then
    printf 'Unexpected platform permission in %s\n' "$apk" >&2
    exit 1
fi

manifest=$("$aapt" dump xmltree "$apk" AndroidManifest.xml)
if grep -qE 'android.permission.BIND_ACCESSIBILITY_SERVICE' <<< "$manifest"; then
    printf 'Unexpected Accessibility service in %s\n' "$apk" >&2
    exit 1
fi
if ! grep -qE 'android:allowBackup.*0x0$' <<< "$manifest"; then
    printf 'Automatic backup must be disabled in %s\n' "$apk" >&2
    exit 1
fi
