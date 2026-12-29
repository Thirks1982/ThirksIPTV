#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
if [[ ${GITHUB_ACTIONS:-} != true ]]; then
    printf '%s\n' 'Push the approved release commit to main and use its Build ThirksIPTV APK run. Use workflow dispatch only when a new run is explicitly needed.'
    exit 2
fi
exec gradle --no-daemon --no-build-cache -Dorg.gradle.jvmargs="-Xmx4500m -Dfile.encoding=UTF-8" --max-workers=2 -Pkotlin.compiler.execution.strategy=in-process :app:assembleRelease --stacktrace
