#!/usr/bin/env bash
set -euo pipefail

# Pinned from the published build-471-1 APK, independently of the signing secret.
trusted=c47b0de69c12f6b50af06b06fd95c94a21f7ffc701a7aba8c6c01788469dc595
tools="${ANDROID_HOME:?}/build-tools/34.0.0"
apk=${1:?Expected signed APK path}
certs=$("$tools/apksigner" verify --verbose --print-certs "$apk")
actual=$(sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p' <<< "$certs")
[[ "$actual" == "$trusted" ]] || { echo 'Release signer mismatch' >&2; exit 1; }

badging=$("$tools/aapt" dump badging "$apk")
package=${badging%%$'\n'*}
[[ "$package" == "package: name='com.thirks.iptv' "* ]] || exit 1
[[ "$badging" != *application-debuggable* ]] || { echo 'Debuggable APK rejected' >&2; exit 1; }
version=$(sed -n "s/.*versionName='\([^']*\)'.*/\1/p" <<< "$package")
code=$(sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" <<< "$package")
[[ "$version" =~ ^[0-9]+(\.[0-9]+)+$ && "$code" =~ ^[0-9]+$ ]]
(( code > 571001 && code == 100000 + GITHUB_RUN_NUMBER * 1000 + GITHUB_RUN_ATTEMPT ))
# Inspect the packaged output as well as the local shrinker reports.
resources=$("$tools/aapt" dump resources "$apk")
for name in layout/player_texture layout/exo_player_view xml/update_paths drawable/{banner,logo_mark,sports_glass_ball} font/{inter,manrope}_{400,500,600,700}; do
    grep -Fq "com.thirks.iptv:$name: t=0x03" <<< "$resources" || {
        echo "Missing production resource $name" >&2
        exit 1
    }
done
for abi in armeabi-v7a arm64-v8a; do
    unzip -tqq "$apk" "lib/$abi/libwg-go.so"
done
printf 'version=%s\ncode=%s\n' "$version" "$code"
