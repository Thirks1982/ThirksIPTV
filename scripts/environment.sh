#!/usr/bin/env bash
# Source from a build script or run directly to provision the local tools.
thirks_environment() (
    set -euo pipefail
    java -version
    mkdir -p "$tools_dir"
    local staging
    staging=$(mktemp -d "$tools_dir/setup.XXXXXX")
    trap 'rm -rf -- "$staging"' EXIT
    if [[ ! -x "$tools_dir/gradle-8.7/bin/gradle" ]]; then
        local url=https://services.gradle.org/distributions/gradle-8.7-bin.zip
        curl -fsSL --retry 2 "$url" -o "$staging/gradle.zip"
        curl -fsSL --retry 2 "$url.sha256" -o "$staging/gradle.sha256"
        (cd "$staging" && printf '%s  gradle.zip\n' "$(cat gradle.sha256)" | sha256sum --check)
        unzip -q "$staging/gradle.zip" -d "$tools_dir"
    fi
    local sdk="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
    if [[ ! -x "$sdk" ]]; then
        curl -fsSL --retry 2 https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -o "$staging/android.zip"
        unzip -q "$staging/android.zip" -d "$staging"
        mkdir -p "$ANDROID_HOME/cmdline-tools"
        mv "$staging/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
    fi
    if [[ ! -f "$ANDROID_HOME/platforms/android-34/android.jar" || ! -x "$ANDROID_HOME/build-tools/34.0.0/aapt" ]]; then
        # sdkmanager closes its input after accepting the licenses.
        "$sdk" --sdk_root="$ANDROID_HOME" --licenses < <(yes) >/dev/null
        "$sdk" --sdk_root="$ANDROID_HOME" "platforms;android-34" "build-tools;34.0.0"
    fi
    gradle --version
)

tools_dir=${THIRKS_TOOLS_DIR:-"$HOME/.cache/thirksiptv"}
export ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-"$tools_dir/android-sdk"}}
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export GRADLE_USER_HOME=${GRADLE_USER_HOME:-"$tools_dir/gradle-cache"}
export ANDROID_USER_HOME=${ANDROID_USER_HOME:-"$tools_dir/android-user"}
export PATH="$tools_dir/gradle-8.7/bin:$PATH"

if [[ ${BASH_SOURCE[0]} == "$0" ]]; then
    thirks_environment
fi
