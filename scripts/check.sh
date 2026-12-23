#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

if [[ ${GITHUB_ACTIONS:-} != true ]]; then
    source scripts/environment.sh
fi

# Gradle's JVM does not read the shell's proxy variables.
proxy_args=()
if [[ -n ${HTTPS_PROXY:-${https_proxy:-}} || -n ${HTTP_PROXY:-${http_proxy:-}} ]]; then
    proxy_options=$(python3 - <<'PY'
import os
from urllib.parse import urlsplit

for protocol in ("http", "https"):
    value = os.getenv(protocol + "_proxy") or os.getenv(protocol.upper() + "_PROXY")
    if value:
        proxy = urlsplit(value)
        if proxy.scheme != "http" or not proxy.hostname or proxy.username or proxy.password:
            raise SystemExit("Configure Gradle's JVM proxy directly for an authenticated or non-HTTP proxy.")
        print(f"-D{protocol}.proxyHost={proxy.hostname}")
        print(f"-D{protocol}.proxyPort={proxy.port or 80}")

bypass = os.getenv("no_proxy") or os.getenv("NO_PROXY", "")
hosts = []
for entry in bypass.split(","):
    host = entry.strip()
    if host.startswith("."):
        hosts.extend([host[1:], "*" + host])
    elif host and ":" not in host and "/" not in host:
        hosts.append(host)
if hosts:
    print("-Dhttp.nonProxyHosts=" + "|".join(hosts))
PY
    )
    if [[ -n "$proxy_options" ]]; then
        mapfile -t proxy_args <<< "$proxy_options"
    fi
fi

exec gradle --no-daemon --build-cache "${proxy_args[@]}" :app:compileDebugSources :app:testDebugUnitTest "$@"
