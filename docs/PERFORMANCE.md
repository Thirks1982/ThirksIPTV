# Measuring v0.24 on Fire TV

Use macOS Bash 3.2 or newer, Python 3.7+ and platform-tools on PATH. Select one authorised device (ANDROID_SERIAL if necessary). Run from the repository root. Keep settings, catalogue, display, network and cache warm-up consistent. Back up first and use an upgrade-compatible build. Finish playback before the cold test. Launch runs force-stop the package without clearing storage. Each pair returns to the launcher before resuming. Use --settle 30 if catalogue loading exceeds 12 seconds.

```sh
bash scripts/performance.sh baseline --count 10
# Install signed candidate in place and warm caches
bash scripts/performance.sh optimised --count 10
bash scripts/performance.sh compare baseline.json optimised.json > comparison.md
bash scripts/performance.sh smoke --seconds 60 --sweep 6 --output home.json
bash scripts/performance.sh endurance --seconds 7200 --output idle.json
bash scripts/performance.sh endurance --seconds 14400 --output playback.json
```

For smoke and endurance, position manually before starting. Sweep only a known horizontal Home row with space to move. Repeat smoke without sweep for Movies, TV shows, Live, Guide, Sports Centre, Football Focus, catalogue refresh during navigation, search, 60 seconds each of Live and VOD, and 30 manual channel changes. Start capture before playback for first-frame markers. Leave the device in the foreground. The script temporarily requests DEBUG for log.tag.ThirksPerf and restores it on exit. If Fire OS rejects it or logs roll over, markers can be unavailable or incomplete. Start candidate with a launch run first so its process sees the opt-in. Keep JSON local.

- OS data includes am start TotalTime, PID (check survival), dumpsys CPU window, app summary KB, available system memory, cumulative gfxinfo counters and rolling framestats durations. Overlapping samples must not be summed. Frame durations are rendering estimates, not input latency. Event logs can include expected cold force-stops. Missing events do not establish zero ANRs or crashes. Cross-check the local termination report.
- Candidate markers in ms start at Activity creation for first Compose frame, Home content frame (proxy for usability, confirm focus manually) and full catalogue. Resume begins at onStart. Playback measures selected ExoPlayer requests to first frame, with subsequent buffering transitions. Request counts cover routed calls and art counters cover Home artwork. Refresh covers Xtream sync. Baseline lacks app markers. Record existing Settings diagnostics separately. No raw logs, URLs, serial numbers or screenshots are exported.
