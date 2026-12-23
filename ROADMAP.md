# Approved development roadmap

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
