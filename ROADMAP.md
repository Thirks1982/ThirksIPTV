# Approved development roadmap

## Current reconciliation — 31 December 2026 · 0.24.37

Owner-approved next phase (31 December): Playback & Guide refinement before native 4K/Settings. Audit existing implementation first. High: compact translucent minimum VOD banner, aspect detection, dialogue enhancement and night-mode dynamic range compression (device-local, preserve passthrough by default), IntroDB manual intro/recap/credits skips for movies and episodes. Retain unusual/overlapping valid timings and offer each button; never auto-skip conflicts or known post-credit scenes. Explicit terminal credits skip uses existing watched/progress completion and TV Next Up. Five owner API samples returned credits; actual stream alignment and API terms remain unverified. Medium: audio/subtitle preferences, compatible subtitle discovery, EPG reminders, sleep timer. Low: catch-up calendar. Super-low: recording. Preserve VPN, single connection and existing acceptance gates. No additional streams or background video analysis.


Owner update 1 January 2027: combine Playback & Guide refinement and expanded Sonos audio controls into one next phase, before native 4K/Settings. Audit current source and reconcile shipped functionality versus outstanding device acceptance before implementation; do not rebuild existing controls. Reuse linked Sonos Night Sound, add verified Speech Enhancement and surround controls, and capability-gate provisional subwoofer, height, bass and treble controls. See BACKLOG.md for API evidence and acceptance requirements. Existing individual priorities remain unless explicitly changed; no implementation requested in this documentation update.

Unified Discovery and My Library, dynamic streaming collections, Live TV/EPG refinement and recent VOD selection changes are shipped; device acceptance remains in BACKLOG.md. Source review confirms existing Home catalogue/group pinning, rename/reorder/hide/remove, per-row sizing, Favourite Channels and backup preference fields. Do not schedule a standalone rebuild of these features. Retain residual recommendation work and device verification.

Owner-approved Sports Centre priority remains daily broadcaster discovery (confirmed UK broadcasters first) and shared permitted API-derived broadcaster/artwork caching via encrypted Dropbox, ahead of visual refinement. Temporarily progress other backlog work while live football acceptance is impractical.

Owner decision 31 December: standalone Dropbox audit, recovery/conflict refinement and device management are low priority and deferred; retain existing sync and outstanding acceptance checks. Feature-specific shared sports caching remains approved. Proposed next sequence (not new feature approval): native 4K and Settings refinement; return to Sports Centre when practical; residual recommendations, recording/reminders and remaining approved playback enhancements. Reproduce the reported artwork selection regression before further artwork enhancements. Paid AI automation remains gated; code hygiene remains low priority. Audit existing source before each change and preserve all physical acceptance checks. This reconciliation supersedes older priority statements below, which remain for historical context.

## Owner priority · Live TV and EPG · 0.24.35

Refine the existing Continue Watching, Channels and Guide screens together with the playback picker and quality controls. Reuse the v0.24.34 worker index, local EPG batches, channel learning and protected playback path. Keep active navigation local. Device acceptance is pending. Programme reminders remain a separate item pending a working scheduling path. No recording changes.

## 0.24.17 — startup and playback integration

The cold launch now presents local content while preparing Home. The release adds foreground work coordination, asynchronous Live snapshots, Guide batches, event-driven AV updates and incremental catalogue persistence. See [Cube checks](docs/FIRE_TV_HOME.md). Device acceptance and the 1,500 ms target remain open. Keep the existing memory and paid AI limits.

## Current status — 0.24.12

Owner accepted the Home stability and loading fixes on main through ea91e49. AI.1 infrastructure and AI.2 details actions are implemented on main; owner reports local and AI poster selection failures. Prioritise end-to-end artwork selection, persistence and display regression verification before further artwork enhancements. Device acceptance remains open. Keep paid automation locked until three-device coordination, billing and owner acceptance. See AI_DATA.md for current defaults and limits.

## Current roadmap — reconciled 28 December 2026

This sequence supersedes historical priorities below. Follow AGENTS.md and DECISIONS.md; direct-to-main delivery per AGENTS.md, owner acceptance before advancing major phases. External review findings require source verification; shipped is not device acceptance.

**Performance optimisation starts with [Milestone 0A — Fire TV Home stability and unexpected termination diagnostics](docs/FIRE_TV_HOME.md).** Include it in the next planned performance test APK before increasing artwork resolution or cache budgets. Reuse the measurement and artwork work in phases 6 and 8.

1. **Cross-device sync — implemented.** Retain recovery, conflict and three-device acceptance refinements. AI lease is a Phase 5 prerequisite.
2. **Startup and core networking — shipped.** Shared OkHttp, streaming Xtream parsing, batched XMLTV staging and comma-safe M3U parsing shipped by 0.23.71. Retain networking and device acceptance checks in BACKLOG.md.
3. **TVmaze/TMDB — shipped.** 0.23.66 TVmaze shows and UK digital movies; 0.23.67 Not interested. See docs/RELEASE_DISCOVERY.md. Verify sampled movie coverage, GB JustWatch offers, season/episode availability and upcoming-to-recent promotion. Missing evidence is unknown.
4. **YouTube — partial integration shipped; device acceptance pending. See docs/YOUTUBE.md.** 27 approved channels; verify IDs, uploads feeds, official trailers/highlights and combat promoter thumbnails associated with videos, regional/Fire TV playback, attribution and caching terms. Configurable feeds, spoilers and quotas; no Gemini dependency.
5. **Gemini — AI.1 and AI.2 implemented, acceptance pending.** 0.23.65 Google AI Settings, encrypted local key and manual connection check shipped. Hard prerequisite before scheduled paid calls on three devices: encrypted Dropbox /thirks-ai-v1.tip leader lease using rev + strict_conflict, append-only UUID usage ledger, deduplication and shared budget reservations. Conflict aborts before paid call; handle expiry, interrupted calls and offline failure. Then combat artwork fallback, capped favourite/featured broadcasters, on-demand Flash Lite NL filters, ambiguous matching, opt-in recs and manual redacted diagnostics. Free sources first; residual release gaps only. £0.50/month target, £0.40 warning, automatic pause at £0.50; explicit manual override, no auto top-up. See AI_DATA.md.
6. **Billing calibration and three-device acceptance.** Reconcile one week estimated vs actual AI Studio billing; calibrate FX/VAT multiplier and projected monthly spend <= £0.50. Verify lease conflict prevents duplicate spend across TVs and mobile, including budget reservations and offline failure. Record Cube Gen 3 cold-start and peak memory (HomeDiagnostics.describe(), DeviceMemory.describe()). Owner acceptance gate.
7. **Production release and R8 — 0.24.18.** The owner accepted 0.24.17 and separately approved this packaging change. Keep debug development builds. [Production signing, shrinking and trace recovery](docs/PRODUCTION.md) use the existing main workflow. Physical upgrade and comparative performance checks remain open.
8. **Native 4K and visual polish.** Optional separately approved quick wins: remove reported HomeCards.kt:72 1280x720 cap; upgrade TMDB backdrop/title logo and WhereToWatch.kt w92 provider logo sizes; verify/fix DeviceMemory.init() discarding tiered cacheBudget up to 64 MiB; trial RGB_565 for suitable opaque low-memory backdrops and smoother scrims (preserve colour precision where needed). Size to actual UI canvas, not video output; never force 4K. Preserve low-RAM safeguards. SoftBackdrop.kt API 31+ GPU blur, bounded older Fire OS fallback/dithering, hairline glass borders, typography, portrait TopCenter/fit and aspect checks. Preserve high contrast focus default. Verify Cube Gen 3 UI resolution, memory and cold start; source-backed previews and approval before wider redesign.
9. **Repo hygiene — low priority after 4K.** Split MainActivity.kt and Sports.kt by feature, separate one-off ktfmt change, audit obsolete root zip/apply-*.sh before pruning.

## Historical roadmap and retained acceptance constraints

## Original production proposal — superseded by the 0.24.18 decision

Start only after hardening points 1–5 have passed review and physical testing. Enable release minification in `app/build.gradle.kts`. Verify R8 keep rules for Gson, Media3/ExoPlayer, WireGuard, Coil and ZXing. Update `scripts/release.sh` and `android.yml` to build and sign the release APK. Match the installed signing certificate and use an increasing version code. Never commit signing keys or secrets. Stop if an upgrade would require uninstalling or losing settings.

Require the [device regression checklist](TEST_PLAN.md#hardening-device-regression) on Fire TV Cube Gen 3 and Android mobile before production acceptance. Repeat against the minified release candidate.

Owner-approved order, 15 December 2026. No committed release dates or version numbers. Essential dependencies may be implemented earlier with explanation. Audit before each phase; do not repeat shipped work. Obtain owner testing feedback before advancing major phases.

## Phase 1 — Bug fixes, remote focus and playback stability

References: D044–D054, D057–D058, D067, D086. Audit latest release; reproduce remote focus jumps, search keyboard, black screen/audio-only, buffering, rotation and diagnostics. Preserve ExoPlayer/HLS and Android Native option; bounded recovery and verified badges.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

## Phase 2 (parked) — VPN protection, split tunnelling and recovery

References: D025–D036. Verify existing WireGuard and routing before extending; implement final defaults, session override and strict mode, direct Dropbox/trailer routing safely.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

## Phase 3 (parked) — Dropbox backup, sync and device management

References: D001–D011. Manual encrypted backup/selective restore first, then device pairing/cloning, automatic sync, retention and optional VPN sharing. No automatic sync until restore passes.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

## Phase 4A — Unified catalogues and matching

Owner priority update supersedes the original sequence. Keep current Dropbox and VPN behaviour. Retain all outstanding requirements in the backlog.

Combine visible IPTV and configured Add ons catalogues in Movies and TV shows. Match conservatively, retain every underlying source and use the existing detail and playback paths. Stop for Fire TV and Android mobile feedback.

## Phase 4B — Unified details and source selection

References D092–D096, D078–D079. Includes on-demand catalogue search, normalization fixes, movie and episode source selection, resume and installed services. Device acceptance gates further development.

Phase 4A/4B follow-up remains in the backlog while Phase 5A–C takes priority.

## Phase 5A–C — Live TV channel merging, quality and playback learning

Phase 5A–C is the current priority. Merge eligible Live TV quality variants while retaining original sources and group memberships. Share favourites, recent history, preferred source and quality options across groups. Learn stream characteristics during normal playback, without probing.

The owner performs Fire TV and Android device testing. Advanced automatic fallback and Dropbox integration remain deferred to Phase 5D/E.

## Phase 4C and 4D — People, history and watchlist (deferred)

Keep the remaining Phase 4 refinements in the backlog. Phase 4C covers cast biographies, directors and filmographies. Phase 4D covers comprehensive viewing history and watchlist changes.

## Phase 6 — Dark glass UI and navigation improvements

References: D050, D055–D068. Cinematic Home, floating menu, consistent focus, guide/mini player, responsive settings, mobile PiP/rotation.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

## Phase 7 — Hybrid Football and Sports Centre

References: D012–D024, D074. ESPN standard data, on-demand enrichment, quota protection, shared match centre, overlays and channel matching.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

## Phase 8 — Unified Discovery and My Library

References: D069–D072, D077–D079 and D109–D112. One Search route, personal library shelves, branded service navigation, Worldwide discovery and UK-only catalogue browsing share the existing title and playback paths. Available-content recommendations and other outstanding discovery enhancements stay on the backlog.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

## Phase 9 — Streaming service deep links

References: D037–D043. Installed UK services, exact episode/movie targets, Prime Channels, explicit fallback and diagnostics.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

## Phase 10 — Phone companion and cross-device playback transfer (parked indefinitely)

Owner decision 31 December: super-low priority; existing separate ADB remote and Dropbox sync cover practical needs. Avoid single-connection handoff risk. No implementation without renewed owner approval.

References: D075–D076. Reuse authenticated pairing; app-only remote, confirm transfer and release prior stream; recover if failed.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

## Phase 11 — IPTV recording, catch-up and remaining enhancements

References: D080–D081, D085–D088, D090. Local recording subject to permission/allowance/storage; reminders, sleep timer, subtitles, audio preferences, skip intro/credits and catch-up.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

Deferred: D073 multiview, D082 profiles, D083 parental controls, D084 Trakt, D089 local media. See [DECISIONS.md](DECISIONS.md) for defaults and [BACKLOG.md](BACKLOG.md) for historical implementation evidence.

## 0.21.50 · Phase 4 acceptance backlog

Phase 4A/4B stabilisation awaits Fire TV and Android mobile feedback. Keep automatic probing off by default. Check the single-connection handoff and catalogue consistency in TEST_PLAN.md before considering Phase 4C. Further VPN and Dropbox work remain parked.

## 0.21.51 · Hotfix acceptance

The immediate gate is cold startup and repeated navigation on AFTGAZL and Android mobile with existing user data. Verify the single-session provider separately. Await owner feedback before any additional Phase 4 work.

- 0.24.11 · Manual grouped combat artwork and encrypted, owner-approved poster sharing implemented. Three-device review pending.
