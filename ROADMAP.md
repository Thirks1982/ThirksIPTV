# Approved development roadmap

## Current Google AI test branch

Owner accepted the Home stability and loading fixes on main through ea91e49. AI.1 infrastructure and the 0.24.1 AI.2 details actions for combat, movie and TV artwork, broadcaster listings and missing venues are under review. Keep paid automation locked until three-device coordination, billing and owner acceptance. See AI_DATA.md for current defaults and limits.

## Current roadmap — 0.23.67 (3b3ae90), 23 December 2026

This sequence supersedes historical priorities below. Follow AGENTS.md and DECISIONS.md; feature branches for app work, owner acceptance before advancing. External review findings require source verification; shipped is not device acceptance.

**Performance optimisation starts with [Milestone 0A — Fire TV Home stability and unexpected termination diagnostics](docs/FIRE_TV_HOME.md).** Include it in the next planned performance test APK before increasing artwork resolution or cache budgets. Reuse the measurement and artwork work in phases 6 and 8.

1. **Cross-device sync — implemented.** Retain recovery, conflict and three-device acceptance refinements. AI lease is a Phase 5 prerequisite.
2. **Startup and core networking.** Initial tuning shipped 0.23.62–0.23.64. Before YouTube/Gemini, consolidate reported 16 HttpURLConnection files onto shared OkHttpClient (route-specific configuration where required; preserve VPN, redirects and credential isolation); stream Xtream.kt large catalogues with JsonReader instead of readText(); move Epg.kt network outside SQLite transactions, resolve nested Store/Epg lock risk and reported ten-minute empty error cache; fix M3u.kt comma-containing channel names. Test regressions and measure startup.
3. **TVmaze/TMDB — shipped.** 0.23.66 TVmaze shows and UK digital movies; 0.23.67 Not interested. See docs/RELEASE_DISCOVERY.md. Verify sampled movie coverage, GB JustWatch offers, season/episode availability and upcoming-to-recent promotion. Missing evidence is unknown.
4. **YouTube — research nearly complete.** 27 approved channels; verify IDs, uploads feeds, official trailers/highlights and combat promoter thumbnails associated with videos, regional/Fire TV playback, attribution and caching terms. Configurable feeds, spoilers and quotas; no Gemini dependency.
5. **Gemini — research complete.** 0.23.65 Google AI Settings, encrypted local key and manual connection check shipped. Hard prerequisite before scheduled paid calls on three devices: encrypted Dropbox /thirks-ai-v1.tip leader lease using rev + strict_conflict, append-only UUID usage ledger, deduplication and shared budget reservations. Conflict aborts before paid call; handle expiry, interrupted calls and offline failure. Then combat artwork fallback, capped favourite/featured broadcasters, on-demand Flash Lite NL filters, ambiguous matching, opt-in recs and manual redacted diagnostics. Free sources first; residual release gaps only. £0.50/month target, £0.40 warning, automatic pause at £0.50; explicit manual override, no auto top-up. See AI_DATA.md.
6. **Billing calibration and three-device acceptance.** Reconcile one week estimated vs actual AI Studio billing; calibrate FX/VAT multiplier and projected monthly spend <= £0.50. Verify lease conflict prevents duplicate spend across TVs and mobile, including budget reservations and offline failure. Record Cube Gen 3 cold-start and peak memory (HomeDiagnostics.describe(), DeviceMemory.describe()). Owner acceptance gate.
7. **Production release + R8 — deferred.** Explicit approval after hardening 1–5 and Phase 6 acceptance. Feature branch: scripts/release.sh and CI move from :app:assembleDebug to signed non-debuggable minified release. Preserve signing certificate, increasing version code, keep rules and full device regression below. Benchmark performance; speedup not guaranteed.
8. **Native 4K and visual polish.** Optional separately approved quick wins: remove reported HomeCards.kt:72 1280x720 cap; upgrade TMDB backdrop/title logo and WhereToWatch.kt w92 provider logo sizes; verify/fix DeviceMemory.init() discarding tiered cacheBudget up to 64 MiB; trial RGB_565 for suitable opaque low-memory backdrops and smoother scrims (preserve colour precision where needed). Size to actual UI canvas, not video output; never force 4K. Preserve low-RAM safeguards. SoftBackdrop.kt API 31+ GPU blur, bounded older Fire OS fallback/dithering, hairline glass borders, typography, portrait TopCenter/fit and aspect checks. Preserve high contrast focus default. Verify Cube Gen 3 UI resolution, memory and cold start; source-backed previews and approval before wider redesign.
9. **Repo hygiene — low priority after 4K.** Split MainActivity.kt and Sports.kt by feature, separate one-off ktfmt PR, audit obsolete root zip/apply-*.sh before pruning.

## Historical roadmap and retained acceptance constraints

## Separate follow-up pending owner approval — production release build

Start only after hardening points 1–5 have passed review and physical testing. Enable release minification in `app/build.gradle.kts`. Verify R8 keep rules for Gson, Media3/ExoPlayer, WireGuard, Coil and ZXing. Update `scripts/release.sh` and `android.yml` to build and sign the release APK. Match the installed signing certificate and use an increasing version code. Never commit signing keys or secrets. Stop if an upgrade would require uninstalling or losing settings.

Require the [device regression checklist](TEST_PLAN.md#hardening-device-regression) on Fire TV Cube Gen 3 and Android mobile before merging. Repeat against the minified release candidate.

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

## Phase 8 — Universal search, watchlist and recommendations

References: D069–D072, D077–D079. Shared identity, deduplicated discovery, watchlist/history, Next Up, collections and available-content recommendations.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

## Phase 9 — Streaming service deep links

References: D037–D043. Installed UK services, exact episode/movie targets, Prime Channels, explicit fallback and diagnostics.

Exit: targeted automated checks where feasible, update-only device checklist, owner feedback and documented remaining gaps.

## Phase 10 — Phone companion and cross-device playback transfer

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
