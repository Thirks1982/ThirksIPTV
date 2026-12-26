# ThirksIPTV — Fire TV performance baseline
26 December 2026 | v0.23.73 (541001) | Fire TV Cube Gen 3 (owner test context)

## Purpose
Manual pre-overhaul baseline for feature/performance-overhaul and proposed v0.24.0. Captured via phone ADB shell, not the automated benchmark script. No application changes made during testing.

## Startup and resume
- Cold launch: TotalTime 3318 ms, ThisTime 3489 ms, WaitTime 3612 ms. Single provisional sample; repeated force-stops triggered recovery mode. Do not bypass recovery or clear data. Use graceful exit and verify process termination for future cold tests.
- Warm resume: first 354 ms; subsequent five TotalTime samples 342, 264, 268, 254, 264 ms. Median 264 ms, mean 278.4 ms, range 254–342 ms for five-run set. OS activity timings, not usable Home timings.
- Idle Home: ten top samples at two-second intervals all 0.0% app CPU, unchanged CPU time 4:04.13. RSS 286M (not PSS). Short sample only.
- Earlier transient CPU sample: 175% app CPU over 8.896 seconds, 153% user and 21% kernel; workload not confirmed. System CPU 60%, iowait 8.9%, kswapd 19%.

## Navigation
Reset gfxinfo before each test. Highlight poster/fixture/channel row; alternate right/left (Home, Movies, TV shows) or down/up (Guide, Sports Centre), ten cycles, one-second sleep after each press. Capture gfxinfo separately after loop. Screen already loaded; does not measure initial loading. Different workloads and capture windows; vendor HWC counters appear cumulative and are excluded from isolated comparisons.

| Screen | Frames | Janky | Median ms | P90 ms | P95 ms | P99 ms | Missed Vsync | High input latency count | Slow UI count | GPU cache MB (reported) |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| Home | 618 | 467 (75.57%) | 17 | 36 | 53 | 69 | 11 | 530 | 54 | 21.14 |
| Movies | 161 | 95 (59.01%) | 17 | 21 | 22 | 27 | 0 | 107 | 37 | 31.88 |
| TV shows | 114 | 74 (64.91%) | 17 | 23 | 24 | 27 | 0 | 69 | 36 | 42.35 |
| Guide | 85 | 65 (76.47%) | 17 | 26 | 29 | 32 | 0 | 62 | 22 | 41.52 |
| Sports Centre | 119 | 47 (39.50%) | 12 | 34 | 97 | 150 | 8 | 59 | 19 | 43.13 |

Earlier uncontrolled graphics samples: 484 frames, 81.40% jank, median 69 ms, P95 250 ms, P99 900 ms; later cumulative 837 frames, 67.86% jank, median 21 ms, P95 200 ms, P99 950 ms. Not isolated workloads. A first Home loop produced only eight frames and was discarded because movement was not confirmed. High input latency counts are not latency durations.

## Memory
Values below are raw KiB from dumpsys meminfo; summary categories used consistently.

| Metric | Initial PID 26796 | Settled PID 26796 | After browsing PID 29998 |
|---|---:|---:|---:|
| Total PSS | 165061 | 230308 | 359512 |
| Java heap | 40524 | 83736 | 119884 |
| Native heap | 22608 | 38312 | 75648 |
| Code | 75676 | — | 41012 |
| Graphics | 9108 | 9260 | 21428 |
| Swap PSS | 74 | 2460 | 64244 |
| SQLite memory | 6594 | 5643 | 6864 |

Final PSS 351.1 MiB; swap PSS 62.7 MiB; combined 413.8 MiB. Final native heap allocated 80824 KiB, Dalvik allocated 100480 KiB. Catalogue DB 39448 KiB, EPG DB 22432 KiB. Final GPU cache reported separately by gfxinfo 43.13 MB; do not add to PSS as independent memory. Initial workload uncertain; process restart between settled and final measurements prevents a controlled leak conclusion.

Earlier system snapshot: MemTotal 2023052 KiB, MemAvailable 755556 KiB, SwapTotal 511996 KiB, SwapFree 221176 KiB. Not a simultaneous final snapshot.

## Implications and retest
- Prioritise Home regrouping/invalidation and Guide EPG work; Sports Centre has the worst tail latency in controlled navigation samples, despite lowest jank rate. Measurements do not prove root causes.
- Retain existing artwork/cache limits initially; measure memory pressure, cache eviction and repeated browsing/idle recovery. Do not assume leak or increase cache limits on these data.
- Compare same device, resolution, source, focus position, catalogue, VPN policy and comparable sports/EPG state. Capture gfxinfo immediately after loop in future and document timing difference. Record actual usable Home separately from OS launch timing.
- Benchmark script should support explicit ADB serial and graceful cold-launch testing without triggering recovery mode. At least ten valid cold/warm samples where feasible.
- Live playback/channel switching blocked by HTTP 403; no playback baseline. Defer until provider access works. No 2-hour idle or 4-hour playback endurance baseline, no direct input-to-display latency measurement, no initial catalogue/Guide loading timing. Do not claim these tests passed.
- Preserve VPN fail-closed policy, single provider connection, settings/history and signed upgrade compatibility. Repeat manual benchmarks on integrated signed test APK before judging improvements.
