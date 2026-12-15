#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
status=${1:?Usage: report.sh STATUS [APK_URL] [BASE_COMMIT] [VERSION] [VERSION_CODE]}
apk_url=${2:-Unavailable}
base=${3:-}
version=${4:-$(sed -n 's/^[[:space:]]*versionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts)}
code=${5:-}
printf 'Version: %s\nBuild number: %s\nAndroid version code: %s\nBuild status: %s\nAPK URL: %s\nChanged files:\n' \
    "$version" "${GITHUB_RUN_NUMBER:-Local}" "${code:-Unavailable}" "$status" "$apk_url"
if [[ -n "$base" ]] && git cat-file -e "$base^{commit}" 2>/dev/null; then
    git diff --name-only "$base" HEAD --
elif [[ ${GITHUB_ACTIONS:-} == true ]]; then
    git diff-tree --root --no-commit-id --name-only -r -m HEAD | sort -u
else
    { git diff --name-only HEAD --; git ls-files --others --exclude-standard; } | sort -u
fi
