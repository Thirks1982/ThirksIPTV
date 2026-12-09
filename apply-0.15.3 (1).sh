#!/usr/bin/env bash
# Run from anywhere inside the repository. Creates a branch; never touches main, never commits or pushes.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
echo "Repository: $PWD"
find_zip() { find . -maxdepth 3 -iname "$1" -not -path './.git/*' -not -path './app/*' | head -1; }
oom=$(find_zip '*oom-fix*.zip')
[ -n "$oom" ] || { echo "STOP: no *oom-fix*.zip found in this repository. ZIPs seen:"; find . -maxdepth 3 -iname '*.zip' -not -path './.git/*'; echo "(if none: upload the OOM fix ZIP to the repo folder, or run: git pull)"; exit 1; }
echo "OOM fix ZIP: $oom"
git diff --quiet && git diff --cached --quiet || { echo "STOP: uncommitted changes to tracked files"; exit 1; }
git switch main && git pull --ff-only
code=$(grep -oP 'versionCode = \K\d+' app/build.gradle.kts)
echo "main is at versionCode $code"
[ "$code" = 29 ] || [ "$code" = 30 ] || { echo "STOP: expected 29 or 30"; exit 1; }
if [ "$code" = 29 ]; then
  s=$(find_zip '*v0.15.2-stability*.zip'); p=$(find_zip '*handover*.zip')
  if [ -n "$s" ]; then cp "$s" /tmp/stability.zip
  elif [ -n "$p" ]; then unzip -p "$p" ThirksIPTV-v0.15.2-stability.zip > /tmp/stability.zip
  else echo "STOP: main is at 29, so I need the v0.15.2 stability ZIP or the handover pack"; exit 1; fi
fi
git switch -c fix/v0.15.3-oom
[ "$code" = 29 ] && unzip -o /tmp/stability.zip
unzip -o "$oom" app/src/main/java/com/thirks/iptv/PlayerMemory.kt
unzip -p "$oom" apply_oom_fix.py > /tmp/apply_oom_fix.py
python3 /tmp/apply_oom_fix.py
git add app
git status --short
git diff --cached --stat
echo "Done. Review with: git diff --cached   (nothing is committed or pushed yet)"
