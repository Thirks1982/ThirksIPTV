# Testing and release acceptance

## Hardening device regression

Run every row on both devices. Record OS version, installed and candidate builds, results and any failure using redacted diagnostics. Use an upgrade-compatible signed candidate with a higher version code. Stop on a certificate mismatch. Keep an encrypted backup from the previous version.

| Cube Gen 3 | Android mobile | Check |
|---|---|---|
| [ ] | [ ] | Upgrade in place. Restart twice. Verify login, playlists, groups, hidden channels, favourites, profiles and progress. |
| [ ] | [ ] | Import HTTP and HTTPS playlists. Failures retain existing channels. Change accounts during refresh and verify the new catalogue and guide win. |
| [ ] | [ ] | Play Live TV with ExoPlayer HLS on SurfaceView and TextureView. Verify sound, picture, channel switching, EPG and catch-up with special characters. |
| [ ] | [ ] | Play Movies and TV shows in original format. Resume episodes. Check Add ons, sports data and launching an external app. |
| [ ] | [ ] | Check VPN consent, routing, drop and reconnect. Verify protected requests never bypass the VPN. |
| [ ] | [ ] | Open the old backup. Restore selected settings and provider locally. Test wrong passphrase, interruption and rollback. |
| [ ] | [ ] | Back up to Dropbox, restore after token expiry and check revoked access fails safely. Transfer each device’s backup to the other, restart and play authenticated content. |

Where available repeat Unicode passphrase restore between API 23–25 and API 26+. Use disposable test data for corruption, key loss and storage failure tests. Never share state files, credentials or authenticated URLs.

Use Fire TV Cube Gen 3 and Android mobile (including rotation/foldable), Android TV/API 23 compatibility where available. Record version/build, device, player, format, network/VPN, pass/fail/not tested, redacted evidence. Do not mark untested as passed. Supply update-only checklist plus relevant regression tests. Owner feedback gates next major phase.

| Area | Acceptance checks |
|---|---|
| Playback/focus | Remote focus stays on selected item; back restores scroll; search keyboard does not reopen; mini/full and Close/Resume work; HLS live, original VOD, Native alternative; black screen/audio-only detection; bounded retry releases old connection; buffer graph and actual badges; rotation preserves stream. |
| VPN | Consent, invalid profile, two locations, launch/exit, PiP/recording, drop/reconnect, stale handshake, revoke, network switch, session override and Strict Require; controlled playback endpoints for DNS/IPv4/IPv6/redirect/retry isolation on both players. Direct routes verified using same uncached echo service and family, stable default=VPN before/after and direct differs; inconclusive otherwise. Test ESPN HTTP separately; no automatic API diagnostics. |
| Dropbox | OAuth PKCE/phone setup, encrypted backup and selective restore, wrong passphrase, revoked access, interruption, conflicts, rollback, duplicate groups, new groups, offline queue, latest viewing event, 10 backups/50 MB cap, quota thresholds, last good backup, unlink, pairing expiry/replay, optional VPN handover. |
| Unified content | Same title across IPTV/add-ons grouped without false matches; exact episode identity; manual correction; Watch now/Resume/Find streams/Where to Watch; cast and guest stars; hidden standalone menu; preserve history and filters. |
| Channels | Regional/+1/language feeds remain separate; merge/unmerge reversible; EPG/favourites/history migrate; actual quality vs label, unknown visible, fallback and manual switch, single active connection, local performance not synced. |
| UI | High contrast all themes, 5s carousel pauses on navigation, floating menu, guide, mini player, searchable settings, fullscreen trailers, mobile/tablet/foldable/PiP, low memory and cold start. |
| Football | ESPN browsing zero API-Football requests; More info cached, HT/FT only for actively viewed previously enriched match, no background polling, quota 80/95, ambiguous match fallback, incidents/lineups/stats, spoiler-free and channel mapping. |
| Discovery | Dedup search, watchlist/history, Next Up, release vs availability, countdown cancel, recommendations available, cross-device sync. |
| Deep links | Installed UK apps only; movie and episode 3 exact target vs series/search/home fallback; no browser. Prime Video built-in detection and Prime Channels for Paramount+/Apple TV/HBO Max where available. Test Netflix, Disney+, Prime, NOW/HBO, Paramount+, Apple TV, BBC iPlayer (Gladiator), ITVX (Pitch Perfect 3), Channel 4 (Home Alone 2: Lost in New York); verify current availability before tests. |
| Companion | Authenticated pairing, expiry/replay/cancel, app-only controls, confirmed transfer, old stream released, failed transfer recovery. |
| Recording/enhancements | Permission, connection allowance, local storage/full disk, VPN protection, recording survives appropriate backgrounding; reminders, sleep timer, subtitle compatibility, audio preference, reliable skip metadata, catch-up. |

Before release: run relevant unit/integration/build checks, preserve existing settings through upgrade, verify update detection, document untested hardware and security limitations. No build for documentation-only changes.

## Phase 4A update only

On Fire TV Cube Gen 3 and Android mobile, update in place and compare saved groups, favourites, watchlist, Continue Watching and history. Refresh IPTV. Check All, IPTV and Add ons for the same movie and show, remakes, missing years, hidden and reordered groups. Open each source, play and resume a movie and episode 3. Check Back, remote focus and touch. Load multiple pages, repeat a page, disconnect one source, retry and confirm other results remain usable. Check large lists and memory after repeated returns. Record Pass, Fail or Not tested per device.

## Phase 4B update only

Search Home Alone (1990), Home Alone 2: Lost in New York (1992), Home Sweet Home Alone (2021) and Superbad (2007) with each source filter before loading extra catalogue pages. Check clean titles, one card per film and retained variants. Compare loading, unreachable sources and zero results. On Fire TV and Android mobile or foldable, try Watch now, Choose source, Find streams and Refresh. Restart to check the preferred source, then open Continue Watching and resume a movie and episode 3. Verify the exact episode and position. Verify Where to Watch with installed apps, remote focus after closing dialogs and playback with existing VPN rules. Record real catalogue and playback results separately from fixtures.

## 0.21.49 update only

Record Pass, Fail or Not tested on Fire TV and Android mobile or foldable. Restart with a warm index, disconnect an Add on, check completed and outstanding counts and run Refresh catalogues. Search Interstellar, Interstellar Wars, the three Home Alone titles, Superbad and Game of Thrones. Compare each source filter, retained variants, season 1, specials, resume and episode 3. Check scan progress, device decoder compatibility, recheck, persistence, preference override and the single-link control. Test occupied provider, VPN drop, immediate play, Back and changing episodes against controlled connection logs. Check playback recovery, watchlist and history after updating.

## 0.21.50 update only

Install over 0.21.49. Record Pass, Fail or Not tested for each device. Record failures with title, engine, reproduction steps and redacted diagnostics. Do not share provider URLs or credentials.

| Check | Fire TV | Android mobile |
| --- | --- | --- |
| Update retains library and settings. Automatic probing starts off. Start Home before visiting Movies or TV shows. | Not tested | Not tested |
| Refresh, rebuild and clear via Settings → Provider. Check category order, visibility, stale fallback, progress and search before browsing. | Not tested | Not tested |
| Search Interstellar, Interstellar Wars, Superbad, Dune Part Two, Home Alone, Home Alone 2 and Home Sweet Home Alone. Compare All, IPTV and Add ons. Check unique cards, retained variants, synopsis and distinct adaptations. | Not tested | Not tested |
| Game of Thrones and FROM load seasons, specials and correct IPTV and Add ons episode IDs. Check first regular episode, next and Resume. | Not tested | Not tested |
| Compare Home, Watchlist and Continue Watching. Check remote focus or touch, Watch now with one link, multiple-source chooser, filters, Refresh streams and alternatives after errors. | Not tested | Not tested |
| Verify stored preference and quality after restart on both engines. Compare advertised and verified formats. | Not tested | Not tested |
| Recheck manually, cancel, change episodes, navigate rapidly, play during inspection and retry after failure. Check provider session count, unavailable status and confirmed busy state. | Not tested | Not tested |
| Check VPN loss and recovery, split routes, Live TV switching and playback recovery. Watch for crashes or decoder errors. | Not tested | Not tested |

## 0.21.51 update only

Install over 0.21.50 with no reset. Record Pass, Fail or Not tested per device. Report redacted diagnostics only.

| Scenario | AFTGAZL | Android mobile |
| --- | --- | --- |
| Cold start, relaunch three times and open Home, menu and Settings | Not tested | Not tested |
| Recovery if interrupted, Copy diagnostic, Retry and Open Settings | Not tested | Not tested |
| Movies and TV shows with a large catalogue and repeated details navigation | Not tested | Not tested |
| Compare current, sampled peak and native allocations before and after navigation and backgrounding | Not tested | Not tested |
| Live TV, channel changes, VPN interruption and recovery | Not tested | Not tested |
| Automatic checks off, cancel manual check, start playback during check, verify one provider session | Not tested | Not tested |
| Library, credentials, profiles, preferences, history, watchlists and resume retained | Not tested | Not tested |

On an API 28 test image check logcat for VerifyError on the first real launch. A loading screen or a successful build is insufficient. ART can reject a class before any corresponding UI branch is selected.

## Phase 2 networking upgrade

Use the same provider, network, warmed cache and device for each comparison. Keep diagnostics local and redact addresses, credentials and URLs.

1. On Fire TV (including low RAM where available) and Android mobile, capture 0.23.67 cold/warm HomeDiagnostics.describe() and DeviceMemory.describe(), then repeat on 0.23.68. Compare ten cold launches, peak heap, routed calls, first usable Home and catalogue counts. Record device and OS. No device timings were collected in CI.
2. Install over the existing app. Stop if asked to uninstall. Verify settings, favourites, cached offline Home, TV remote focus, touch and resume.
3. Check VPN lockdown, reconnect, network change, IPv4/IPv6 and DNS on controlled endpoints. Verify exact direct service routing and refused redirects. Exercise Dropbox token renewal, offline edits and three-device sync.
4. Compare large live/movie/series counts and groups. Interrupt refresh, switch account and retry. Verify cached rows survive failure. Check M3U comma titles, logos, groups and existing Xtream catch-up.
5. Browse the guide while refreshing plain and gzip XMLTV. Interrupt after several batches and restart. Verify old guide and timestamp survive, then retry and verify replacement. Confirm failed short EPG retries immediately and valid empty replies cache for ten minutes.
6. Check single-connection handoff, live HLS, VOD and resume. Verify TVmaze/TMDB rows, Not interested and the manual Google AI Settings connection check.

## v0.24.0 performance candidate

Use [the measurement guide](docs/PERFORMANCE.md) on the Cube Gen 3 with the same catalogue, Add ons, settings and network. Use the [manual v0.23.73 baseline](docs/ThirksIPTV_v0.23.73_FireTV_Baseline.md) and the updated benchmark scripts. Never force-stop or clear data to obtain a cold sample. Repeat on a low-memory Fire TV and mobile where available. Record failures and missing measurements separately.

- [ ] Verify certificate and increasing version code. Upgrade without uninstalling. Confirm settings, profiles, hidden groups, manual channel links, preferred variants, artwork, favourites, history and resume positions survive restart.
- [ ] Aim for 10 verified cold launches and 10 same-PID warm resumes per build. Use Close app and verify termination. Record incomplete sets and stop if recovery appears. Compare median, p90 and range. Confirm cached Home is focusable and verify offline, empty provider, recovery and hidden rows. Target roughly 1.5 seconds to usable cached Home and 500 ms for surviving warm resumes.
- [ ] Repeat the five isolated loaded-screen navigation loops and phase-specific memory captures. Keep GPU cache separate from PSS. Sweep Home and browse Movies, TV shows, Live, Guide and Sports Centre while refreshing. Search rapidly, back out, restore focus and switch accounts. Check no stale results, synchronous guide queries, EPG-triggered regrouping, ANRs or layout regressions. Target input p95 below 100 ms where measurable.
- [ ] Check now, next, historical catch-up, short guide, guide replacement and DST boundaries. Check Football Focus, alert timing, spoiler preferences and quotas. Verify disabled alerts stay idle.
- [ ] Provider HTTP 403 blocked the manual playback baseline. After access is restored, smoke-test Live and VOD for 60 seconds each. Switch known-working channels 30 times and inspect provider connection counts. Test retries, VPN loss and consent, split routing, probes, TextureView startup handoff, SurfaceView, native playback and audio switches.
- [ ] Run idle Home for two hours and playback for four hours. Review memory, process changes, pressure events, jank, rebuffering and device-local termination reports. Check pause, stop, replacement, forced process loss, progress resets and cloud conflict handling across devices.
- [ ] Check mobile rotation, PiP, touch, accessibility and foldable resizing. Check gradients, accent, artwork detail, transparency and high-contrast focus on TV.
