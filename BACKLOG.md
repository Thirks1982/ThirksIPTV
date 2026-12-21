# ThirksIPTV — Approved backlog baseline (15 December 2026)

The owner-approved [DECISIONS.md](DECISIONS.md) contains D001–D104 and final defaults. [ROADMAP.md](ROADMAP.md) is the authoritative priority order. [AGENTS.md](AGENTS.md), [TEST_PLAN.md](TEST_PLAN.md) and [HANDOVER.md](HANDOVER.md) govern implementation and acceptance. The original backlog follows intact as historical evidence; newer approved decisions supersede conflicting defaults, priorities and proposed release numbers. Checked historical items are implementation claims from prior documentation, not fresh verification.

## Fire TV playback follow-up

- [ ] Investigate direct SurfaceView decoder startup on Fire TV Cube Gen 3. Build 358 still produced audio without video on new channels and videos. Compare MediaCodec initialisation modes and verify repeated starts, HDR and Dolby Vision before retiring the temporary TextureView first-frame handoff.

## 0.21.47 · Phase 4A

[Signed build 342-1](https://github.com/Thirks1982/ThirksIPTV/releases/tag/build-342-1) · versionCode 442001 · 668df5b. [CI](https://github.com/Thirks1982/ThirksIPTV/actions/runs/49597349366) passed. Downloaded APK signature and version verified.

- [x] Unified Movies and TV shows browse grids, All / IPTV / Add ons filters, matching, cached pages and independent retry. Android compilation and 12 targeted Gradle tests passed for catalogue logic, Continue Watching, Home playback and transport.
- [ ] Verify signed upgrade, real provider matching, source failures, large-library performance, remote focus, playback and history on both devices. No device regression assessment yet.
- [ ] Await feedback before Phase 4B. Keep outstanding VPN and Dropbox work parked.

## 0.21.48 · Phase 4A fixes and Phase 4B

Android compilation and 16 targeted tests passed. Signed build 343-1 (443001) published. Fire TV feedback confirmed duplicate titles and missing episode lists.
- [x] Search Add ons directly from Movies and TV shows. Use shared catalogue request caching and independent source errors.
- [x] Normalize known provider tags, retain IPTV variants and original episode IDs, and use merged details with explicit source discovery.
- [ ] Verify the four regression titles against real accounts. Check remote focus, foldable layout, restart preferences, playback, VPN and resume on Fire TV and Android.
- [ ] Wait for device feedback before Phase 4C.

## 0.21.49 · Catalogue and playback quality corrections

[Signed release 344-1](https://github.com/Thirks1982/ThirksIPTV/releases/tag/build-344-1) · versionCode 444001 · fd20006. [CI](https://github.com/Thirks1982/ThirksIPTV/actions/runs/49622134134) passed. Downloaded APK signature verified and certificate matched 0.21.48.

- [x] Add persistent automatic catalogue refresh and source progress, on-demand search, conservative undated matching, metadata fallback and episode consolidation.
- [x] Add sequential details scans, source quality cache, playback evidence, global ranking and explicit preferences. Remove the browsing scan.
- [x] Android compilation and 24 focused tests passed, including synthetic Fire TV cases and coroutine cancellation and cleanup.
- [ ] Verify provider availability, real episode mappings, cache across restart, network cancellation and VPN behaviour, actual video formats and device output on Fire TV and Android. Follow TEST_PLAN.md before Phase 4C.

## 0.21.50 · Phase 4A/4B stabilisation

[Signed release 345-1](https://github.com/Thirks1982/ThirksIPTV/releases/tag/build-345-1) · versionCode 445001 · e62182f. [CI](https://github.com/Thirks1982/ThirksIPTV/actions/runs/49631712563) passed. Downloaded package com.thirks.iptv verified with apksigner. Signing certificate matches 0.21.49. APK SHA-256 `21ca60fa4c5227078e7150f8763bf05ea52077ebdf7b0dbdfcc968af3cb82020`.

- [x] Disable automatic probes by default, coordinate player and probe release, separate status failure from a confirmed full account and add stage diagnostics.
- [x] Prepare canonical groups at startup, retain original links and metadata, consolidate episodes, share stream filters and isolate catalogue maintenance.
- [x] 52 focused JVM tests passed across 11 suites, including 8 stability tests. No device or live provider execution.
- [ ] Reproduce the reported crashes with redacted diagnostics. Verify both engines, remote focus, VPN routing, actual provider release, quality persistence and all update cases in TEST_PLAN.md before Phase 4C.

## 0.21.51 · Android 9 startup hotfix

- [x] Reproduced the 0.21.50 VerifyError and subsequent recovery on API 28. Matched the verifier offset to DEX. See HANDOVER.md for evidence.
- [x] Extract navigation and screens, bound disposable caches and report memory classes, heap and verifier context. Preserve data stores.
- [x] Loaded the revised layout, Settings and browsing DEX classes under API 28 ART. All 56 focused JVM tests passed, including a synthetic 12,000-row catalogue.
- [ ] Verify on Fire TV Cube Gen 3 and mobile with real data, repeated navigation, manual checks and single-session playback before any further phase.

## Active phase backlog (audit before implementation)

- [ ] Phase 1: bugs, focus, playback stability and diagnostics (D044–D054, D057–D058, D067, D086).
- [ ] Phase 2 (parked): VPN protection, routing, recovery and final defaults (D025–D036).
- [ ] Phase 3 (parked): Dropbox encrypted backup/restore, devices, cloning, sync and retention (D001–D011).
- [ ] Phase 4C and 4D: cast biographies, directors, filmographies, comprehensive history and watchlist (D091, D070).
- [ ] Phase 5: reversible duplicate channel merging, quality tracking/selection/fallback (D097–D104).
- [ ] Phase 6: Dark glass UI, navigation, guide, mobile/foldable/PiP (D050, D055–D068).
- [ ] Phase 7: Hybrid Football, on-demand enrichment, sports overlay (D012–D024, D074).
- [ ] Phase 8: universal search, watchlist, Next Up, recommendations, collections (D069–D072, D077–D079).
- [ ] Phase 9: installed streaming service deep links (D037–D043).
- [ ] Phase 10: phone companion and confirmed playback transfer (D075–D076).
- [ ] Phase 11: recording, catch-up, reminders, sleep timer, subtitles, audio preferences, skip intro/credits (D080–D081, D085–D088, D090).

Deferred: D073, D082–D084, D089. D020 periodic enhanced football polling is superseded. All active items need audit and owner acceptance; do not infer that unchecked means entirely absent.

## Historical backlog (preserved verbatim)

# ThirksIPTV — Development backlog

**Current release** 0.21.42 · [Thirks1982/ThirksIPTV](https://github.com/Thirks1982/ThirksIPTV) · Fire TV, Android TV and Android mobile

**Immediate priority** — Verify split routing and playback rules on Fire TV and Android mobile. Manual WireGuard connection was confirmed by the user on 0.21.38.

Review the existing implementation before starting each item. Some features are partially implemented. Unchecked items still need verification or development. Update this file as work ships, recording the release and any remaining gaps.

## Next development priorities

### Dropbox backup, restore and device management

- [ ] Start with one **Connect Dropbox** button. Use [Dropbox-hosted sign-in](https://developers.dropbox.com/oauth-guide) with OAuth authorization code and PKCE, a registered public app key and App Folder access. Keep passwords out of ThirksIPTV. Support phone-assisted setup on Fire TV without entering credentials with a remote.
- [ ] Encrypt backups on-device before uploading. Use authenticated encryption and a backup passphrase independent of Dropbox, or securely transfer the backup key from an authorised phone. Protect local keys and tokens with Android Keystore. Exclude OAuth tokens, pairing secrets and diagnostics from backups. Never log sensitive data.
- [ ] Start with manual backup and selective restore. Include IPTV accounts, playlists, API keys, configured add-on manifest URLs and embedded settings, favourites, watchlists, progress, viewing history, favourite teams, Home layout and VPN preferences. Keep playback and device-specific settings optional.
- [ ] Restore groupings, custom order and visibility separately for Live TV, Movies and Series. Match the source account or playlist, preserve new groups and test duplicate names across providers.
- [ ] Offer opt-in sharing of an encrypted WireGuard profile for use on one device at a time. Warn that the VPN may stay connected after playback stops. Require a deliberate handover and leave auto-connect off on a newly restored device. Support separate profiles for simultaneous connections.
- [ ] Add **Devices** with friendly names, last successful sync, per-device settings selection and unlinking. Distinguish stopping future sync from removing files or credentials already downloaded. Support sending selected settings to another authorised device.
- [ ] Test phone-to-Fire TV restore, failed decryption, revoked access, interrupted transfers and conflicting edits. Validate before applying and provide rollback. Add automatic sync only after selective restore is reliable.

### Hybrid football mode

- [ ] Add Hybrid as a separate provider choice. Preserve existing settings. Use ESPN for fixtures, scores, standings and favourite teams across Home and Sports Centre.
- [ ] Fetch API-Football details only for selected matches. Match competition, teams and kick-off time before linking provider IDs. Cache the mapping and combined fixture response. Keep ESPN details if the match is ambiguous, the key is missing or the quota is exhausted.
- [ ] Test that browsing uses no API-Football quota and reopening a match reuses fresh data. Check formations, ratings, incidents and statistics where available.

### Secure phone-to-Fire TV WireGuard import

- [ ] Let the TV display a short-lived pairing code or QR code so a phone can send a profile without a TV file picker. Require confirmation on both devices and use an authenticated, encrypted local connection. Keep file import available.
- [ ] Validate the profile and reuse encrypted storage. Keep private keys out of pairing codes, logs, backups and temporary files. Recommend a separate WireGuard key pair for each device used simultaneously.
- [ ] Test expiry, replay, cancellation, interrupted transfers and Fire TV remote navigation. Confirm failed imports leave saved profiles intact.

## 0.21.37 — Movie quality inspection

- [x] Add manual MKV/MP4 family checks, optional checks on opening details, and optional limited scanning while browsing Movies. Reuse playback metadata and preserve provider labels on failure.
- [ ] Verify on Fire TV and mobile with real provider streams, including a server without range support.

## Windscribe VPN — priority research and implementation plan

### 0.21.42 — Automatic route validation

- [x] Prefer Direct for ESPN, API-Football and TMDB metadata. Preserve individual switches. Offer one action to select all three.
- [x] Recheck IP exits when the built-in VPN connects, changes location or switches physical networks. Automatic checks never run API diagnostics. Show current routes, last verification time and colour-coded manual results.
- [ ] Verify automatic revalidation after changing locations and networks on Android and Fire TV. Mobile 0.21.41 manual tests confirmed distinct IPv4 exits, ESPN 403 on VPN and 200 direct, and valid responses on both routes for TMDB and API-Football. IPv6 remains unverified.

### 0.21.41 — Player correction and split routing validation

- [x] Move the green shield into the player controls beside the title or quality badges. Show it only when connected. Leave the persistent clock colour-coded without a shield in both fullscreen and mini players.
- [x] Add **Settings → VPN → Split tunnelling → Test connections**. Offer independent opt-in direct routes for ESPN, API-Football and TMDB metadata. Explain that the test reveals both public addresses to the IP check service and the ordinary public IP to each selected service. Require a deliberate test action. Never store or log IPs, account information or endpoints with credentials.
- [x] With the built-in WireGuard tunnel verified, compare the default route, the VPN network and a physical network via [Network.openConnection](https://developer.android.com/reference/android/net/Network#openConnection(java.net.URL)). Use fresh uncached HTTPS connections to the same IP echo service, compare like address families in memory, check IPv6 separately when available, and recheck the default route afterwards. Require a stable network and handshake. A pass requires default = VPN before and after, and direct ≠ VPN. Identical exits, unsupported networks, mixed families, failures or a route change are inconclusive. Invalidate results on profile or network changes.
- [x] Separately fetch the same public ESPN scoreboard on both routes with identical headers. Show HTTP code, elapsed time and valid JSON result separately from the exit comparison. Never infer the route from a 403 or claim the test proves every playback socket is protected.
- [x] Use the same network-specific transport for testing and production, with a separate hard-coded echo destination only for diagnostics. Allow direct HTTPS only for selected exact hosts (`site.api.espn.com`, `v3.football.api-sports.io`, `api.themoviedb.org`), use network-specific DNS, disable redirects, respect lockdown and never change process-wide routing. Cover Sports.kt shared JSON, scoreboard and summary plus UfcData.kt ESPN requests. Cover FootballData.kt, Ratings.kt and WhereToWatch.kt. Keep TMDB artwork, TheSportsDB, API-Sports MMA, playlists, movie probes and streams unchanged. If validation fails, keep all three services on the normal route.
- [x] Show route and response status per service. Manual tests use /fixtures?live=all once per route with a configured key. No automatic retests. Never include keys, request headers or authenticated URLs in test results.
- [ ] Verify on Fire TV and Android with two VPN locations. Confirm the VPN exit changes while the physical exit stays stable on the same network, then test Wi-Fi loss, switching and VPN revocation. Verify actual playback routing separately with a controlled test stream before making leak protection claims.

### 0.21.40 — VPN status during playback

- [x] Show a persistent shield beside the fullscreen and mini-player clocks. Match the header clock colour to the built-in WireGuard status. Green requires an active VPN route and a recent handshake.
- [ ] Check status changes during location switching, handshake expiry and disconnect on mobile and TV.

### 0.21.39 — Automatic VPN connection and player controls

- [x] Add opt-in connection on app open, reconnect after a drop, delayed disconnect after backgrounding, and per-content Optional, Ask, Auto and Require playback rules.
- [x] Choose a saved WireGuard location in fullscreen and mini players. Stop the stream first and resume after checking the new tunnel and handshake. Remember the successful location.
- [ ] Verify on phone and TV with two locations. Test live channels, catch-up, paused films, episodes, failed switches, manual disconnect, Android revocation, stale handshakes, backgrounding and movie scans. Test both players. Playback checks are app-level and do not guarantee network isolation.

### 0.21.38 — Manual WireGuard profiles

- [x] Settings → VPN supports encrypted local file import, saved locations, removal, manual device-wide connect/disconnect and recent handshake status. WireGuard tunnel 1.0.20250531 supports API 21+ and ARM32/ARM64. Keep the app minimum at API 23.
- [ ] Verify file picker availability, invalid files, denied consent, replacement of an existing VPN, profile persistence after restart, removal and external revocation on phones, Android TV and Fire TV. Compare public IP before and after connecting. Check playback and reconnection after switching networks.
- [ ] A recent handshake does not prove all traffic is protected. No automatic connection, kill switch, direct ESPN routing or Windscribe login in this version. Assess newer tunnel releases for compatibility and security updates.

### Findings

- [UHF](https://getuhf.com/blog/uhfs-new-vpn-integration) documents login, server selection, automatic connection and optional disconnect on backgrounding for Apple devices. It describes device-wide routing and does not document an Android SDK or ESPN-only routing.
- [Windscribe Android](https://github.com/Windscribe/Android-App) describes its code as proprietary. The [service manifest](https://github.com/Windscribe/Android-App/blob/master/base/src/main/AndroidManifest.xml) requires BIND_VPN_SERVICE. Internal action names do not establish third-party access. No supported account login, location discovery or external control API was verified. Seek provider documentation before implementing login. Do not copy client code or embed private credentials.
- [Windscribe configuration generator](https://windscribe.com/getconfig/wireguard) offers a practical first route for Pro users. Import one WireGuard configuration per location, select saved locations locally and avoid handling the account password. This does not provide a live server catalogue.
- [Android VPN rules](https://developer.android.com/develop/connectivity/vpn) allow one active service per user/profile. Ask for system consent and explain the impact on any existing VPN before switching. An app-only tunnel leaves other apps outside it. Respect always-on and lockdown restrictions. Never disconnect another app’s VPN on exit.
- [WireGuard Android](https://github.com/WireGuard/wireguard-android) documents an embeddable Apache-2.0 tunnel library. Upstream source reviewed targets minSdk 24, while [1.0.20230706](https://github.com/WireGuard/wireguard-android/blob/1.0.20230706/tunnel/build.gradle.kts) used 21. ThirksIPTV supports 23. Verify the actual AAR, native ABIs, desugaring, security updates, licences and notices before choosing a dependency. Preserve API 23 support without forcing an incompatible library.

### First implementation and acceptance tests

- [ ] Confirm Windscribe's supported third-party authentication, MFA, location list, provisioning, token revocation and distribution terms. Keep imported profiles available independently.
- [ ] Test one imported profile with Android consent, connect/disconnect and a confirmed handshake plus a connectivity check. Test on mobile, Android TV and Fire TV, including remote-friendly import. Encrypt profiles using Android Keystore and exclude keys, endpoints and credentials from logs, backups and exports.
- [ ] Start with explicit connection controls. Add auto-connect on launch or before playback, optional disconnect on normal backgrounding when playback ends, and saved location selection. Support require VPN, ask before unprotected playback, and optional protection. Never silently downgrade required protection.
- [ ] Test each selected metadata service through a separate opt-in client with tunnel-owned socket exclusion and network-specific DNS. Android [per-app routing](https://developer.android.com/reference/android/net/VpnService.Builder) cannot separate two requests in one app. Avoid global bypass and process-wide network binding. Restrict direct HTTPS to the exact hosts listed above and reject unapproved redirects. Explain public IP exposure. Default to the tunnel and leave direct mode disabled when unsupported.
- [ ] Cover all three Sports.kt paths (fetchJson, scoreboard and summary). The shared helper also serves TheSportsDB. Keep playlists, EPG, Xtream, movie probes, playback and artwork on their normal protected route. Compare ESPN response codes on each route under the same conditions. A direct connection may still return 403.
- [ ] Before claiming leak protection, verify DNS, IPv4/IPv6, redirects, retries, ExoPlayer and Native playback, mini player and idle checks during tunnel failure, permission revocation, network changes, sleep and reconnect. Verify with controlled endpoints that no protected request leaves directly. A VPN icon or playback pause alone cannot guarantee this.

## Cinematic Home refinements

- [ ] Use full-screen, borderless cinematic backgrounds with artwork distinct from posters and thumbnails.
- [ ] Speed up artwork loading with caching and preloading.
- [ ] Smooth background transitions during navigation.
- [ ] Prioritise official transparent movie and series title logos.
- [ ] Retain the trending carousel with poster rows underneath.
- [ ] Improve Home customisation, section ordering and visibility.
- [ ] Hide watched movies from discovery recommendations.
- [ ] Add long-press actions to remove items from Continue Watching and mark titles watched.
- [ ] Automatically mark content watched when less than 10 minutes remain.
- [ ] Keep watched titles accessible through Recently Watched.
- [ ] Expand the sports banner only when a fixture is selected.
- [ ] Restore navigation position and focus after playback or details.

## 0.21.38 — Match Day Companion ⚽

- [ ] Show live score updates while watching other content.
- [ ] Add a per-fixture **Notify me** option with individually configurable alerts for confirmed line-ups, kick-off, goals and scorers, red cards, half-time and full-time.
- [ ] Add spoiler-free mode.
- [ ] Provide small, dismissible score overlays.
- [ ] Build interactive pitch formations from player grid coordinates.
- [ ] Show player photographs, ratings and substitutions.
- [ ] Compare match statistics graphically, including expected goals.
- [ ] Add a match incident timeline.
- [ ] Allow quick switching between available IPTV channels showing the match.
- [ ] Provide identical match details from Home and Sports Centre.
- [ ] Support favourite teams and competition filters.

### Football data integration

API-Football worked with a free account and the VPN enabled. The following endpoints were confirmed working in user testing.

```text
/fixtures?live=all
/fixtures?id=1548580
/fixtures/events?fixture=1548580
/fixtures/lineups?fixture=1548580
/fixtures/statistics?fixture=1548580
/fixtures/players?fixture=1548580
```

- [ ] Prefer the combined fixture endpoint to conserve requests. Avoid the `next` parameter on free accounts.
- [ ] Cache responses and respect daily API allowances.
- [ ] Use the preferred provider consistently across Home and Sports Centre. ESPN frequently returns HTTP 403 with the VPN enabled.
- [ ] Investigate alternative UFC/MMA data sources. API-Sports MMA may require a separate subscription.
- [ ] Keep API keys user-configurable and exclude them from diagnostics.

## 0.21.39 — Entertainment discovery

- [ ] Personalise recommendations using viewing history, including **Because you watched…** rows.
- [ ] Support actor and director discovery with expanded biographies and filmographies.
- [ ] Show upcoming movie releases.
- [ ] Notify users about new episodes and returning series.
- [ ] Automatically advance Continue Watching to the next episode.
- [ ] Improve streaming service deep links on Fire TV.
- [ ] Offer multiple trailers, teasers, clips and behind-the-scenes videos.
- [ ] Keep trailer playback clear of permanent control overlays.
- [ ] Prioritise recommendations available in the user's library.
- [ ] Improve ratings and streaming availability presentation.

## Movie quality and playback enhancements

Build on 0.21.36. Release timing remains open.

- [ ] Add resolution badges to movie posters.
- [ ] Display video and audio codec information.
- [ ] Identify HDR10, HDR10+, Dolby Vision and Atmos sources where possible.
- [ ] Group duplicate movies under one title with a source selector. Prefer the highest-quality version.
- [x] Offer optional, throttled background quality scanning.
- [x] Persist detected playback metadata.
- [ ] Add filters for CAM, telesync, SD and 720p. Keep unknown quality visible unless explicitly excluded.
- [ ] Separate playback preferences for Live TV, Movies and Series.
- [ ] Remember successful playback configurations per title.
- [ ] Improve handling of expired stream URLs and HTTP errors.
- [ ] Improve startup and buffering diagnostics.

### Established playback findings and preferences

- Prefer ExoPlayer with SurfaceView. This combination appears to restore the preferred vibrant picture. Avoid artificial colour or saturation adjustments.
- Prefer HLS for Xtream Live TV. Keep the original provider stream format for Movies and Series.
- Android Native sometimes produces video without audio on Fire TV and can remain stuck buffering on Samsung devices.
- The same movie played successfully through ExoPlayer at 3840 × 1600 with HEVC, Dolby Digital Plus 5.1 and zero dropped frames.
- Preserve Android Native and TextureView as optional alternatives. Retain playback configuration controls in the mini player.

## 0.22.0 — Performance and polish

- [ ] Optimise Fire Stick memory use and speed up cold startup.
- [ ] Improve image and metadata caching and reduce unnecessary API requests.
- [ ] Optimise large IPTV catalogues.
- [ ] Make remote navigation smooth and consistent. Prevent focus loss and unexpected navigation jumps.
- [ ] Improve mini player layouts across all sections.
- [ ] Display the current time and estimated programme finish time.
- [ ] Improve startup crash recovery.
- [ ] Improve update checking and rollback recovery options.
- [ ] Organise diagnostics into clear sections.
- [ ] Remove unnecessary developer controls from Fire TV.
- [ ] Maintain responsive mobile layouts alongside TV layouts.

## Search, series and Live TV follow-ups

- [ ] Add universal search across live channels, guide programmes, movies and TV shows. Group results by type, respect hidden content and support remote and touch navigation.
- [ ] Verify TV show cast visibility on mobile and TV. Reuse the existing series discovery row, show character names and photos where available, and retain provider names when TMDB data is missing.
- [ ] Check a redacted provider `get_live_streams` sample for structured resolution fields. Add Live TV quality filters and highest-quality-first sorting. Distinguish provider labels from last observed playback resolution, account for adaptive HLS changes and keep unknown channels visible by default. Preserve provider order as an option.

## Future ideas

- Multiple user profiles and personalised Home layouts per profile.
- Cross-device watch history synchronisation.
- Multiview for live sports.
- Picture-in-picture enhancements.
- Sports calendar and reminders.
- Automatic selection of the best working stream.
- Smart recommendations based on favourite genres, actors and teams.

## Design direction

Aim for a premium entertainment experience inspired by UHF, Netflix and Apple TV. Use cinematic artwork, clean typography, subtle glass effects, consistent spacing and animations, and clear remote focus indicators. Minimise clutter and reveal information when relevant. Prioritise reliability and responsiveness on Fire TV.

## Development and release workflow

- Work directly on the main application on `main`. Do not produce separate preview APKs.
- Increment the application version for each release.
- Validate changes before publishing. Use GitHub Actions for compilation, signing and publication.
- Publishing is authorised without repeated confirmation.
- Preserve existing user settings, playlists, favourites and viewing history.
- Never commit provider credentials, API keys or signing secrets.
- Keep changes focused and avoid unnecessary rewrites.

## Owner priority exception · 0.21.43

- [x] Implemented manual Dropbox PKCE, local refresh protection, encrypted category backup, selective restore, quota preflight, cleanup and inactive WireGuard import. See CHANGELOG.md. Release and device acceptance tracked separately.
- [ ] Verify signed update on phone and Fire TV Cube Gen 3, live OAuth/revocation, quota and interrupted transfers, VPN handover, group isolation, playback and remote navigation. No new hardware results or confirmed regressions.
- [ ] Later phases remain gated. No background sync, pairing, cloning or conflict resolution in this update.

[Signed build 338-2](https://github.com/Thirks1982/ThirksIPTV/releases/tag/build-338-2) · 0.21.43 · Android versionCode 438002 · c157169. [CI](https://github.com/Thirks1982/ThirksIPTV/actions/runs/49514575877) compiled, verified signing and published after a Maven 429 on attempt 1. Focused JVM tests passed 10/10. Device and live Dropbox checks pending.

## 0.21.44 · Fire TV Dropbox code entry

Owner confirmed Android backup on 0.21.43 and reported inaccessible one-time code entry on Fire TV. The TV sign-in pane now focuses Enter one-time code alongside the QR, opens the existing masked system editor on Select and focuses Finish connecting after entry. Mobile retains its original field. Verify remote focus, Select, Cancel, Save and successful linking on Fire TV. Device checks pending.

[Signed APK 439001](https://github.com/Thirks1982/ThirksIPTV/releases/tag/build-339-1) published by [run 339](https://github.com/Thirks1982/ThirksIPTV/actions/runs/49522046742). Compile, signing and publication passed. Source comparison verified unchanged editor body and OAuth submission.

## 0.21.45 · Dropbox restore reporting

Backup and restore show category counts, filtered values and duplicate WireGuard profiles. Select All covers ordinary categories while WireGuard retains its explicit switch. Restore checks imported WireGuard bytes against encrypted local storage and refreshes the VPN lists. Existing profiles remain inactive unless selected by the user. Destination-device acceptance pending.

## 0.21.46 · WireGuard backup retry

Keep WireGuard selected after upload failure, block empty opted-in exports and show explicit VPN counts. The cross-device regression uses the production encryption format and separate device keys. Fire TV acceptance remains pending.

## 0.21.52 · Single-connection playback hotfix

The 0.21.50 preflight could block a local transfer on a delayed aggregate provider count. After an actual start on this account, allow 15 seconds from retirement for a local transfer once the loader count is zero and the release grace has elapsed. Keep the provider check for fresh playback. The counter cannot identify the remote session owner. A provider can still decline a request.

Disable manual and automatic media probes, including saved opt-ins. Persist actual IPTV and Add ons quality, starts and errors per source. Hold Back to save progress, stop and close the task through normal VPN lifecycle handling. Short Back and Menu retain their roles.

33 focused JVM checks passed. API 28 ART loaded the affected DEX classes. Check rapid channel changes, movie to Live TV, Retry, Back hold and relaunch with the owner's provider. Phase 4 remains paused.

## 0.21.53 · Owner-requested playback rollback

Use the direct 0.21.48 start and retry path again. Stop and clear old media, cancel playback client requests and keep VPN policy checks. Remove playback waits, account polling, the tracked loader wrapper and new stream scoring and outcome recording from active playback. Retain manual account diagnostics, legacy movie quality labels, remembered title choices, long-press Back and the Android 9 layout fix. Media probing stays disabled. Restore the earlier cache targets. Provider-side release and actual switch latency require owner testing.

## 0.21.54 · Library and source dialog refinements

Deduplicate home history by title while keeping saved progress. Combine source selection and on-demand discovery, add filters and sorting, and limit automatic choices to known 4K or lower when resolution is supplied. Display reported file sizes. Move series trailers above collapsible episodes. Confirm another catalogue page before offering Load more. Use disk caching for portraits. Playback engines and media probing settings are unchanged. Device acceptance is owner-tested.

## Owner feedback · Phase 4 refinements (15 December 2026)

- [ ] Correct TV show Trailer action alignment.
- [ ] Resolve IPTV/Add ons sources for related titles opened from cast/person and details pages using the same canonical details/source discovery path as Watchlist. Owner reports Watchlist launch finds streams where direct related-title navigation does not. Keep media probing disabled.
- [ ] Persist trending carousel data; show cached results immediately on Home entry, refresh stale data in background with deduplicated requests, and update only when content changes. Preserve focus and carousel position.
- [ ] Verify portrait disk-cache reuse from 0.21.54 on reopening cast/person pages; fix redundant downloads if still present.

Bundle refinements into a focused update; owner performs functional device testing. Essential compile checks and one APK when implementation is requested. No playback engine investigation for suspected provider-side black screens.

## Owner acceptance review — 17 December 2026 (partial)

39 items explicitly accepted by owner. Review stopped before completion because of length. Unchecked items are not yet accepted, not necessarily absent or broken; audit existing implementation before refining. This review supersedes older acceptance gates only for the specific accepted features. No new app changes requested. SurfaceView channel switching is accepted with the temporary first-frame handoff; direct SurfaceView startup investigation remains open.

### Playback and stability

- [x] ExoPlayer only
- [x] Android Native and engine switching disabled
- [x] HLS default for Live TV only
- [x] Stream format selection in player Options
- [x] Surface selection in player Options
- [x] SurfaceView channel switching working
- [x] TextureView first-frame workaround reliable
- [x] Live TV buffering resolved
- [x] Single-connection channel switching works
- [ ] Dolby Atmos badge
- [ ] Verified HDR/Dolby Vision badges
- [ ] Diagnostics accuracy
- [ ] Automatic recovery
- [ ] Mobile rotation
- [ ] Remote focus jumps
- [ ] Search keyboard focus

### Movies and TV shows

- [x] Unified catalogues
- [x] Duplicate titles merged
- [x] Source filters
- [x] Unified details
- [x] Watch now and Find streams
- [x] Source quality and file size
- [x] Episode lists and matching
- [x] Fullscreen trailers
- [x] Cast biographies and photos
- [x] Actor filmographies
- [x] Director and creator filmographies
- [ ] Remember preferred source
- [ ] Trailer alignment
- [ ] Related title source discovery
- [ ] Persistent artwork and portrait caching

### Live TV

- [x] Automatic merging
- [x] Cross-group merging
- [x] Original group memberships
- [x] Manual merge/unmerge
- [x] Fullscreen quality selection
- [x] Mini player quality selection
- [ ] Global merging toggle
- [ ] Long-press quality details
- [ ] Shared favourites
- [ ] Shared history and EPG
- [ ] Remember preferred variant
- [ ] Passive quality learning
- [ ] Intelligent selection
- [ ] Automatic fallback

### Sports Centre

- [x] Live matches
- [x] Competition filters
- [x] Team crests and competition logos
- [x] Hybrid mode
- [x] Incident timeline
- [x] Goals cards and substitutions
- [x] Match-to-IPTV matching
- [x] Spoiler-free mode
- [ ] Redesigned layout
- [ ] My Teams fixtures/results
- [ ] Cached fixtures/results
- [ ] On-demand enhanced details
- [ ] Quota protection
- [ ] Horizontal formations
- [ ] Ratings and statistics
- [ ] Preferred sports channel
- [ ] Live score overlay
- [ ] Companion notifications

### Home and navigation

- [x] Five-second carousel
- [x] Adaptive artwork backgrounds
- [x] Separate recent channels and movies
- [x] Live TV Continue Watching default
- [x] Mobile bottom navigation
- [ ] Dark glass refinement
- [ ] High contrast focus
- [ ] Floating menu
- [ ] Menu ordering/visibility
- [ ] Home row customisation
- [ ] Pause carousel during navigation
- [ ] Trending cache
- [ ] Background transitions
- [ ] Restore focus/scroll
- [ ] Combined Live TV/EPG
- [ ] Larger mini player
- [ ] Searchable settings
- [ ] Foldable/tablet layout
- [ ] PiP
- [ ] Reduced motion

### Not yet reviewed

Discovery/watchlist, external streaming services, VPN and Dropbox (parked), phone companion and remaining enhancements retain their existing backlog and implementation status. Do not interpret blank selections as failures. Review one small feature area at a time; prioritise refinements over rebuilding existing features.

## Owner-approved Sports Centre refinements — 17 December 2026

Refine existing Sports Centre implementation; preserve accepted functionality. Two focused stages, owner testing between stages.

### 7A — Stability and data

Implemented for 0.23.7. Device acceptance is pending.

- [x] Home and Sports Centre share a persistent fixture, result and UFC snapshot. Saved data appears while stale data refreshes in the background.
- [x] Serialize shared refreshes and reuse results when requests overlap. ESPN supplies football browsing data. Match details can use cached, quota-protected API-Football enrichment.
- [x] Bound shared event lists, memory caches and recent disk entries. The earlier Sports Centre hotfix addressed null fields in saved data. No device crash trace was available to diagnose more recent reports.
- [x] Home saves multi-selection once on confirmation and shows combined fixtures for the selected competitions.
- [ ] Verify cold starts, stale or failed refreshes, selection persistence, API-Football quota and cache reuse, spoiler-free mode and VPN playback on device.

### 7B — Visual redesign

- [x] 0.23.14 · Remove Compose's automatic focus restoration from the Sports Centre match grid after a Fire TV crash in lazy item release. Preserve per-section scroll and restore focus to the match card when closing details.
- [ ] Retest Fire TV remote navigation between the Sports Centre tabs and grid while results refresh. Check returning from match details and switching back from Live TV.

- [ ] Add UFC results for completed events in Sports Centre. Show bout winners, method, round and finish time where supplied. Respect spoiler-free mode.

- [x] 0.23.12 · Refresh older ESPN UFC snapshots missing fighter URLs before football updates. Show refreshed records in open fight details and log URL coverage.
- [ ] Check image rendering on an upgraded device with the existing cache.

- [x] 0.23.11 · Read ESPN competitor IDs for fighter photos. Home and Sports Centre share poster display with a main-event photo fallback. Verified CDN responses for 12 named headliners.
- [ ] Verify new artwork after UFC refresh on device.

- [x] 7B.1 · Merge duplicate UFC listings, show event posters on cards and fighter images inside details. Use ESPN line-ups for estimated formations when verified grids are unavailable.
- [ ] Verify Rodríguez vs Garcia, artwork coverage and the Palace vs Manchester United formation on device.

- [x] Match details now have a dedicated Line-ups tab and compact Overview previews, with full Stats and Incidents tabs. Results show supplied goals, assists and dismissals when spoilers are enabled.
- [ ] Verify on device with a match that supplies formation coordinates and results that supply named assists and red cards.

Implemented for 0.23.8. Device acceptance is pending.

- [x] Added a widescreen Sports Centre overview with featured live matches, compact fixtures and results, and the existing section filters.
- [x] Added a compact match header, side-by-side statistics and incidents on wide screens, and horizontal opposing formations when the feed supplies player positions.
- [x] Retained section scroll positions and restored remote focus to the selected card when returning from details.
- [x] Added UFC event cards and dedicated fight details using cached provider artwork, fighter images and bout groupings where supplied.
- [ ] Verify remote focus, TV readability, narrow-screen layouts and provider coverage for formation coordinates and UFC artwork and card groupings on device.

Preserve mobile responsiveness, spoiler-free mode, existing match-to-channel matching, VPN routing and playback. No background IPTV stream probing. Audit existing code before changes; no unrelated rewrites. Essential compilation checks and one signed APK per implementation stage, then stop for owner testing.

## Owner-approved Phase 5F — Live TV refinements (17 December 2026)

Implemented for 0.23.13. Owner device acceptance is pending.

- [x] Clean normalised channel display names; retain original source IDs, names, groups and regional/language/+1 distinctions.
- [x] Choose quality when selecting a merged channel; single-source channels play directly.
- [x] Clear tick beside the actual currently playing source, distinct from preferred source and focus.
- [x] Verified quality takes priority over provider labels; distinguish last observed, advertised and unknown quality.
- [x] Automatic selection based on quality and reliability using existing passive playback evidence; respect explicit preferences and do not introduce automatic retry/fallback loops.
- [x] Redesign Live TV Continue Watching as a personalised EPG.
- [x] Show current and next programmes with progress.
- [x] Show channel logos and verified quality.
- [x] Remove individual merged channels from Continue Watching without deleting channels or favourites.
- [x] Make long-press channel menu fully selectable by remote and touch.
- [x] Consistent quality menu across all Live TV screens.
- [x] Reuse EPG and quality caches without additional stream probing.

- [ ] On device, verify remote and touch selection and focus restoration, merged and single-source playback, the playing tick, manual and Automatic selection, and Continue Watching on TV and mobile.
- [ ] Confirm playback startup, HLS, VPN protection, and single-connection behaviour on device.

Use compact widescreen dark glass presentation and responsive mobile layout. Preserve existing merging overrides, group memberships, playback stability, SurfaceView first-frame handoff, HLS defaults, VPN and single-connection behaviour. No new player engines, background stream checks or unrelated refactoring. Essential compilation checks, one signed APK, owner device acceptance before marking complete. Advanced automatic fallback and Dropbox integration remain deferred.

## Owner-approved Cinematic Home refinements — 17 December 2026

### 6A — Performance and caching

Implemented for 0.23.15. Owner device acceptance is pending.

- [x] Render cached library, trending matches, sports and artwork as each local cache is ready. Show loading on a cold catalogue or fixture cache.
- [x] Refresh stale or missing metadata. Share sports and EPG caches, coalesce artwork work and back off after unsuccessful lookups.
- [x] Use size-aware Coil requests and the existing disk cache. Cap widescreen Home background requests at 1280 × 720. Keep rows lazy and artwork metadata bounded.
- [x] Pause carousel while navigating, scrolling or viewing dialogs. Stop scheduling Home refresh work when hidden.
- [x] Record elapsed time to first Home content, cache hits, metadata request counts and Java heap at load in Settings → Diagnostics.
- [ ] Compare cold and warm Home on Fire TV Cube Gen 3 using the same library and sports selections. Record first content time, remote response during scroll, request counts on return and heap at load. Check carousel pause, fixtures and upgrade playback.

Audit baseline on 0.23.14: cached trending matches waited behind the refresh path, uncached first entry could request two pages per media type, and featured and Continue Watching could request the same provider backdrop separately. A 1280 × 720 target has 56% fewer pixels than a 1920 × 1080 target. Actual latency, frame pacing and heap measurements require an Android device.

### 6B — Design and navigation

Implemented for 0.23.16. Owner device acceptance is pending.

- [x] Refine the cinematic hero, artwork transitions, typography, dark glass cards and widescreen spacing. Keep landscape progress cards, poster shelves, compact sports cards and high-contrast remote focus.
- [x] Reorder or hide each existing Home content row in Customise Home, including separate My Teams and Upcoming UFC rows. New layouts follow the approved order for available rows. The existing history and library shelves follow the approved rows.
- [x] Migrate saved sports placement, visibility and competition choices. Include the extended layout in the existing UI backup scope.
- [x] Restore Home scroll, the last available TV focus target and the featured selection when returning from another screen.
- [x] Show normalised channel names, logos, verified or last-observed quality when available, and current programmes from the shared guide cache. Keep optional artwork and sports work tied to the visible rows.
- [ ] On Fire TV Cube Gen 3, verify focus after detail and playback return, horizontal and vertical scroll, carousel selection, row editing, upgrade migration, and live quality and guide data. Check the narrow mobile layout, sports dialogs and playback on device.

Next Up and recommendations remain in Phase 6C.

### 6C — Personalisation
- [ ] Next Up and unified Continue Watching.
- [x] 0.23.51 · After a TV episode, suggest the next available episode. Prefer the catalogue/source that played the previous episode. For Add ons, open the next episode and suggest its streams, prioritising the previous add-on when available.
- [ ] Because you watched and personalised recommendations.
- [ ] Prioritise available content, exclude watched movies from recommendations and deduplicate titles.

### Approved default Home row order (all visible)
1. Featured carousel
2. Continue Watching
3. Next Up
4. Recently watched channels
5. My Teams
6. Upcoming UFC
7. Watchlist
8. Trending movies
9. Trending TV shows
10. Recently added movies
11. Recently added TV shows
12. Because you watched…
13. Recommended for you

Audit existing Home implementation before each stage; reuse shipped functionality and preserve existing user preferences. Hidden sections should not trigger unnecessary work; use lazy rendering, bounded caches and background computation. Preserve sports selection, playback, VPN and single-connection behaviour. No additional stream probing. Essential compilation checks and one signed APK per stage, owner testing before advancing. Measure performance rather than assuming bottlenecks; main Home renderer was not located in the preliminary review.

## Dropbox resumed — owner direction, 17 December 2026

Phase 3A is now the next Dropbox implementation priority, superseding the parked status for this stage. WireGuard profiles are included in encrypted backup and future sync by default, with an opt-out. Preserve explicit activation/handover and device-local connection state; warn about simultaneous use of the same WireGuard identity.

### 3A — Persistent passphrase and reliable restore
- [x] Remember the backup passphrase securely per device using Android Keystore-backed encryption; enter once per device, survive restarts and updates, allow change/forget. Never upload or log plaintext passphrases or local keys.
- [x] Automatically unlock existing encrypted backups using the saved passphrase; preserve format compatibility and manual entry fallback.
- [x] Default WireGuard profile inclusion on for encrypted backups and restore selection; verify actual imported profiles appear in VPN settings, keep newly imported profiles inactive, preserve existing local active profile and connection state.
- [x] Verify selective restore, validation before applying, rollback, wrong passphrase, unavailable key, interrupted transfer and revoked access. Preserve existing manual backup, retention and cleanup.
- [x] Show clear saved-passphrase and backup/restore status without secrets.

**0.23.17 implementation · owner acceptance pending.** The device saves a passphrase after a verified upload or authenticated, validated unlock. Change follows the same rule. Use one-time entry for older archives. Changing the saved value leaves existing snapshots encrypted with their original passphrase. Cleanup still refuses to delete snapshots it cannot authenticate.

14 focused JVM tests passed, including destination profile listing with synthetic data, wrong key, tampering, selective restore, rollback, simulated access denial and interrupted upload. The backup opt-out persists locally. Restore starts with WireGuard selected when present and requires confirmation.

- [ ] Owner to test on two devices before 3B. Check restart and signed update, change/forget and key loss, live Dropbox revocation and interruption, profile opt-out, repeat restore and inactive profile names in VPN settings while a local tunnel stays connected. Avoid simultaneous use of a shared identity.

### Original plan (3B authorised below, 3C deferred)
3B: automatic two-way sync, selective categories including WireGuard by default, launch/change-triggered sync, best-effort exit sync, offline queue, conflict protection, lightweight playback-safe scheduling and manual Sync now. 3C: device names, last sync status, unlink and selective settings transfer. Keep manual recovery independent. Do not sync device-specific playback measurements or VPN connection state.

Audit current Dropbox and encrypted storage code first. Essential compilation checks, one signed APK, owner cross-device testing before 3B. No unrelated playback or VPN routing changes.

## Owner-authorised Phase 3B — Automatic Dropbox synchronisation (17 December 2026)
- [x] Verify Phase 3A saved passphrase encryption and encrypted restore prerequisites in focused tests. Gate sync on a readable device passphrase.
- [x] Two-way encrypted sync on launch, debounced settings/progress changes and best-effort exit; manual Sync now, status and last successful sync.
- [x] Default sync categories: IPTV accounts/playlists, Add ons/API settings, favourites/channel merging preferences, watchlist/progress, Home/appearance, sports preferences, streaming preferences and WireGuard profiles; allow category opt-out.
- [x] Use revision-aware conflict handling and deletion markers; preserve intentional resets and newer edits, avoid stale snapshot overwrites, use conditional Dropbox writes and safe retry/reconciliation. Persist offline pending changes.
- [x] Reuse saved passphrase and existing encrypted format where compatible; keep manual backups, retention, rollback and recovery independent. Never sync OAuth tokens, local keys, diagnostics, device-specific playback measurements/settings or VPN connection state. Imported WireGuard profiles remain inactive; preserve existing active profile and warn against simultaneous shared identity use.
- [x] Bound requests, coalesce changes, avoid overlapping jobs and heavy work during playback; preserve direct Dropbox routing and playback behaviour. Handle revoked access, wrong passphrase, conflicts and interrupted transfers without destructive changes.
- [x] Android compilation and 23 focused tests passed (14 backup and 9 sync). Prepared 0.23.18 for the signed release workflow. Device management remains Phase 3C.

**0.23.18 · Manual recovery remains independent.** Make or unlock an encrypted backup to save the passphrase. Review sync categories, then enable Automatic sync or choose Sync now. Automatic sync starts off per device. All categories start selected. Existing cloud values win first-contact collisions and concurrent setting edits. Independent items merge, progress uses the newer viewing event, and deletion markers prevent stale items returning. A protected VPN deletion pauses sync until the active/default location changes or WireGuard is excluded.

The separate encrypted sync file uses conditional creation or revision updates. Pending changes live in the app’s durable settings and profile stores, compared with an encrypted per-device journal on retry. A lost response is reconciled against uploaded item versions. Automatic work waits during playback. Retry runs while the process is alive and resumes at launch. Changing a saved passphrase does not re-encrypt the sync file. Restore the original passphrase to unlock it.

- [ ] Owner acceptance on two devices. Verify restart/update and key loss, selective sync, simultaneous edits, offline deletions and progress resets, reconnect after interruption or revocation, inactive WireGuard imports with an existing tunnel, playback and manual recovery. Confirm real Dropbox behaviour before Phase 3C.

## Owner-approved expanded Sports Centre refinements — 17 December 2026

### 7C — Hybrid data foundation

- [x] 7C.1 · Owner reviewed [SPORTS_DATA.md](SPORTS_DATA.md). ESPN and TheSportsDB checked directly. API-Sports evidence is archived and live subscription coverage is still unknown.
- [x] 7C.2 · 0.23.19 · Choose providers by field from Sports Centre → competition filter → Sports data providers. Automatic fallback defaults on. Existing account settings still control API-Football access. Boxing and TV choices are saved for their later stages.
- [x] Reuse the shared schedule and artwork cache, preserve separate artwork fields and prefer ESPN schedules and UFC cards. Validate unique cross-provider links, reject placeholder times, merge match fields and back off independently by provider. Load static information on request.
- [x] Restore More info, explicit enhanced refresh, active HT/FT snapshots, 30-day completed detail reuse, 80% warning and 95% stop. Review request counts, data age, omissions and quota in Fixture API diagnostics.
- [x] 7C.2 follow-up · 0.23.21 · Reuse the shipped provider settings and shared caches. Display cached match details before refresh, keep mapped team IDs in their provider namespace, reject conflicting identities, separate MMA and football allowance checks and report schedule age. Limit UFC refresh warnings to the UFC row.
- [x] Data-only support for on-demand TheSportsDB Boxing listings and event TV metadata, plus regional ESPN listings from a matching event. No automatic fetches or new screens. Keep 7G channel matching and 7E Boxing navigation deferred.
- [ ] Owner testing of the foundation update. Upgrade with manual sources and fallback off, change individual preferences and restart. Check Home and Sports Centre agree on fixtures and UFC times. Check spoiler-free mode, VPN playback and remote navigation. Verify opening costs no football quota, More info reuses data, HT and FT apply once while viewing, and missing keys, unavailable plans, offline and throttled providers fail safely. Confirm actual quota headers on an entitled account.

Approved preferred defaults:
- ESPN: fixtures and schedules, live scores and results, match incidents, UFC fight cards.
- API-Sports: detailed statistics, lineups, player ratings.
- TheSportsDB: player faces, player biographies, competition information, team information, match thumbnails, event banners and posters, boxing events, TV broadcasters.

### 7D — Football discovery
- [ ] Player portraits in lineups; selectable player profiles and biographies.
- [ ] Dedicated team details pages.
- [ ] Dedicated competition pages with banners/artwork, tables, fixtures, results and TV rights (broadcast matching in 7G).

### 7E — Combat sports
- [ ] Enhanced UFC event details and fighter profiles, historical results where available.
- [ ] Boxing as a selectable competition; full future UFC/boxing fight cards within Sports Centre. Show missing data honestly.

### 7F — Home and artwork

- [ ] Deferred after 0.23.25 mobile testing · Investigate why Fulham v Brighton and Brighton v Ipswich showed crests while adjacent My Teams cards showed official thumbnails. Check provider coverage, matching and cache reuse before changing fallback behaviour. Keep both teams identifiable on narrow cards and review crest proportions alongside official artwork.

- [x] 0.23.25 · Match AFC Bournemouth to Bournemouth. Recover missing football artwork with a dated TheSportsDB fixture search, retaining verified IDs, cached responses and ESPN scheduling.

- [x] 0.23.24 · Scale Featured Sport crests to the available card space, keep them clear of the caption shade and restore known art before delayed provider work.

- [x] 0.23.23 · Include next Fight Night alongside next numbered event. Restore verified ESPN face-offs from older snapshots and keep portraits in front of event art.

- [x] 0.23.22 · Lead with live favourites, then next up across sports. Render a responsive face-off with up to two confirmed supporting bouts when official art is unavailable. Use cached verified home club banners or stadium images, colours and crests for football.

- [x] 0.23.20 · Reorder or hide Featured Sport in Customise Home. Show the next numbered UFC card (otherwise the next Fight Night) and up to three selected football fixtures, prioritising live matches and favourites. Open existing details on selection. Keep the full future UFC schedule in Sports Centre.
- [x] Load validated artwork asynchronously in Home and Sports Centre. Prefer thumbnails for landscape cards, banners for strips and posters for portrait layouts. Keep variants separate, reuse metadata and image caches, respect provider preferences and fall back to crests or fighter portraits.
- [ ] Owner testing on Fire TV and mobile before 7G. Check order and visibility after restart, selected competitions, focus return, spoiler hiding, correct art after scrolling, missing images, cold and warm Home, VPN and playback. Confirm a mismatched UFC time never supplies artwork. Boxing remains deferred to 7E.

### 7G — Broadcasters and channel quality
- [x] 0.23.26 · Where to watch opens from current football and UFC details, including Featured Sport. Rank overlapping guide evidence, verified event broadcasters, valid competition rights and labelled suggestions. Show recommended playback, logos, UK and expandable international alternatives.
- [x] Compare passive playback quality and last-session reliability. Respect merged channel preferences within equivalent evidence. Keep streaming listings separate from linear channel availability. Accept only unambiguous dated rights for named linear feeds and omit uncertain season boundary years.
- [ ] Owner acceptance on phone and TV. Check guide and broadcaster ranking, remembered variants, quality comparison, international expansion, back navigation and spoiler-free display before 7D.1.

Audit existing implementation before each stage. Preserve shared Home/Sports cache, competition selections, spoiler-free behaviour, mobile/remote navigation, VPN and single-connection playback. Load biographies and historical details on demand. No extra enhanced polling or unnecessary dependencies. 7C begins with research-only comparison and no APK; implement preferences/data changes only after comparison review. Each implementation stage requires essential checks, one signed APK and owner testing before advancing.

## Revised owner-approved Sports Centre execution order — 17 December 2026

Supersedes the earlier numerical execution order; retain all approved scope and stage IDs.
1. 7C.1 — API comparison (research only, SPORTS_DATA.md, no APK; owner review).
2. 7C.2 — Hybrid data foundation.
3. 7F — Featured Sport and artwork.
4. 7G — TV rights and channel matching.
5. 7D — Competition, team and player pages.
6. 7E — UFC and Boxing.

7F uses existing supported event types and details pages initially; extend to Boxing when 7E ships. Do not pull forward the full 7D/7E scope. Preserve owner testing gates and existing performance safeguards.

## Owner-approved Sports Centre redesign and revised stage split — 17 December 2026

Execution order supersedes previous order only by splitting 7D: 7C.1 → 7C.2 → 7F → 7G → 7D.1 → 7D.2 → 7E. Preserve prior approved scope and testing gates. See DESIGN.md redesign section.

### 7D.1 — Navigation and competition pages
- [ ] Six-tab Sports Centre navigation (Overview, Live now, My Teams, Football, UFC, Boxing; Boxing enabled with 7E), cinematic Overview, Live now across selected sports.
- [ ] Visual football competition directory, browse supported competitions by country without automatic refresh expansion.
- [ ] Dedicated competition pages with artwork, combined fixtures/results, matchweek navigation/date selector/today, league tables with selectable teams, knockout brackets where supported, Teams and TV rights tabs.
- [ ] Restore navigation position and remote focus; shared persistent caches and on-demand details. Reuse existing match pages; team links may use existing team view until 7D.2.

### 7D.2 — Team and player discovery
- [ ] Team pages with stadium artwork, squads with player portraits, player faces in lineups, reusable selectable player biographies and profiles; preserve earlier approved team/competition scope.

### 7E — Combat hubs
- [ ] Dedicated UFC and Boxing hubs, fighter profiles and supported rankings; preserve all earlier approved event details, full future cards and historical results scope. Enable Boxing navigation and Featured Sport integration when supported.

Each implementation stage: audit existing work, targeted changes, essential checks, one signed APK, stop for owner testing. No new polling, probing or unnecessary dependencies. Preserve 6A/6B, 7C provider policies, 7F artwork, 7G channel ranking, spoiler-free mode, mobile/remote navigation, playback and VPN. Unsupported data stays unknown.

## Owner-approved combat artwork fallback — Design A (17 December 2026)

Phase 7F: when suitable official UFC event artwork is missing or fails to decode, render a local cinematic face-off template with charcoal background, restrained red accents, opposing fighter portraits, bold headliner names, event branding, date and venue when known. Main event occupies approximately 75% of artwork area; beneath it place two smaller side-by-side supporting bouts (co-main and next highest-billed confirmed bout), with muted backgrounds, smaller portraits and typography. Use provider-confirmed card ordering, omit unavailable bouts rather than inventing them, and use silhouettes or typography when portraits are missing. Adapt landscape, portrait and wide-strip variants without crowding; whole banner opens event details as one remote focus target. Reuse cached matched identities, portraits and event data; no extra API requests, AI generation or blocking artwork work. Preserve spoiler-free mode. Suitable official artwork remains preferred. Extend the same template to Boxing in 7E, subject to verified bout coverage. Full cards remain in Sports Centre.

## Owner-approved football match details — Design A (17 December 2026)

7D.1: cinematic match centre with large scoreboard, adaptive team-colour/stadium backdrop, crests, competition, venue, explicit match state and clock, prominent Watch live and Find channels actions using 7G matching. Tabs Overview, Lineups, Stats, Ratings, H2H where supported. Overview uses visual match timeline and compact side-by-side key incidents and statistics. Preserve spoiler-free mode, remote focus, responsive mobile layout, existing on-demand More info enrichment and shared caches; unknown fields remain unknown. Reuse existing match details and avoid extra polling. Lineup visual treatment to be approved separately; 7D.2 adds selectable player profiles and portraits.

### Match details Design A — artwork refinement (owner-approved)
Use verified team banners where available in the cinematic scoreboard header, otherwise team crests on adaptive club-coloured backgrounds, then initials. Keep score, clock and names legible with restrained overlays; reuse cached artwork. This refinement applies to match details in 7D.1, not a new lineup design requirement.

## Owner-approved lineup design — Hybrid (17 December 2026)
7D.1: large cinematic horizontal pitch, opposing teams with keepers at opposite ends, verified formations (label estimates), team-coloured player outlines, names, available ratings and substitutes beneath. 7D.2: cached player portraits and interactive player preview beside pitch on widescreen or below on mobile; focus updates preview from cached data only, OK/tap opens reusable full player profile. Missing portraits use silhouettes; unavailable ratings/stats remain unknown. Preserve remote focus/scroll on return, readable layouts, spoiler-free rules and explicit on-demand enrichment; no per-focus network calls or new polling.

## Owner-approved UFC and Boxing event details — Hybrid (17 December 2026)
7E: cinematic event hero using suitable official artwork or approved 7F Design A fallback; prominent Where to watch using 7G evidence and ranking, event status/date/venue, Overview, Fight card, Results and Where to watch. Compact selectable bout rows grouped by verified main card/prelims/early prelims or boxing billing. Individual bout details use side-by-side Tale of the tape portraits, records, age, height, reach, weight and available sport-specific facts; selectable fighter profiles. Show verified belts, scheduled rounds, winners, finish method/round/time and judges' scorecards only where supported; respect spoiler-free mode. Full future cards remain in Sports Centre. Reminders depend on later reminder implementation; no dead controls. Reuse cached data and explicit on-demand details; no new polling, fabricated statistics or extra APK stage.

## Owner-approved athlete profiles — Hybrid (17 December 2026)
7D.2 football and 7E UFC/Boxing: reusable cinematic athlete overview with portrait, adaptive team/sport colours, identity, verified headline facts and biography preview; dedicated statistics dashboard with available season/career metrics and graphs; visual career timeline with selectable teams, matches, opponents and events. Football tabs Overview, Statistics, Career, Recent matches, Biography; combat tabs Overview, Statistics, Fight history, Upcoming fights, Biography where supported. Show verified logos, nationality, nicknames, rankings, achievements and belts when available. Use cached matched identities and artwork, explicit on-demand enrichment, no per-focus requests or fabricated data. Preserve spoiler-free mode, remote focus and mobile responsiveness; hide unsupported sections. No additional phase.

## Owner-approved Where to watch — Hybrid (17 December 2026)
7G: recommended matching channel first with prominent Watch now, UK alternatives and collapsed international options; expanded comparison dashboard for resolution/HDR/fps and previously observed reliability, and visual broadcaster directory with logos, territories and selectable available IPTV variants. Rank exact overlapping EPG evidence above verified event broadcaster, valid dated competition rights and explicitly labelled suggestions; UK first within equivalent evidence, respect manual preferences and existing verified quality/reliability ranking. Distinguish confirmed, suggested, verified, advertised and unknown; show observation age where available. No inference of linear channel from OTT rights, background probes, extra IPTV connections or changes to VPN/playback lifecycle. Reuse existing merged channel identities, caches and passive measurements; responsive remote/mobile focus and return state. No additional phase.

## Owner-approved My Teams — Hybrid (17 December 2026)
7D.1: My Teams tabs Overview (cinematic featured live favourite-team match, quick team crests, upcoming fixtures and recent results), Fixtures & results (combined chronological personalised calendar with date/week navigation), Teams (individual club dashboards with suitable official banners or crest/colour fallback, league position, recent form, next fixture and latest result where verified). Allow adding/reordering favourite teams; selecting a team opens existing team details, enhanced in 7D.2. Prioritise live matches, preserve spoiler-free mode including form/results, reuse shared persistent Home/Sports caches, no additional polling. Responsive remote/mobile layout and restored focus/scroll. No additional phase.

## Owner-approved competition details — Hybrid (17 December 2026)
7D.1: cinematic Overview with suitable official competition banner or crest/adaptive colour fallback, season/stage, featured match, standings preview and upcoming fixtures. Detailed League table/Standings with verified qualification/promotion/relegation indicators and available scorer/assist statistics; combined Fixtures & results with matchweek/date navigation; visual Teams directory and selectable clubs; knockout brackets/aggregate scores where supported; TV rights with verified season, territory and validity. Adapt tabs to domestic leagues, European league phases and knockout cups; hide unsupported sections, never fabricate progression or statistics. Reuse shared persistent caches and on-demand enrichment, no additional polling; preserve spoiler-free mode, remote focus and responsive mobile layouts. Team details enhanced in 7D.2; channel evidence follows 7G. No additional phase.

## Owner-approved team details — Hybrid (17 December 2026)
7D.2: cinematic Overview with official club banner/stadium artwork, crest and adaptive colours, verified league position/form, featured live or next match and key players. Fixtures & results combined across competitions; detailed performance and selectable league table highlighting current club; Squad with cached player portraits grouped by position and reusable player profiles; About with verified stadium, manager, history and honours. Star toggles My Teams membership. Selectable opponents, players and competitions open corresponding details. Reuse shared caches and on-demand enrichment, preserve spoiler-free mode, remote focus and responsive mobile layout; omit unsupported facts and avoid additional polling. No additional phase.

## Owner-approved Sports Centre Overview — Hybrid (17 December 2026)
7D.1: cinematic featured carousel prioritising live favourite-team matches, otherwise relevant upcoming events; compact live cards and visual competition discovery. Default customisable Overview rows: Featured Sport, Live now, My Teams, Coming up, Your competitions, Upcoming UFC, Upcoming Boxing (only when functional in 7E), Recent results. Allow reorder/hide, pause carousel during navigation, restore focus/scroll on return, share Home/Sports caches, respect spoiler-free mode, no additional polling. Six main tabs Overview, Live now, My Teams, Football, UFC, Boxing (Boxing enabled only when functional). Use approved 7F artwork fallback and 7G channel selection.

### Sports design review complete — implementation sequence
7C.1 research → 7C.2 shared data/identity/cache/quota foundation → 7F Featured Sport and artwork → 7G Where to watch/channel ranking → 7D.1 Sports Centre, My Teams, competition and match details, lineup pitch → 7D.2 team/player profiles and interactive lineup portraits/preview → 7E UFC/Boxing hubs, event/bout details and fighter profiles. All approved hybrid designs above remain in their assigned phases; no extra phase or APK. One APK per implementation phase, essential checks, owner device acceptance before advancing; research is documentation only. Preserve existing playback/VPN and single-connection constraints. Design approval does not imply implementation or device acceptance.

## Football Focus Mode — owner-requested backlog (18 December 2026)
Select a football match to follow while watching other content. Explicit opt-in, bounded polling of selected live match for new goals/score changes and red cards using shared ESPN-first sports cache, deduplicated incident identities and baseline on activation; no historical alert flood, handle corrections and rate limits. Show non-disruptive Dark Glass notification with Flip to game and Dismiss. Flip to game invokes 7G evidence-ranked channel matching, UK preference and remembered quality/reliability; offer alternatives if uncertain, no automatic switch, no background stream probes or extra IPTV connections. Preserve VPN rules and release existing playback before switching. Proposed defaults for later approval: one selected match, configurable 30/60/120-second polling (60s default subject to provider limits), stop at full time or explicit disable/app exit, optional return to previous content with saved progress; explicit spoiler consent for selected match only. No enhanced API polling by default. Schedule after 7G and 7D.1 as a separate backlog enhancement, not part of current builds unless owner approves. Reuse existing sports companion overlay where practical.

### Football Focus Mode — owner refinement (18 December 2026)
Supersedes proposed one-match-only limit: allow following individual matches, teams and whole leagues, including combined selections. Pin a main game independently of followed events and preserve it across temporary flips; provide prominent Return to main game shortcut in player media controls, using remembered working channel or 7G matching if needed. Incident notification must be a compact landscape Dark Glass banner in the existing TV player media-control region, not a central popup; avoid overlapping controls or stealing focus, preserve playback until explicit Flip to game. Batch competition scoreboard polling where supported, deduplicate overlapping match/team/league subscriptions and incident alerts, restrict to relevant live windows, use ESPN-first shared caches and rate-limit backoff; no enhanced API fanout or IPTV probes. Respect single connection and VPN on flip/return. Proposed configurable goal/red-card filters, explicit spoiler consent for followed scope, and compact queued alerts for simultaneous incidents; retain main game until user changes or ends focus session. Implementation remains after 7G/7D.1; no current phase scope change.

### Football Focus Mode — approved defaults (18 December 2026)
Owner approved Combined follow scope (any combination of selected matches, teams and leagues; no implicit follow-all), goal alerts enabled, red-card alerts enabled, 60-second polling subject to provider limits/backoff, 10-second notification duration. Retain pinned main game and Return to main game media-control shortcut, landscape incident banner in player controls region, explicit Flip to game via 7G, shared deduplicated scoreboard polling, no automatic channel switching. Implement after 7G and 7D.1; current phase scope unchanged.

### Phase 7D.1 implementation and acceptance
- [x] Sports Centre Overview, Live now, My Teams, Football and UFC navigation. Boxing remains deferred to 7E.
- [x] Cached featured carousel, configurable rows, personalised team views, date and week fixture navigation, and country based competition directory.
- [x] Competition detail overview, cached standings, fixtures and results, teams, and dated linear TV rights where verified. Unsupported bracket structures stay hidden.
- [x] Match artwork and crests, score hiding, existing incidents, statistics, ratings, horizontal opposing lineups and substitutes, and 7G Where to watch integration. H2H stays hidden where no verified data is supplied.
- [ ] Owner device acceptance on TV and mobile, including remote focus, return position, artwork, spoiler hiding, playback and VPN. Live match channel acceptance is pending because no live fixture was available. This is pending, not passed.
- [ ] Phase 7D.2 team and player profiles. UFC and Boxing expansion remains in 7E. Football Focus Mode remains a separate enhancement.

### Phase 7D.2 implementation and acceptance
- [x] Team detail tabs, verified club artwork and metadata, combined fixtures and results, cached standings and selectable opponents, competitions and favourites.
- [x] On-demand squad and reusable athlete profile screens with verified portraits, available statistics, career facts and biography. Unsupported data remains unavailable.
- [x] Interactive opposing lineups use cached portraits, match ratings and a focus preview without network requests on focus.
- [x] Shared Manage countries & competitions in Football and Sports Centre, country selection, individual selection, Select all, Clear all, search, persistence, backup scope and consistent Home and Sports visibility. Favourite team fixtures remain accessible after hiding a competition.
- [ ] Device acceptance on TV and mobile, especially focus return, roster identity, portrait fallback, selection persistence, spoiler hiding and playback/VPN. Live-match acceptance remains pending because no live fixture was available.
- [ ] UFC and Boxing profile data and hubs remain in 7E. Football Focus Mode remains a separate enhancement.

### Phase 7E implementation and acceptance
- [x] UFC and Boxing Sports Centre hubs with Overview, Upcoming events, Past events and Fighters. Rankings remain hidden without a verified ranking provider.
- [x] UFC structured cards, selectable bouts, available verified results, on-demand Tale of the tape and reusable fighter profiles. Boxing lists a headliner only when both participants match the event title. Unverified undercards and result fields remain hidden.
- [x] Boxing added to curated Featured Sport, Sports Centre Overview and Live now through shared persistent on-entry cache. Official art takes priority over the existing face-off fallback. Reuse 7G Where to watch.
- [ ] Owner TV and mobile acceptance, including combat card coverage, focus return, artwork, spoilers, Where to watch, playback and VPN. Football live-match acceptance remains pending because no live fixture was available.
- [ ] Phase 7D.2 requires further refinement of team/player depth and device interaction after owner testing. Football Focus Mode and wider football refinements remain separate.

## Proposed 7E.1 — Sports data completeness and results refinement (owner feedback, 18 December 2026)
Owner screenshots: TSDB Liverpool–Tottenham event 2494151 shows event broadcasters; boxing Tszyu–Lara 2646697 website shows result list and result description while app Results reports verified fight card unavailable; UFC Adesanya–Kopylov 2633544 website shows broadcasters while app Results duplicates fight card with ambiguous winner text. Owner reports missing boxing events/results. Audit actual API endpoints/entitlements, pagination, date windows, identity mapping, cache and parsing; website visibility is not proof of API availability. Use available structured results and attributed narrative independently of full card; combine fight card/results for completed events with explicit verified winner, method/round/time when supported, preserve spoiler mode. Reuse 7G event broadcaster lookup for football/UFC/boxing with territory and streaming-only distinction, historical listings not current live availability. Targeted regression fixtures above, no extra polling or stream probes. Proposed small follow-up before Football Focus Mode; retain pending acceptance.

### 7E.1 expanded — football club and player completeness (owner feedback, 18 December 2026)
Manchester United TSDB team 133612 screenshots show team members with cutouts, numbers and nationalities, manager and next event; app squad appears sparse, club banner crops and overlaps title, league table is widely spaced points-only list. Owner reports missing club/player details and player statistics. Audit team roster endpoints, pagination, access limits, mapping, cache and player detail/statistics endpoints across configured providers; retrieve full available squad independently of recent match lineups, preserve season/team identity, use bulk roster and cached portraits, enrich selected profiles on demand. Restore approved compact position-grouped squad grid, readable aspect-aware club header, full club overview/about and compact selectable standings with crests P W D L GF GA GD Pts and form where supported, highlight selected club. Verify player bio, number, nationality, position, career and season stats where available; distinguish unavailable fields and avoid assuming website data is exposed by API. Add team 133612 and representative player regression checks to existing 7E.1 combat/broadcaster checks. One combined targeted build; no new polling or unrelated redesign.

### 7E.1 — Fire TV presentation and competition visibility regression
Owner Fire TV screenshots: Featured Sport cards too large; UFC fallback faces/supporting bouts truncated; Football shows all country/competition groups despite 12 selected. Enforce persisted country and competition visibility in normal Football browsing and shared Home/Overview/Live now feeds; full directory only in Manage countries & competitions, retain explicit favourite-team access and avoid routine fetches for hidden competitions. Reduce TV Featured Sport height approximately 35–40% as proposed starting point, consistent landscape cards, aspect-aware artwork and safe bounds for fighter faces, names and supporting bouts; preserve mobile layout and remote focus. Tone down overly bright adaptive backgrounds as proposed polish. Include in combined 7E.1 APK and acceptance checks.

### Football Focus — approved preferences (2026-12-18)
User approved defaults: goal alerts ON; red card alerts ON; penalty, kick-off, half-time and full-time alerts OFF; show goalscorer ON; automatic return OFF; remember followed competitions ON; alert duration 10 seconds. Target refresh 30 seconds during active Focus sessions subject to provider limits, superseding earlier 60-second default. ESPN preferred, shared deduplicated polling, quota-aware backoff; no continuous limited-tier enrichment polling. Retain existing approved main-game pin, explicit flip/return, single-stream handoff and landscape player-control-area banner. Planning only; implement after 7E.1. Sidebar remains proposed, not approved.

### Phase 7E.1 implementation and owner acceptance

- [x] Private device credentials and provider preferences for SoccersAPI, UFCalendar and Boxerbook. Bounded persistent caches and 80% warning / 95% stop apply to keyed enrichment. ESPN remains the routine football and UFC feed.
- [x] Compact Fire TV Featured Sport, safer fighter crops, separate club banner and text, compact squads and standings, and selected competitions in normal Football browsing.
- [x] SoccersAPI selected-league squads, standings, player details and season stats, plus matched match stats, confirmed starters and event TV entries. Retain ESPN substitutes and optional API-Football enrichment.
- [x] On-demand UFCalendar fight cards and results, profiles, histories, comparisons, UFC rankings, fight statistics, rounds and scorecards where supplied. Boxerbook schedules, recent results, attributed cards, profiles, histories and heavyweight rankings.
- [ ] Verify authenticated coverage and remote layout on the owner's device. Check TV and mobile presentation, spoiler controls, unsupported records and playback routing. Confirm provider entitlements and missing match data against selected competitions.
- [ ] Extend coverage of historical events, untouched boxing divisions, verified portraits with credits, provider-qualified player match stats, independent club manager and honours validation, and permitted fight reports. See SPORTS_DATA.md for current limits.


### Football Focus — configurable polling
User approved selectable polling. Proposed options 15, 30 (default), 60, 120 and 300 seconds, persisted between sessions. Apply to live scores and goal/red-card detection only, shared bulk polling where supported. Adaptive polling enabled by default: slow at half-time (never faster than selected interval), stop when no followed matches live or Focus ends, back off on errors and respect provider quotas regardless of selected interval. Other data uses existing cache/on-demand policies. No continuous limited-tier enrichment polling. Planning only.


### Phase 7H implementation · 0.23.31

- [x] Launch Football Focus from Sports Centre and the Live TV player. Follow any combination of matches, teams and competitions. Pin a separate main match and remember followed competitions by default.
- [x] Show compact Dark Glass incident banners for 10 seconds. Goals, red cards and the goalscorer are enabled by default. Penalties, kick-off, half-time and full-time are off by default. Match scores appear only for explicit Focus selections.
- [x] Persist 15, 30, 60, 120 and 300-second score polling with a 30-second default. Use shared ESPN league scoreboards, slow at half-time, wait for scheduled kick-off when idle and respect provider backoff and quota signals. Team discovery uses cached fixtures and selected competitions. Limited-tier enrichment remains on demand.
- [x] Use Where to watch for explicit flips and channel alternatives. Keep a persistent return command and the pinned channel's working playback settings. Wait for the retired stream to release before switching. Return is manual.
- [ ] Device acceptance on Fire TV and mobile. Check remote focus as alerts appear and expire, in-session polling changes, unavailable and failed switches, return to main game, and VPN and single-connection behaviour.


### Manage groups — hierarchical prefix categories (2026-12-19)
User requested categorising Live TV groups by provider prefix (e.g. AR|) with tick/untick selection. Expandable category headers, bulk enable/disable, individual group checkboxes, tri-state selection and enabled/total counts. Preserve original names, IDs, ordering, existing visibility preferences and search. Recognise explicit prefixes conservatively; unrecognised groups remain accessible under Other. Remote and touch support. Proposed extension to Movies/TV shows and inclusion in 4K design review; not yet approved for those extensions. Planning only.


### Manage groups — filtered bulk visibility alternative
User suggested filtering then hiding the filtered list as a simpler alternative to hierarchical categories. Screenshot already shows 'Hide all in these' and 'Show all in these 36'; audit existing behaviour before implementing anything new. Verify literal case-insensitive prefix search (e.g. AR|), bulk visibility changes only matching groups, immediate counts/toggles and persistence. Proposed clearer labels Hide filtered (N)/Show filtered (N), consistent across Live TV, Movies and TV shows. Prioritise existing functionality; defer hierarchical categories unless still needed. No confirmed bug yet.


### Manage groups — user clarification
User had overlooked existing filtered bulk visibility button. No defect reported; no changes to existing filtered controls requested. Retain hierarchical prefix categories with bulk tick/untick in backlog as deferred usability enhancement, not urgent implementation.


### Home — pin catalogues and groups (2026-12-19)
User requests Add to Home for catalogues or groups, e.g. Cinemata Featured Movies. Create dynamic Home rows referencing stable source/catalogue/group identities, not static copied items. Proposed support Add ons catalogues, IPTV Movies/TV shows and Live TV groups; long press/context menu Add to Home, rename/reorder/hide/remove via existing Home customization, open full catalogue from heading and unified details from item. Reuse persistent catalogue caches, avoid duplicate fetches, preserve source visibility and handle unavailable sources gracefully. Proposed Dropbox sync of pinned row definitions with existing Home preferences. Include in Home development backlog; no implementation yet.

### Next Home release — configurable rows (2026-12-19)
- [ ] Extend Customise Home with independent sizing for every row, including the featured carousel, Featured Sport, My Teams, Upcoming UFC, Continue Watching, channels, Watchlist, all poster rows and newly pinned rows. Include the catalogue and group pinning request above.
- [ ] Add an optional Favourite Channels row linked to existing Live TV favourites. Reflect changes without duplicating the list or adding a separate navigation section.
- [ ] Proposed controls for preview: Home default size plus per-row Inherit / Small / Standard / Large. Preserve current dimensions until changed, existing order, visibility, competition choices and device density. Resize cards and artwork while keeping text legible and focus visible. Persist settings across restarts.
- [ ] Preview with real rows before implementation. Verify remote reorder, hide, resize, pin/unpin, Back focus, empty favourites and unavailable sources on 1080p and 4K layouts. No implementation in the Midnight Blue release.

- [ ] Carousel cold start: owner reports the featured carousel appears uncached at launch. Measure title matching vs image loading after force-stop. Check existing trending, artwork metadata and image disk caches. Restore eligible cached titles and first artwork promptly, refresh in background without blanking or stealing focus. Respect source/profile changes, watched filters and hidden rows. Test cold restart with and without network, avoid unbounded cache growth.

### 0.23.41 · Featured Sports on Home

- [x] Featured Football ranks up to five of today's UK-date fixtures by My Teams order, live status, club and competition popularity, standings, rivalries, UK listings and matching IPTV feeds. Keep ESPN scheduling and selected competitions, including the existing live My Teams exception.
- [x] Cache one ESPN standings lookup per UK day per enabled competition with today's fixtures. Use local ranking when a table is unavailable. Sofascore API access and caching permission could not be verified, so no Sofascore endpoint is configured.
- [x] Featured Fights combines tonight's confirmed Boxerbook main events with one UFC event, tonight or the next upcoming card. Reuse the existing detail and Where to watch destinations, including UK feed and fighter-name matching. IPTV labels remain suggestions.
- [x] Use locally composed fight banners with varied backgrounds and existing cached fighter portraits when available. Keep the Featured Sport Home customisation slot and spoiler controls.
- [x] Debug APK assembled and 20 targeted JVM tests passed.
- [ ] Owner acceptance on Fire TV and Android. Verify focus and layout after ranking updates, UK overnight cards, Boxerbook schedule coverage with a configured key, broadcaster matches and portrait fallbacks on the owner's IPTV line-up.

### 0.23.42 · Featured Sports device feedback

- [x] Resolve fighter portraits through the existing matched portrait provider and image cache. Show initials when photos are missing.
- [x] Match UK DAZN 1 channel labels against DAZN fight listings as unconfirmed candidates. Ignore idle PPV placeholders.
- [x] Retain Sports Centre combat snapshots and reuse channel search listings. Refresh through the icon. Require a verified headliner for Boxing listings.
- [x] Compose Featured Football art with both crests and club colours to avoid oversized or letterboxed fixture images. Preserve the approved rankings.
- [ ] Owner device check for portrait coverage, the DAZN 1 lineup, retained results, and artwork layout.

### 0.23.43 · Where to watch channel priority

- [x] Put confirmed UK event coverage ahead of unknown-region and fallback feeds. Show other confirmed channels before alternatives.
- [x] Match club-labelled channels independently from event labels. Reuse permanent club links in Sports Centre and Home Where to watch.
- [ ] Verify channel ordering and club links on the owner's IPTV lineup.
- [x] Restore scheduled Boxing cards in the dedicated Boxing hub when a provider has not identified the headliner. Add a saved Main events only filter in the Boxing hub. Home always displays verified main events only.

### 0.23.44 · Boxing sources and event banners

- [x] Combine enabled Boxing sources and enrich uniquely matched cards. Keep unmatched cards available.
- [x] Use varied banners with the verified headliner and up to two other listed bouts. Use available names and label unconfirmed billing when a headliner is missing.
- [ ] Verify cross-provider coverage, portrait sources and Home/Sports Centre artwork on device.

### 0.23.47 · Home carousel sources and watched movies

- [x] Save a carousel source in Customise Home. Automatic retains the previous mix. Trending movies, Featured movies and Recently added use their own sources. Featured accepts a visible movie Add on catalogue or IPTV group. Empty choices explain when no unwatched titles are available.
- [x] Filter Home movie suggestions, including pinned rows and the Home watchlist, against the already-watched list. Keep recently watched history visible.
- [x] Stabilise TV hero and fixture caption heights. Wait for vertical Home scrolling to settle before publishing refreshed fixture rows, and delay focus-driven backdrop updates during navigation.
- [ ] Verify the carousel choices and watched filtering on the owner's actual library. Check cold launch, focus restoration, and repeated Up/Down on the Cube with and without visible fixture rows.

### 0.23.48 · Featured Sport and live My Teams

- [x] Use a single Featured Sport shelf for up to three live or upcoming football matches, the next UFC card and the next verified Boxing headliner. Place featured completed matches from today after the fight cards, past the initial viewport when there are current events.
- [x] Use approved event banners and thumbnails for football, with cached club artwork, then crests and team colours when needed. Keep spoiler controls and original event details.
- [x] Use the Home My Teams shelf for confirmed live matches from followed clubs. Expand opens My Teams in Sports Centre and keeps the surrounding tabs available.
- [x] Restore cached fixtures and combat schedules independently before refresh. Use the same provider policies, quotas and cache paths. Hold Home fixture updates while the vertical list is scrolling.
- [ ] Verify row order, results and upcoming/out-of-hours coverage, focus return and warm/cold loading on Fire TV and Android with the owner's feeds.
### 0.23.50 · Pin the current channel in Football Focus

- [x] Save the playing live channel directly from a live fixture. Flip to game prefers that exact source while available, with the usual linked-channel fallback. Preserve the separate main-game pin.
- [ ] Verify pin, flip away and flip back on Fire TV and Android.

### TV clock appearance

- [x] 0.23.51 · Add an Extra Small option below the existing Small TV clock size. Move the TV clock slightly closer to the top-right corner while keeping it within the visible area.
- [ ] Verify TV clock alignment, IPTV catalogue preference and Add ons next-episode stream suggestions on device.

### 0.23.52 · Where to watch progress and API tests

- [x] Show IPTV candidates, provider-specific progress and result counts. Bound slow lookups and retain available results and manual channel linking.
- [x] Add an API provider test table with parsed sample titles, fixtures, broadcasters, rankings or account/usage data. Keep request logs available separately.
- [ ] Verify the Chelsea v Aston Villa lookup and remote navigation through the API test table on Fire TV.

### 0.23.53 · Mini-player Menu shortcut

- [x] Holding Menu in the mini player opens Full screen and Close content. Close content stops playback through the existing player controls.
- [ ] Verify Menu hold, Back, and playback close on Fire TV.

### 0.23.54 · Hold Back playback actions

- [x] Holding Back during playback opens an explicit Close content action on TV. The mini player also offers Full screen. Back no longer forces the app to exit.
- [ ] Verify tap, hold, and cancel on the Fire TV remote.
