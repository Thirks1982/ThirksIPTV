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

For smoke and endurance, position manually before starting. Sweep only a known horizontal Home row with space to move. Repeat smoke without sweep for Movies, TV shows, Live, Guide, Sports Centre, Football Focus, catalogue refresh during navigation, search, 60 seconds each of Live and VOD, and 30 manual channel changes. Start capture before playback for first-frame markers. Leave the device in the foreground. The script temporarily requests DEBUG for log.tag.ThirksPerf and restores it on exit. If Fire OS rejects it or logs roll over, markers can be unavailable or incomplete. Keep JSON local.

- OS data includes am start TotalTime, PID (check survival), dumpsys CPU window, app summary KB, available system memory, cumulative gfxinfo counters and rolling framestats durations. Overlapping samples must not be summed. Frame durations are rendering estimates. Measure input separately. Event logs can include expected cold force-stops. Missing events do not establish zero ANRs or crashes. Cross-check the local termination report.
- Candidate markers in ms start at Activity creation for first Compose frame, Home content frame (proxy for usability, confirm focus manually) and full catalogue. Resume begins at onStart. Playback measures selected ExoPlayer requests to first frame, with subsequent buffering transitions. Request counts cover routed calls and art counters cover Home artwork. Refresh covers Xtream sync. Baseline lacks app markers. Record existing Settings diagnostics separately. No raw logs, URLs, serial numbers or screenshots are exported.

## Interpreting this candidate

The comparison reports each build separately. A warm PID change means the process was recreated. Input p95 measures key event time to the next Choreographer callback, a scheduling estimate that excludes display presentation. Search filter time excludes debounce and network time. The image samples cover instrumented Home requests. Missing markers or a short log buffer make counts lower bounds.

The implementation retains the 32 MiB artwork, 48 catalogue page and 128 guide entry ceilings and stricter device tiers. Background work is admitted in stages after local content is interactive. A 30-second limit on navigation deferral applies only while work is otherwise eligible. Alerts, protection checks and durable sync have separate obligations. Progress checkpoints run every 15 seconds during active VOD and on pause, stop and replacement.

Catalogue changes use the existing ordinal key and one transaction. A type keeps its position when contiguous. The mixed-playlist fallback keeps the previous replacement rule. Equal rows skip serialization. The guide uses the existing covering key on channel and start. Exact rolling integer sums preserve the Android 9 blur including alpha. TV hero requests retain w1280 where available. Explicit metadata routes and verification probes keep their isolated connection policies.

Local JVM and host SQLite checks cover logic and query plans. They cannot establish Fire OS performance, graphics, networking, certificate compatibility with a specific installation or physical acceptance. Use the [device checklist](../TEST_PLAN.md#v0240-performance-candidate).
