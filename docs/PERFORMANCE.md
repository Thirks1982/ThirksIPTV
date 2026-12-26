# Measuring v0.24 on Fire TV

## Before and after

The [owner's manual v0.23.73 baseline](ThirksIPTV_v0.23.73_FireTV_Baseline.md) is the reference for the Fire TV Cube Gen 3. It was captured on 26 December 2026 via phone ADB shell, build 541001. The signed v0.24.0 retest (build 543001) is pending. Use the existing baseline if already upgraded. Do not downgrade or clear data.

| Measurement | v0.23.73 | v0.24.0 |
|---|---|---|
| Cold OS TotalTime | 3,318 ms, one provisional run | Pending |
| Warm OS TotalTime | First 354 ms. Next five median 264 ms, mean 278.4 ms, range 254–342 ms | Pending |
| Idle Home | Ten two-second top samples at 0.0% CPU, RSS 286M | Pending |
| After browsing | PSS 359,512 KiB, swap PSS 64,244 KiB | Pending |

| Already loaded screen | Frames | Jank | p95 / p99 ms | v0.24.0 |
|---|---:|---:|---:|---|
| Home | 618 | 75.57% | 53 / 69 | Pending |
| Movies | 161 | 59.01% | 22 / 27 | Pending |
| TV shows | 114 | 64.91% | 24 / 27 | Pending |
| Guide | 85 | 76.47% | 29 / 32 | Pending |
| Sports Centre | 119 | 39.50% | 97 / 150 | Pending |

Prioritise Home invalidation, Guide queries and the long Sports Centre frames. These observations cannot establish a cause. Compare each screen with itself. Exclude the discarded eight-frame Home loop, earlier uncontrolled samples, vendor HWC counters and the unconfirmed 175% CPU workload. High input latency is a count. OS TotalTime measures activity launch. Check actual usable Home separately. Repeat the idle Home observation manually with ten top samples two seconds apart. Keep it separate from the script’s dumpsys CPU windows. The short idle sample cannot establish long-term stability. RSS, app PSS, separately reported GPU cache and system memory describe different things. The PID changed between settled and browsed states, so the increase cannot establish a leak.

**Coverage gaps.** HTTP 403 blocked Live playback and channel switches. Defer those tests until provider access works. There is no playback, two-hour idle, four-hour playback, input-to-display, initial catalogue or initial Guide loading baseline. Treat new measurements in those areas as first observations. Preserve VPN policy, one provider connection, settings and history.

## Safe launch protocol

Use macOS Bash 3.2+, Python 3.7+ and platform-tools on PATH from the feature checkout. Select one authorised device with `--serial "$ANDROID_SERIAL"` or export ANDROID_SERIAL. With only one connected device you can omit both. Match device, resolution, source, focus position, catalogue, Add ons, cache warm-up, network, VPN and comparable sports and guide state. Keep JSON local. Back up first and finish playback.

**Repeated force-stops triggered recovery in the manual test.** Both versions mark startup before loading the library and clear the marker after the catalogue settles or on a normal activity stop. Use the updated scripts from this branch even when measuring the earlier APK.

1. Run interactively. For each cold run with a live app, wait for settled Home, hold Back, choose **Close app**, then type `yes` when prompted. Cancel is initially focused. The script never selects a button, kills a process, modifies recovery or clears storage.
2. Android can keep a process cached after the task closes. The script waits up to 60 seconds by default (`--exit-timeout`), checks for absence twice and rechecks before launch. A lingering process, invalid process list, lost connection or unexpected restart stops the run. Never force a cold sample.
3. After a cold launch, confirm usable Home and catalogue completion. If recovery appears, stop with Enter or Ctrl-C and investigate normally. Never confirm a failed launch. A warm resume goes via the launcher and must keep the same PID. The script saves completed runs incrementally.
4. Aim for at least ten valid cold and ten warm observations when feasible. If the process stays cached, reopen normally and use `--warm-only` from settled foreground Home with a separate output file. Use the same settle period for both builds, e.g. `--settle 30` for a large catalogue.

```bash
# Optional only while still on v0.23.73
bash scripts/performance.sh baseline --count 10
# Once upgraded in place to the signed candidate and caches are comparable
bash scripts/performance.sh optimised --count 10
bash scripts/performance.sh compare --fire-tv optimised.json > comparison.md

# Alternative for a cached process
bash scripts/performance.sh optimised --warm-only --count 10 --output warm.json
bash scripts/performance.sh compare --fire-tv warm.json > warm-comparison.md

# Only if both automated captures exist
bash scripts/performance.sh compare baseline.json optimised.json > automated.md
```

The manual comparison reads the owner's tables directly. It shows the single cold reference alongside the candidate median without computing a speedup. It separates the first warm resume and reports a median difference only after at least five more verified warm samples. Legacy captures without verified process state remain available through the ordinary comparison. Use the automated summary for sample counts, minimum, median, p90 and maximum.

## Navigation and memory retest

Manually load and position each specified screen before confirming. Use a movable poster, channel or fixture row with room in the first direction. Each test resets app gfxinfo, alternates Right/Left on Home, Movies and TV shows or Down/Up on Guide and Sports Centre for ten cycles, waits one second after each key and captures immediately. Confirm movement throughout or discard the loop. The original capture ran separately after each loop. ADB and focus checks add overhead. Frame counts and capture windows may differ. Jank changes are percentage points and frame-time changes are milliseconds.

```bash
for screen in home movies tv guide sports; do
  bash scripts/performance.sh navigation --screen "$screen" || break
done
bash scripts/performance.sh compare --fire-tv optimised.json home.json movies.json tv.json guide.json sports.json > comparison.md
```

Take these snapshots **at separate points** on the same process where possible. Record the initial workload, wait for settled Home, then repeat the same browsing sequence. Check PIDs and collect later idle recovery and eviction samples separately. The manual initial workload is uncertain. Compare phases descriptively only. Missing fields appear as dashes.

```bash
bash scripts/performance.sh memory --phase initial
# After Home settles
bash scripts/performance.sh memory --phase settled
# After browsing
bash scripts/performance.sh memory --phase browsed
bash scripts/performance.sh compare --fire-tv initial.json settled.json browsed.json > memory.md
```

## Additional checks

```bash
bash scripts/performance.sh smoke --seconds 60 --output smoke.json
bash scripts/performance.sh endurance --seconds 7200 --output idle.json
# Only after playback access is restored
bash scripts/performance.sh endurance --seconds 14400 --output playback.json
```

Position manually before starting. Capture rapid search, refresh under navigation and Football Focus separately. Once access works, test Live and VOD for 60 seconds each and 30 known-working channel switches. Start capture before selecting the stream. The optional smoke `--sweep` is a different horizontal workload. Exclude it from manual comparisons.

Launch, smoke and endurance runs temporarily request DEBUG for log.tag.ThirksPerf and restore it on exit. Missing or rolled-over logs make counts lower bounds. OS CPU windows, cumulative gfxinfo counters and rolling framestats may overlap. Avoid summing them. Cross-check device-local termination diagnostics for exits, ANRs and crashes. No raw logs, URLs, serial numbers or screenshots are exported.

Candidate markers cover first Compose frame, Home content frame and full catalogue from activity creation, resume from onStart, selected ExoPlayer first frames and subsequent buffering, routed calls, Home artwork and Xtream refresh. The baseline lacks these markers.

## Interpreting this candidate

The comparison reports each build separately. A warm PID change means the process was recreated. Input p95 measures key event time to the next Choreographer callback, a scheduling estimate that excludes display presentation. Search filter time excludes debounce and network time. The image samples cover instrumented Home requests. Missing markers or a short log buffer make counts lower bounds.

The implementation retains the 32 MiB artwork, 48 catalogue page and 128 EPG channel ceilings and stricter device tiers. Background work is admitted in stages after local content is interactive. A 30-second limit on navigation deferral applies only while work is otherwise eligible. Alerts, protection checks and durable sync have separate obligations. Progress checkpoints run every 15 seconds during active VOD and on pause, stop and replacement.

Catalogue changes use the existing ordinal key and one transaction. A type keeps its position when contiguous. The mixed-playlist fallback keeps the previous replacement rule. Equal rows skip serialization. The guide uses the existing covering key on channel and start. Exact rolling integer sums preserve the Android 9 blur including alpha. TV hero requests retain w1280 where available. Explicit metadata routes and verification probes keep their isolated connection policies.

Local JVM and host SQLite checks cover logic and query plans. They cannot establish Fire OS performance, graphics, networking, certificate compatibility with a specific installation or physical acceptance. Use the [device checklist](../TEST_PLAN.md#v0240-performance-candidate).
