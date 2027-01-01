# ThirksIPTV — Active backlog

## Unified Discovery and My Library · 0.24.37

- [ ] On Android 9 Fire TV and Cube, verify Search from main navigation, catalogues and hubs. Exercise all seven filters, fast query changes, offline results, Back and IME dismissal, held OK, focus/scroll restoration, source options and separate Live TV and person details. Repeat on portrait and unfolded devices.
- [ ] Verify five branded hub selectors, Worldwide and UK only, cached-first refresh, collection and full catalogue navigation. Confirm collection-only results show unknown local availability and compare local subscription, rental and Prime Video Channel options in Where to Watch. Recheck Netflix UK chart import and row order.
- [ ] Verify Watchlist, Favourites, Continue Watching, Next Up and Watched / History from IPTV, Add ons, Home and hubs. Check exact episode labels and resume, season rollover, unavailable episodes, Surprise Me isolation, sorting, reset confirmation and returned focus after removal.
- [ ] Reconcile Progress, History, Watchlist, Favourites and display preferences over encrypted Dropbox between upgraded TV and mobile, including offline edits, tombstones and a legacy archive. Verify the signed in-place update, startup responsiveness, hardware-local settings and protected single-connection playback.
- [ ] Measure classification coverage outside the Disney+ pilot as service metadata becomes available. Add reviewed movie Originals evidence where public metadata does not establish platform origin. Check Worldwide sample coverage in additional markets and physical native 4K rendering.

## Football Focus and VOD selection · 0.24.36

- [ ] Force-stop with a live pin and independent alerts configured. Reopen, check Football Focus diagnostics, retry after provider failure, and verify scorer alerts over Live TV, movies and episodes. Check flip and return with VPN loss and a single-connection account.
- [ ] On Fire TV, follow Continue Watching into Add-on movie and episode details, activate Resume last link, and check exact episode and position after restart. Check expired links, failed replacements, and equivalent entry points from the library, catalogues and service hubs.
- [ ] Verify remote focus, English evidence labels and opt-in inferred English, separate custom size limits, episode packs and unknown sizes. Check Change stream, autoplay, Surprise Me and encrypted Services/Progress sync on a paired device.

## Live TV and EPG · 0.24.35

- [ ] Fire TV 1080p and supported 4K, portrait and unfolded. Test navigation across time, Now, dates, search, group order, favourites, empty EPG, return focus, synopsis scrolling and archive eligibility. Check merged and separated variants and shared recent history across refresh and Dropbox restore.
- [ ] Test both engines with VPN loss, rapid changes, mini/full return, AV evidence, Football Focus alerts and game return. Verify no simultaneous requests, focus-triggered network discovery, UI-thread network cleanup or repeated opens on layout changes.
- [ ] Compare large catalogue cold startup and settled navigation with 0.24.34. Owner reported responsive navigation and no further random crashes during testing. One cached cold launch logged 2,914 ms live indexing and 15,182 ms to interactive Home.

## Live channel preparation · 0.24.34

- [ ] On Android 9 Fire TV compare first launch after update with a process restart on the same large catalogue. Record ThirksPerf live_prepare_ms or live_restore_ms, live_build_ms, live_index_ms and home_interactive. Check remote navigation during preparation, Live TV counts, Settings to Home, stable focus when live rows arrive and absence of spurious recovery.
- [ ] Confirm manual merges, separated feeds, quality choices, hidden groups, recent channels, favourites and sports matches after restart and after provider edits. Check recovery version labels and peak memory under pressure.

## Playback protection and responsiveness · 0.24.33

- [ ] Verify Ask, Require, Auto and Optional on Android 9 Fire TV and phone. Test disconnected launch, revoked consent, tunnel loss, manual disconnect, both engines, Live TV, catch-up, IPTV, Add ons, saved links, hubs, switches, shuffle and autoplay. Confirm no protected media requests before verification and no overlapping sessions.
- [ ] Repeat the post-install remote input sequence from PID 29544 on build 586001 with a large cached catalogue. Check startup stages, stable Home, live variants, favourites, recent history, sports channels and playback. Inspect StrictMode during cancellation and TLS shutdown. Read the full report using Up and Down.
- [ ] Check hub shelf alignment after repeated vertical presses and return from details. Verify episode labels and resolution fallback with strict filters, minimum quality, saved defaults and Services sync.

## Launch and streaming hubs · 0.24.32

- [ ] First verify signed in-place launch on SM-F971B API 37 and Android 9 Fire TV, including recovery to Home and Settings. Build 585001 overwrote the Home string register with the inspection flag in the optimised App method at DEX offset 0x184e, then failed verification at 0x1910. Check Back, details, playback, VPN and focus after the session state extraction.
- [ ] Check cold, warm, offline, slow and failed update lookup, Later, review, install and cancellation. Confirm no Home refresh while reviewing. Measure Cube Gen 3 time to usable Home, inspect frame pacing, reduced motion, three-second quotes, cached rows and focus through delayed refresh.
- [ ] Check nine standard posters across two full shelves at 1080p and supported native 4K, including rank labels, progress, large density, horizontal scroll, rapid vertical navigation and return from details. Confirm touch grids in portrait and unfolded landscape.

## VOD details and playback · 0.24.31

- [ ] Owner acceptance on Android 9 Fire TV, Cube, phone and unfolded display. Check hero cropping, logo fallback, cached entertainment videos, long metadata scrolling, focus return and memory. Verify hub details and episode-specific external links.
- [ ] On a single-connection account, verify active stream dismissal, VPN loss, handoff, failed replacement recovery, resume and compatible tracks on both engines. Check StrictMode for network cleanup.
- [ ] Check signed upgrade, encrypted Services and Progress sync, mandatory language filters, season rollover, cancelled countdown and shuffle history. Verify real provider release labels against title and episode IDs.

## Dynamic streaming collections · follow-up verification

Dynamic rules extend the reviewed title mappings in `HubServices.kt`. The Disney+ pilot baseline and Worldwide scope are recorded in DECISIONS.md. Earlier collection acceptance items remain open.

- [ ] Confirm live movie and TV coverage and request volume beyond the Marvel and Pixar pilot across Disney, Star Wars, National Geographic, HBO Max brands, Apple Originals and Paramount+ brands.
- [ ] Verify company, network, collection and keyword rules against known Original and licensed titles. Exercise reviewed fallback gaps and check that UK only requires confirmed direct membership while Worldwide can show a match with unknown local availability. Verify offer types in Where to Watch.
- [ ] Check that weekly and manual refreshes reuse canonical evidence, artwork and in-flight requests. Measure request and memory budgets on Fire TV. Interrupt a bulk refresh and verify previous results and focus remain usable.
- [ ] Test a new film and show outside the lists appearing automatically, false positives, cross-service reuse, deduplication, confirmed removals and offline recovery. Verify collection grids against search on mobile and Fire TV. Check focus, playback, Netflix and standard rows remain unchanged.

## Streaming Service Hubs · 0.24.30

- [ ] Check the expanded Marvel film selection against cached Disney+ UK movies on upgrade.
- [ ] Recheck Disney+ overlap, concurrent movie and TV refreshes and resume on device. Confirm staged title counts and failure location.

- [ ] Verify independent service visibility, live GB provider coverage, editorial collections, sync and Netflix checkpoint upgrade on devices.
- [ ] Test pinned pane, My Library, remote focus, mobile rotation, low-memory artwork, installed app links and protected resume on signed upgrade.

## Netflix UK · 0.24.25

- [x] Owner approved Stage 1 visuals. Netflix hub, configurable navigation and 21 row preferences, shared local GB catalogue, unified details and encrypted UI preferences implemented.
- [ ] Verify first-sync previews and checkpoint resume after switching apps, playback and restart. Confirm tab retention after leaving Netflix.
- [ ] Owner device acceptance pending. Check signed upgrade, idle first refresh, low-memory Fire TV, focus and scroll return, touch layouts, offline cache, cross-device settings and protected playback.
- [ ] Validate live TMDB coverage and installed Netflix handling. Official weekly charts currently require manual country TSV import. Automatic access needs explicit permission. Unverified Originals, New Episodes and Coming Soon stay hidden pending reliable UK evidence.

## Fire TV network cleanup · 0.24.23

- [ ] Verify Home, playback and VPN refresh on Android 9 after moving retired pool cleanup off Main. Check for recurring NetworkOnMainThreadException.

## Google AI — main, 0.24.12

- [ ] Owner-reported regression: local and AI poster approval/selection fail. Verify selection callback, persisted override, immediate display, restart, refresh, reset and approved cross-device sharing. Reuse cached candidates; no paid searches needed for selection tests.
- [ ] AI.2 implemented; owner acceptance pending. Validate artwork choices and permissions, missing venues and UK event-specific evidence, cache expiry, hidden rows, idle windows, focus, playback cancellation and signed in-place upgrade. Later roadmap numbering below is historical.

- [x] Owner accepted Home stability and refresh flicker fixes through ea91e49.
- [ ] AI.1 implemented; owner acceptance pending. Verify three-device ledger races, budget, lease expiry, real billing, settings, activity export and Fire TV before enabling automatic paid generation.

Consolidated 21 December 2026. Read only relevant sections. [DECISIONS.md](DECISIONS.md) governs approved defaults; [DESIGN.md](DESIGN.md) governs approved UI. Historical implementation claims and individual release notes are preserved verbatim in [archive](docs/archive/BACKLOG-through-2026-12-21.md). Do not read archive routinely. Audit current code before implementing any item; unchecked means outstanding or unverified, not necessarily missing. No new feature approval is implied by consolidation.

## Cross-device product direction
Owner wants one shared personal app experience across living-room TV, bedroom TV and Android mobile. Treat Dropbox encrypted sync as a cross-cutting requirement for new persistent features: classify shared versus device-local data, preserve existing approved sync scope and consent, audit progress/history/watchlist/favourites/channel preferences/catalogue identity/Home/sports/AI results and usage. Keep hardware-specific rendering/playback settings and active sessions local. Design for incremental sync, offline changes, conflict/deletion handling and freshness; verify three-device resume and single-connection handoff. Review existing Dropbox implementation before expanding scope; no silent provider/VPN credential sharing or automatic playback transfer. Detailed conflict policy and device overrides require design review. Revisit Dropbox acceptance before expanding shared features.

## Current status — reconciled 31 December 2026

Owner-approved next phase (31 December): Playback & Guide refinement before native 4K/Settings. Audit existing implementation first. High: compact translucent minimum VOD banner, aspect detection, dialogue enhancement and night-mode dynamic range compression (device-local, preserve passthrough by default), IntroDB manual intro/recap/credits skips for movies and episodes. Retain unusual/overlapping valid timings and offer each button; never auto-skip conflicts or known post-credit scenes. Explicit terminal credits skip uses existing watched/progress completion and TV Next Up. IntroDB public reads and player integration terms are verified. See [research and proposed acceptance tests](PLAYBACK_RESEARCH.md). Physical stream alignment, overlapping actions, protected scenes and terminal completion on both engines remain open. Medium: audio/subtitle preferences, compatible subtitle discovery, EPG reminders, sleep timer. Low: catch-up calendar. Super-low: recording. Preserve VPN, single connection and existing acceptance gates. No additional streams or background video analysis.
- [ ] On SM-F971B / Android 17, repeatedly open a movie or episode from details, play, and close or return to details. Repeat from Search and Home and through mini/full transitions. Build 592001 crashed in the browser composition immediately after playback. 0.24.41 isolates fullscreen and navigation composition groups.
- [ ] Playback acceptance for 0.24.40: Cube Gen 3 and Android 9/mobile, confirm DSP on eligible stereo PCM, strength, audible compression and limits, lip sync, overnight transitions, device-local settings and unchanged Dolby/Atmos output. Verify native and unsupported-route messaging.
- [ ] Verify track preferences and manual Off through stream changes, exact Add-on subtitle discovery, safe reconnect and caption selection. Check one-shot embedded side-bar suggestions and dismissal. Exercise sleep expiry and end-of-item with Next Up, protected playback, pausing and stream replacement.
- [ ] Verify Guide reminder editing, cancellation, lead times, notification permission, boot restoration, delayed delivery and no automatic tuning on Fire TV and mobile.
- [ ] Verify linked Sonos Night Sound on the owner’s soundbar. Check link by private address, on/off and overnight schedule, manual override, idle foreground, default and opt-in Sonos-only LAN routes with WireGuard active, blocked Android lockdown, and unchanged Dolby/Atmos output. Linking and schedule state stay on the app device.
- [ ] Sonos expanded audio controls (owner requested 31 December 2026; backlog only). Reuse existing Night Sound integration and linked soundbar; compact remote-friendly player controls, read on opening and verify writes by readback, no continuous polling. Owner LAN tests: Speech Enhancement `GetEQ SpeechEnhanceEnabled` (0/1), `SetEQ DialogLevel` (0/1; ON confirmed, OFF accepted); writing `SpeechEnhanceEnabled` returned 501. TV surround `GetEQ/SetEQ SurroundLevel` (-8 read, -5 write confirmed); `GetEQ/SetEQ SurroundEnable` (1 read, 0 write confirmed; re-enable pending confirmation). Add surround toggle and TV level. Provisional optional controls: subwoofer enable/level (`SubEnable`, `SubGain`), Atmos height (`HeightChannelLevel`), bass/treble (dedicated Get/Set actions); verify parameters, ranges and hardware support before claiming acceptance. Owner has no subwoofer currently; hide unsupported controls. Preserve existing Night Sound, VPN LAN routing/lockdown policy and Dolby/Atmos playback; test Fire TV remote focus and mobile. Owner update 1 January 2027: include in combined Playback, Guide & Sonos Audio Refinement phase before native 4K/Settings; audit existing implementation first. No implementation requested.


0.24.37 Unified Discovery and My Library shipped; device acceptance remains open. Home pinning, sizing and favourite row controls source-verified below; no standalone Home rebuild. Retain the reported artwork regression until reproduced or owner-confirmed resolved. Sports broadcaster discovery and shared cache remain owner-approved priorities within Sports Centre, temporarily deferred while live football testing is impractical. Owner decision 31 December: defer the standalone Dropbox audit and refinement to low priority; retain existing sync, acceptance checks and feature-specific shared caching requirements. Proposed next development focus: native 4K/Settings, subject to owner direction. Keep all outstanding acceptance and deferred-feature gates. Follow AGENTS.md.

## Performance optimisation

### 0.24.17 device acceptance

- [ ] Compare cold and warm Home on Cube Gen 3 with the same account, caches and custom layout. Check both startup switches, offline recovery, initial focus, touch, scrolling and the first remote press.
- [ ] Verify reordered pins and hidden rows, source changes, merged favourites, Guide scrolling, alert timing and HD/HDR/Atmos during mini-player transfers.
- [ ] Exercise VPN loss and reconnect, Dropbox conflict recovery, resume after stopping and signed upgrade with local and AI poster selections preserved. Compare memory and frame statistics under the same load.

### Milestone 0A — Fire TV Home stability and unexpected termination diagnostics

Highest priority within this phase. Include in the next planned performance test APK. Keep diagnostics device-local. Defer artwork resolution and cache increases until the Cube Gen 3 memory and stability checks pass.

- [ ] Reproduce intermittent Home exits, correlate exported reports with [system evidence](docs/FIRE_TV_HOME.md), and verify owner acceptance. Cause unknown.
- [ ] Reuse the Phase 6 cold-start and peak-memory measurements for the Phase 8 artwork review. Compare refresh completion, navigation and playback under the same load.

## Phase 2 — Core networking prerequisite
- [x] Audited 16 production references on 7c30303, including import-only references. Shared OkHttp now covers these and indirect MetadataRoutes callers. Explicit routes isolate sockets and DNS. Media3 is unchanged.
- [x] Xtream categories and live, movie and series arrays previously buffered whole responses. JsonReader now maps rows incrementally before Store publishes each complete type.
- [x] XMLTV previously read from the network inside a transaction and copied the table under Store and guide locks. Batch staging and transactional rename remove that nesting. No reproducible deadlock established. Short-guide exceptions previously cached empty results for ten minutes. Only successful responses now receive that TTL.
- [x] M3U took the last comma. Tests cover the first unquoted separator, metadata and multi-comma names.
- [ ] Owner acceptance on Fire TV and mobile, including on-device SQLite, VPN, catalogue completeness and before/after diagnostics. See [Phase 2 checks](TEST_PLAN.md#phase-2-networking-upgrade).

## Cross-device synchronisation and startup

- [x] Sync Phase 1 source audit and design in [SYNC_DATA.md](SYNC_DATA.md). Owner approved proceeding including encrypted WireGuard sync.
- [x] Expand manual category coverage, pause automatic sync on restore and check confirmed revisions before downloading unchanged data.
- [ ] Verify 3A recovery, rollback, key loss, quota, restore pause and inactive WireGuard profile isolation. Add detailed first-merge preview.
- [x] Phase 3 library changes in 0.23.63. Retain offline rows, date resets and recent events, retry pending library edits and reuse verified Dropbox ciphertext.
- [ ] Verify 3B on both TVs and Android mobile per SYNC_DATA.md. Check process loss, clock skew, mixed versions, concurrent completion/replay, offline limits and Dropbox traffic.
- [ ] Design compatible source identities, conflict review and bounded incremental transfers before v2 cutover. Keep 3C pairing, management and cloning separately gated.
- [x] Phase 2 bounded SQLite Home preview, background catalogue load, stable card keys and local launch diagnostics. See [device baseline](SYNC_DATA.md#startup-baseline-and-device-checks).
- [ ] Startup stability 0.23.64. Compare ten cold launches after cache warm-up against the 0.23.63 TV median of 4,320 ms (four launches). Record interrupted stages, peak heap, routed calls, full catalogue and first usable Home. Target under 1,500 ms. Check all carousel modes offline, remote focus, live scores and provider isolation.
- [ ] Compare 0.23.62 against 0.23.61 on both TVs and mobile. Verify cold start, resume, focus, playback, slow/offline Dropbox and full catalogue counts.

## Phase 8 — Deferred 4K and wider Settings refinement
- [ ] Optional approved quick wins: HomeCards.kt 1280x720 cap, TMDB backdrop/title logo and WhereToWatch w92 sizing, DeviceMemory.init tiered cacheBudget up to 64 MiB, conditional RGB_565 opaque backdrops and smoother scrims. Preserve colour precision and low-RAM safeguards.
- [ ] SoftBackdrop API 31+ GPU blur, bounded older Fire OS fallback, hairline borders, portrait TopCenter/fit; preserve high contrast focus.
- [ ] 8A: verify actual Fire TV Cube Gen 3 UI rendering versus video output, density, GPU/memory and artwork pipeline; source-backed previews and shared design foundations. No forced 4K or production changes before approval.
- [ ] Settings: inventory existing settings, compact two-pane TV layout, search, focus, prominent VPN controls, responsive mobile, preserve values and backup compatibility. Audit already shipped Settings changes first.
- [ ] Wider Dark Glass rollout after individual design approval; realistic source-backed previews only, no aspirational mockups. Android/Fire TV only.

## Home and discovery
- [x] 0.23.67 · Hold OK or long-press a release card for Not interested. Restore hidden movies and shows in Settings → Release discovery. Verify remote focus after hiding the last card and synced preferences on upgraded devices.
- [x] 0.23.66 · Phase 3A release discovery. TVmaze and TMDB, UK provider evidence, catalogue matches, five configurable Home rows and Settings → Release discovery. See [scope and checks](docs/RELEASE_DISCOVERY.md).
- [ ] Verify live TVmaze coverage and memory on Fire TV, GB digital dates and JustWatch offers, offline Home and multi-device reuse. Compare startup with 0.23.64 and repeat the pending 0.23.63 sync checks above.
- [ ] Verify TMDB sampled movie coverage, UK watch-provider evidence, season/episode availability and upcoming-to-recent promotion.
- [x] Next Up and unified Continue Watching shipped in 0.24.37; retain release acceptance above.
- [ ] Audit remaining Because you watched and personalised recommendations, watched exclusion, availability and deduplication before implementing missing functionality.
- [x] Source verified 31 December: Add to Home and Customise Home catalogue/group pins, rename, reorder, hide and remove controls exist in CatalogueGrid.kt and HomeLayout.kt; Home preferences are included in BackupData.kt.
- [ ] Verify pinned row source coverage, cached rendering, full catalogue navigation, unavailable sources, restart and Dropbox round-trip on devices.
- [x] Source verified 31 December: per-slot size overrides (Default/Small/Standard/Large/XL), size preview and optional Favourite Channels row exist in HomeLayout.kt; Panes.kt applies slot sizes and favourite content.
- [ ] Verify actual dimensions for carousel, sports and pinned rows, favourite changes, focus and sync on devices.
- [ ] Investigate cold-start carousel cache, offline restore, image disk cache, matching, refresh without focus loss; measure cold/warm load.
- [x] Universal Search and My Library shipped in 0.24.37; retain the release acceptance checks above.
- [ ] Audit residual upcoming releases, episode notifications, trailers, person discovery, related-title source resolution and preferred sources against current implementation.

## Sports — remaining coverage and acceptance
 
Owner-approved 30 December 2026: highest priority within the next Sports Centre refinement is proactive broadcaster discovery and shared API-derived broadcaster/artwork caching, ahead of visual redesign. Temporarily work on other backlog items while live football acceptance is impractical; retain all outstanding device checks.

- [ ] Daily broadcaster discovery for all fixtures in enabled competitions, not only featured or favourite teams. Use permitted bulk schedules first; prepare up to 24h before kickoff, refresh missing/stale data around 2h before kickoff, recheck unresolved EPG matches around 15min before kickoff, and allow manual refresh. Run after usable Home, bounded and quota-aware; no focus-triggered requests or playback probes. Audit actual provider bulk coverage and entitlements before implementation.
- [ ] Automatic channel matching priority: confirmed UK event broadcaster first, exact fixture EPG match second, dedicated team channels third, international broadcasters fourth; manual selection available and explicit saved manual preferences respected. Reuse existing matcher and retain matches on EPG timeout. Share cached results across Home, My Teams, Sports Centre, Football Focus and Where to watch.
- [ ] Encrypted Dropbox shared sports cache: reuse permitted API-derived fixture broadcaster data, schedules, artwork/portrait references, negative lookup results with expiry, timestamps and applicable usage accounting across devices. Retain manual channel links within approved sync scope. Coordinate lookups to avoid duplicate API requests; audit existing sync/lease implementation, offline/conflict handling, freshness and provider reuse rights. Actual image files device-local by default; live scores, polling and active sessions local. Free sources first; no new paid AI automation.
- [ ] Then refine compact Sports Centre UI, boxing/UFC, historical data/profiles/statistics, Home sports integration and final performance/device acceptance. Audit shipped functionality first; source-backed previews for wider UI changes.

- [ ] Consolidated TV/mobile acceptance of 7C–7H, current Home sport rows, competition filtering, artwork/portraits, lineups, profiles, standings, ratings, spoilers, cached data and quotas.
- [x] 0.23.56 · Get alerts for fixtures and teams independently of the main-game pin. Show read-only live scores and available scorers without starting an alerts session.
- [ ] Verify live Football Focus: goals/scorers and red cards on; penalty/kickoff/HT/FT off; 10s banner, automatic return off, remember competitions on; selectable 15/30/60/120/300s (30 default), adaptive quota-aware polling. Shared ESPN-first polling; no continuous limited-tier enrichment. Test exact pinned channel, flip/return, failed switch, focus and single connection.
- [x] 0.23.57 · Match listed event broadcasters directly to IPTV channels before checking the guide, and retain those matches if the guide times out.
- [ ] Verify Where to watch progress, Chelsea v Aston Villa lookup, API test table navigation, club channel links, broadcaster ordering, DAZN lineup and actual IPTV candidates.
- [ ] Extend supported historical events, boxing divisions, credited portraits, permitted reports, provider-qualified player stats, manager/honours validation. Verify authenticated coverage/entitlements and live incidents. See SPORTS_DATA.md only for relevant provider details.
- [ ] Check Featured Sport/My Teams order, overnight cards, retained results, cold/warm loading, artwork fallback and remote focus. Investigate missing official Fulham/Brighton and Brighton/Ipswich thumbnails if still reproducible.
- [ ] Live scores sidebar and wider combat Focus remain proposals/deferred; no implementation without approval.

## Playback, Live TV and device acceptance
- [ ] Detect native 4:3 video and stable black side bars baked into widescreen feeds. Offer dismissible Crop to fill and Stretch to fill suggestions, with Keep original as the default. Apply the selected aspect override only to the current channel and restore the configured default on every channel switch. Check detection and playback performance on Fire TV, including SurfaceView.
- [ ] Default subtitles to Off for Live TV, movies, TV shows and Add ons, including streams with default/forced subtitle flags where player control permits. Provide an explicit subtitle Off option during playback; respect deliberate user selection for the current playback session. Audit existing subtitle preferences before changing persistence.
- [ ] YouTube trailers: default captions to Off and provide an in-app captions toggle where the embedded player API supports it. Investigate automatic captions and account/player defaults; document limitations if the embed cannot reliably disable captions. Test Fire TV remote and Android touch, including reopening trailers and switching content.

- [x] 0.23.58 · Keep mini-player Menu to Full screen and Close content, centre the fullscreen banner and group the bottom controls. Open Channel Lists beside the mini player with EPG, Favourites and Groups.
- [x] 0.23.59 · Add Groups inside the player EPG to filter its grid without leaving playback. Start with the playing channel's group.
- [x] 0.23.60 · Implement the approved Playback options right rail with Playback, Channels, and VPN & layout sections and a fixed Minimise / Done footer.
- [ ] Verify right-rail focus, readability and conditional Live TV and VOD actions on Fire TV.
- [ ] Verify channel browsing, switching and fullscreen return with one live stream on Fire TV.
- [ ] Fire TV SurfaceView decoder startup/audio-only regression: retain TextureView handoff until repeated starts and HDR/Dolby Vision verified.
- [ ] Verify Atmos/HDR badges, diagnostics, bounded recovery, single-session handoff, quality learning, preferred variants, merging/unmerging, shared favourites/history/EPG, fallback, HLS and VOD on TV/mobile. Audit shipped features before changes.
- [ ] Verify remote focus/search keyboard, mobile rotation/PiP, foldable layouts, mini-player Menu hold/Back/close, hold Back confirmation and cancel, TV clock alignment, IPTV catalogue preference and Add ons next-episode suggestions.
- [ ] Verify signed upgrade, cold startup, real provider catalogue/episode matching, cache persistence, source failures, resume, artwork cache, large library performance and navigation. Do not treat prior unchecked acceptance as failure or success.
- [ ] Deferred usability: expandable provider-prefix group categories with bulk tick/untick; existing filtered bulk controls work as intended, no change requested.

## Parked / later roadmap
- [ ] VPN: verify routing, DNS/IPv4/IPv6, redirects, revocation, network/location changes and actual protected playback on controlled endpoints; never infer leak protection from handshake. Secure phone-assisted WireGuard import and supported Windscribe authentication remain audit items.
- [ ] Streaming service deep links: installed UK apps, exact episode 3, Prime Video Channels, no browser fallback; audit existing implementation and acceptance.
- [ ] Super-low priority / parked indefinitely (owner 31 December): phone companion and confirmed playback transfer. Existing ADB remote and Dropbox sync cover practical needs; single-connection IPTV handoff risk outweighs benefit. No implementation without explicit renewed approval.
- [ ] Recording/catch-up, reminders, sleep timer, subtitles, audio preferences and skip metadata: audit approved scope in DECISIONS.md; deferred items require approval.

## Acceptance and historical lookup
Use TEST_PLAN.md for targeted device checks. Older per-version checks and original feature proposals are retained in the archive, including partial acceptance review of 17 December and releases through 0.23.55. Consult specific historical sections only when a regression, decision conflict, migration or compatibility question requires it. No historical test status has been promoted to passed.

## Phase 4 — YouTube
- [x] Phase 2 released separately. The [YouTube branch](docs/YOUTUBE.md) has opt-in Data API access, uploads, cached Home and detail rows, quota and spoiler controls. 0.23.70 adds 25 preset channel IDs checked on refresh, two regional candidates requiring confirmation and YouTube link tests.
- [ ] Verify the 28 publishers, official trailers/highlights, video-specific thumbnails, policies, regional playback, quota, spoilers and device acceptance before distribution.

## Phase 5 — Gemini enrichment
See [AI_DATA.md](AI_DATA.md) for tested capabilities and approved economy defaults. Production acceptance, terms verification and Gemini CLI evaluation remain open.
- [x] AI research complete; production validation remains open.
- [ ] AI.0: verify current Gemini API models, Search grounding, URL/image discovery, structured output, free-tier quotas, billing, attribution, privacy and caching terms. Test real responses in AI Studio before implementation; never commit keys. Separately evaluate Gemini CLI as a development agent using AGENTS.md.
- [x] 0.23.65 initial Gemini connection only. Default off, manual model list and device-local encrypted key in Settings → Google AI. No prompts, grounding, scheduling or Dropbox changes.
- [ ] Verify on Fire TV and mobile with a restricted Gemini API key. Test invalid key, offline, restart, key removal and disabled state. Confirm generation scope and budget separately.
- [ ] AI.1 mandatory gate: encrypted Dropbox /thirks-ai-v1.tip leader lease (rev + strict_conflict), append-only UUID usage ledger, deduplication and shared budget reservations. Conflict abort before paid call; expiry/interruption/offline tests. No scheduled paid calls across three devices until gate passes.
- [ ] AI.1: optional shared enrichment engine, disabled by default, user-configured key, independent feature toggles and configurable lookup schedules (recommended days, weekly, custom or manual), economy model, 50p/month target, 40p warning, estimated balance and usage display, Dropbox usage accounting and permitted AI result sync with expiry/deduplication, bounded request/token budgets, deduplication, permitted caching and negative lookup cache, manual refresh, graceful fallback. No credentials, private stream URLs, VPN data or viewing history sent without appropriate consent.
- [ ] AI.2: prioritise UFC/boxing artwork; 8/8 candidate URLs owner-validated, landscape presentation and rights still open; forward scan 30 days; discover official event artwork and verified portraits, validate identity, provenance, URL, dimensions and reuse rights; compose local fallback banners. No fabricated portraits or official posters.
- [ ] AI.3: missing sports cards, capped favourite/featured UK broadcaster schedules, biographies, honours and sourced reports; validate against existing providers, distinguish confirmed from suggested data, retain ESPN/live APIs for scores. No invented results or automatic playback based on AI claims.
- [ ] AI.4: discover new UK digital/streaming releases and returning series; cross-check TMDB and available sources, distinguish release from watch availability; optional cached Home collections; combined recent Monday/Friday and upcoming weekly, configurable/manual-only.
- [ ] AI.5–7: on-demand Flash Lite ambiguous matching, opt-in recommendations/smart collections, NL filters and manual redacted diagnostics (reserve funded). Review separately before implementation.
- Existing providers first; no per-scroll or per-focus AI requests. Batch where supported, respect quota and source terms; do not persist grounded results or images unless permitted. Present research and implementation plan for owner approval before production changes. Follow ROADMAP.md phase order.

## Phase 6 — Billing and three-device acceptance
- [ ] Reconcile one week estimated vs actual AI Studio billing; calibrate FX/VAT multiplier, projected <= £0.50/month.
- [ ] Verify lease conflict prevents duplicate spend across both TVs/mobile; concurrent reservations and offline tests.
- [ ] Cube Gen 3 cold-start and peak memory (HomeDiagnostics.describe(), DeviceMemory.describe()); owner acceptance.

## Phase 7 — Production release and R8

- [x] Owner approved the standalone switch to an optimised, non-debuggable release after accepting the 0.24.17 integration. Preserve the existing signing identity and update channel.
- [ ] Verify 0.24.18 installs over build 471-1 on Cube Gen 3 and Android 9. Check existing data, both video surfaces, VPN, EPG, QR, Dropbox, posters and scheduled work against [TEST_PLAN.md](TEST_PLAN.md). Compare measured size, startup, frames and memory.
- [ ] Confirm the encrypted mapping artifact is recoverable with the exact backed-up keystore before artifact expiry. See [production notes](docs/PRODUCTION.md).

## Phase 9 — Repo hygiene (after 4K)
- [ ] Split MainActivity.kt and Sports.kt by feature; separate ktfmt PR; audit obsolete root zip/apply-*.sh before pruning.

- 0.24.11 acceptance · One confirmed search for ten missing cards, reject mismatched links, approve one poster on phone, sync on both TVs, test conflicts and offline behaviour. Keep paid automation locked.
