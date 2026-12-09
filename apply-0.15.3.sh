#!/usr/bin/env bash
# Run from the repository root with both ZIPs there. Creates a branch; never touches main.
set -euo pipefail
shopt -s nullglob
pack=(ThirksIPTV-handover*.zip); oom=(ThirksIPTV-v0*15*3-oom-fix*.zip)
[ ${#pack[@]} -eq 1 ] && [ ${#oom[@]} -eq 1 ] || { echo "STOP: need exactly one of each ZIP here"; exit 1; }
git diff --quiet && git diff --cached --quiet || { echo "STOP: uncommitted changes"; exit 1; }
git switch main && git pull --ff-only
code=$(grep -oP 'versionCode = \K\d+' app/build.gradle.kts)
echo "main is at versionCode $code"
[ "$code" = 29 ] || [ "$code" = 30 ] || { echo "STOP: expected 29 or 30"; exit 1; }
git switch -c fix/v0.15.3-oom
if [ "$code" = 29 ]; then
  unzip -p "${pack[0]}" ThirksIPTV-v0.15.2-stability.zip > /tmp/stability.zip
  unzip -o /tmp/stability.zip
fi
unzip -o "${oom[0]}" app/src/main/java/com/thirks/iptv/PlayerMemory.kt
unzip -p "${oom[0]}" apply_oom_fix.py > /tmp/apply_oom_fix.py
python3 /tmp/apply_oom_fix.py
git add app
git status --short
git diff --cached --stat
echo "Review with: git diff --cached   (nothing is committed or pushed yet)"
