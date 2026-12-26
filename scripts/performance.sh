#!/bin/bash
# macOS Bash 3.2. Only numeric samples and public build properties are persisted.
set -eu
exec python3 -B "$(dirname "$0")/performance.py" "$@"
