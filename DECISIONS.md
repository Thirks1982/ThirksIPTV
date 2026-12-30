# ThirksIPTV — Decision register

Approved planning baseline: 15 December 2026. Requirements are not implementation claims. Latest decisions override conflicting historical backlog entries. Deferred items are not authorised for current implementation.

## Owner-approved development workflow — 28 December 2026

AGENTS.md is the authoritative delivery workflow: requested changes go directly to main, without separate branches or PRs unless explicitly requested. Verify full affected functionality, run necessary local checks, push and report submission, then stop. Owner monitors CI and performs device acceptance. This supersedes historical branch and publication-wait instructions, not product safety or feature approval gates.

## Live catalogue startup · 0.24.34

Cache derived identities, legacy aliases and broadcaster names in one private no-backup file up to 16 MiB. Match the ordered inputs including hidden siblings using a versioned digest. Change the schema key when matching rules change. Reapply visibility and current preferences in memory. Exclude this disposable file from sync. Treat corrupt or unavailable data as a cache miss.

Home can become interactive while the live index finishes. Keep the worker mounted during this transition and publish only results for the current catalogue and visibility. The startup watchdog checks for unchanged progress after library initialisation.

## Dropbox and devices

- **D001** — Dropbox App Folder provider; OAuth authorization code PKCE, offline refresh, public app key, phone-assisted TV setup; no embedded secret.
- **D002** — Encrypted manual backup and selective restore first; AES-256-GCM, passphrase KDF, Keystore, compression, validation and rollback.
- **D003** — Named devices, last sync, per-device selection, unlink without deleting downloaded data; authenticated short-lived QR/code pairing, both confirm.
- **D004** — Clone configuration and send selected settings to authorised devices.
- **D005** — Automatic sync after restore verified: on open, playback stop, debounced edits, best-effort background, offline queue; revision checks, stable IDs, tombstones, latest valid viewing event not maximum position.
- **D006** — Optional encrypted WireGuard sharing, deliberate handover, no auto-connect on newly restored device until confirmed; separate profiles for simultaneous use.
- **D007** — Monitor Dropbox account allowance and app usage; warn 80–89%, recommend cleanup 90–94%, pause automatic uploads at 95%, queue when full; manual preflight.
- **D008** — Retain 10 backups.
- **D009** — 50 MB app storage cap takes precedence over count; protect last known good backup.
- **D010** — Automatic cleanup oldest eligible backups first; pause if unsafe; never delete unrelated files.
- **D011** — Provider-independent storage interface; Google Drive/OneDrive later.

## Football

- **D012** — Hybrid provider option alongside ESPN and API-Football; preserve settings.
- **D013** — ESPN primary for fixtures, results, tables, favourite teams, standard incidents and lineups where available.
- **D014** — API-Football enrichment only for missing enhanced details; validate teams, competition and kickoff before linking IDs.
- **D015** — Quota warning 80%, stop enhanced at 95%, ESPN fallback; use actual allowance where available.
- **D016** — Cache provider mappings and responses, share Home/Sports Centre; completed matches 30 days, deduplicate requests.
- **D017** — Match centre Overview, Lineups, Stats, Ratings, H2H where available.
- **D018** — Match IPTV channels using EPG confirmed vs suggested; HD/4K variants.
- **D019** — Remember preferred channels.
- **D020** — SUPERSEDED: periodic enhanced refresh; do not implement.
- **D021** — More info on demand; standard browsing/opening uses ESPN only.
- **D022** — Half-time/full-time enhanced snapshots once each only for actively viewed match previously enriched; no background fetch.
- **D023** — Reuse cached enhanced details, show last updated; manual refresh explicit; retain HT/FT snapshots.
- **D024** — No background API-Football polling; up to three automatic/on-demand fetch cycles is not a guarantee of three HTTP requests.

## VPN

- **D025** — VPN dashboard: location, protocol, duration, handshake, route verification, saved locations and diagnostics.
- **D026** — Split routing exact approved services; verified network-specific DNS/HTTPS, no global binding or unapproved redirects, respect lockdown.
- **D027** — Require auto-attempt before playback.
- **D028** — Auto reconnect, stop protected playback on drop, verify route before resume.
- **D029** — Saved/favourite locations; remember last successful.
- **D030** — Encrypted optional profile handover via authorised devices.
- **D031** — VPN preferences per final defaults below.
- **D032** — Isolation testing on Fire TV and mobile; DNS, IPv4/IPv6, retries, redirects, both players.
- **D033** — Warn on unsuccessful connection.
- **D034** — Explicit Watch anyway override; never silent bypass.
- **D035** — Offer retry and manual alternative location.
- **D036** — Override current playback session only; Strict Require option without override.

## Streaming services

- **D037** — Improve installed-app deep links; UK availability, service logos and diagnostics.
- **D038** — Exact movie/episode links; test episode 3, not just series page.
- **D039** — Prime Video Channels alternatives where available.
- **D040** — Remember preferred service; installed apps only.
- **D041** — External launch history separate from verified viewing progress.
- **D042** — Fallback series details then in-app search; ask before homepage; no browser fallback.
- **D043** — Sync service preferences via Dropbox.

## Playback

- **D044** — Bounded recovery; ExoPlayer default, HLS preferred for live, original provider format for VOD; alternative supported formats and Android Native, no VLC; release old connection first.
- **D045** — Remember successful per-channel engine/format/buffer.
- **D046** — Balanced buffer default; Low latency, Stable, Maximum stability, Custom; tune values after audit.
- **D047** — Buffer history (60 seconds), startup, bitrate, dropped frames, decoder, codec, audio, route; unavailable values explicit.
- **D048** — Verified resolution, HDR, Dolby Vision, Atmos signalling, codec, FPS; distinguish advertised, detected and confirmed output; EAC3 alone not Atmos.
- **D049** — Detect audio-only/black screen via frame/decoder signals, not dark scenes; distinguish audio-only channels.
- **D050** — Player controls Play, Retry, AV, Aspect, VPN, Options, Close; options engine, format, buffer, diagnostics, return details, remember; mini/full controls.
- **D051** — Provider account status active/max, expiry, HTTP/startup/route diagnostics on demand or cached; redact credentials.
- **D052** — Local playback health stats, exclude from cloud.
- **D053** — Optional USB disk cache subject to permissions/performance; disk cache separate from memory buffer; existing 300 MB preference.
- **D054** — Release prior connection before retry/transfer; respect provider limits and VPN.

## UI

- The owner approved Cinematic startup screen and Movie and TV quotes on startup in Appearance. Both default on and follow the UI sync category. Recent quote indices, timing history and performance logs stay local.
- On cold startup, offer a newer signed build before library and catalogue work. Limit the automatic release lookup to 1.5 seconds. Continue on decline, offline, error or timeout. Keep preparation paused during review and installation. Preserve direct recovery access to Settings.
- Prioritise cached Home and active playback. Defer automatic maintenance during navigation. Keep manual actions, configured Football Focus alerts, VPN checks, single-stream handoff and paid-request safeguards. The owner prioritises a responsive first screen over the original 1,500 ms Cube Gen 3 target. Keep catalogue-wide live identity work in the background index and reuse its published recent channel keys.

- **D055** — Customisable cinematic Home, 5s carousel paused during navigation, landscape Continue Watching, separate recent live channels, adaptive artwork, rounded corners.
- **D056** — Floating narrow expandable overlay menu, reorder/hide; search icon; Favourites within Live TV.
- **D057** — High contrast remote focus default; Subtle/Bold alternatives; consistent all screens.
- **D058** — Restore focus/scroll, prevent sidebar jumps and keyboard stealing focus.
- **D059** — Combined Live TV/EPG, Continue Watching default, larger mini player, logos, density and last group/channel.
- **D060** — Unified details, poster backdrop, episodes visible, Resume details first, fullscreen trailers, separate horizontal Where to Watch dialog.
- **D061** — Dark glass default; Midnight, OLED black, Emerald, Adaptive alternatives; adaptive colours, blur, transparency, animation, clock size, artwork quality, reduced motion.
- **D062** — Searchable organised settings; reset category, distinguish local vs synced.
- **D063** — Mobile bottom navigation Home, Live, Movies, More.
- **D064** — Adaptive tablet/foldable layouts.
- **D065** — Mobile PiP.
- **D066** — Preserve playback during rotation.
- **D067** — Hardware-aware performance, lazy artwork, caching, adjacent preload, debounced background work, reduced motion, preserve state.
- **D068** — Sync UI preferences via Dropbox.

## New features

- **D069** — Universal search across sources, actors, EPG and sports; group duplicates.
- **D070** — Universal watchlist/history, watched/unwatched, manual marks, collections, sync known progress.
- **D071** — Next Up, release calendar, optional notifications, distinguish scheduled vs available, next episode countdown/cancel.
- **D072** — Personalised recommendations using history/TMDB, prefer available content.
- **D073** — DEFERRED: sports multiview.
- **D074** — Live sports score overlay, ESPN, optional goal alerts, favourite teams, spoiler-free.
- **D075** — Phone companion remote within ThirksIPTV, keyboard, send content, secure pairing.
- **D076** — Cross-device playback transfer, confirm, release old stream first, resume original if failed.
- **D077** — Smart collections.
- **D078** — Duplicate content detection using stable IDs, manual correction.
- **D079** — Preferred content sources.
- **D080** — EPG reminders.
- **D081** — Sleep timer.
- **D082** — DEFERRED: multiple user profiles.
- **D083** — DEFERRED: parental controls.
- **D084** — DEFERRED: Trakt integration.
- **D085** — Automatic subtitle discovery from compatible sources.
- **D086** — Remember audio language/format preferences.
- **D087** — Skip intro/credits only with reliable timing metadata.
- **D088** — Catch-up calendar.
- **D089** — DEFERRED: local media library.
- **D090** — IPTV recording subject to provider permission, connection allowance and local storage; no cloud recordings.

## Unified catalogues and channels

- **D091** — TV show cast bios, photos, characters, filmographies, creators/writers/directors and episode guest stars where available.
- **D092** — Unified IPTV and compatible Add ons catalogues; shared movie/show identity, installed services as watch options.
- **D093** — Watch now preferred playable source; Resume saved position; Find streams queries configured add-ons; Where to Watch installed apps; no immediate source means Find streams.
- **D094** — Unified movie/show details and episode pages.
- **D095** — Source filters All, IPTV, Add ons, Streaming services.
- **D096** — Add ons management in Settings; standalone menu hidden by default, optionally visible.
- **D097** — Persistent per-variant verified live quality, bitrate, HDR, Atmos, FPS, codecs, startup, buffering, failures, last checked.
- **D098** — Automatic duplicate channel merging enabled; do not merge regional, +1, language or differing programme feeds.
- **D099** — Manual merge/unmerge; reversible and preserve original IDs.
- **D100** — Quality selector via long press/player; Auto, Highest quality, Stability first, Maximum FHD, Maximum HD, Manual.
- **D101** — Automatic default balances verified quality and reliability; unknown visible, provider labels distinct.
- **D102** — Automatic alternative variant fallback after bounded failures, release old connection, respect VPN.
- **D103** — One EPG/favourite/history per merged channel; preserve existing data; sync merges and preferences, not device performance.
- **D104** — Learn quality from normal viewing, no mass background channel scans.

- **D105** — Football Focus restores active alert subscriptions and a current pinned fixture after process restart. Pins and alert subscriptions are independent. Score polling uses the existing ESPN gate, with a fresh incident baseline on restart and local session diagnostics.
- **D106** — Unified details show Resume last link from successful Add-on history for the matched movie or episode. A stale link leaves progress available to Find streams. Resume uses the normal playback protection and handoff.
- **D107** — Stream language evidence is ordered playback verified, advertised, inferred and unknown. English only accepts inferred English through explicit opt-in. MULTi alone supplies no language.
- **D108** — Unified stream filters default to a maximum of 30 GB for movies and 10 GB per episode. Unlimited and custom limits are independent by media type. An enforced maximum excludes unknown individual sizes by default, including uncertain pack sizes. Defaults use the existing Services sync field.

## Unified Discovery and My Library · 0.24.37

- **D109** — The owner approved the source-backed Search, My Library and Streaming Hub design with service logos. Consolidate the five service entries into one hub. Worldwide is the default, with a UK only switch. Since TMDB ignores provider filtering without a market, Worldwide combines bounded GB, US, CA, AU, DE and FR direct catalogues with regionless brand matches. Regionless matches carry unknown local availability. Use Where to Watch for local offer types, including rentals and Prime Video Channels. The UK-only catalogue keeps verified UK direct subscriptions and Netflix UK chart behaviour.
- **D110** — Use verified TMDB brand companies, originating networks, franchise keywords and collection IDs. A production credit alone does not establish a platform Original. Preserve reviewed Apple film and documentary mappings where origin cannot be determined by a bulk query. Stage requests away from playback, retain positive cached evidence on failures and capped results, and prevent a partial result deleting prior evidence. Reuse the hub database, title artwork cache and existing shared release metadata. The Disney+ GB pilot issued nine Marvel and six Pixar Discover requests. It returned 106 Marvel matches (65 outside the reviewed list) and 91 Pixar matches (80 outside the reviewed list), before the app’s confirmed catalogue intersection. Two directory requests and six baseline pages brought the measurement to 23 total calls.
- **D111** — Search local catalogue groups, merged live identities, cached people and service membership first. Remote people and Add-on results are debounced, cancellable and associated with the current query. Selection opens the existing details flow. Persist neither search queries nor active playback across devices.
- **D112** — My Library keeps canonical movie and exact episode projections over the existing stores. Extend Favourites and UI preferences within their existing encrypted scopes. Keep legacy sync IDs and the timed progress reset mechanism, preserve known next-episode hints on sequential progress rows and keep shuffle from advancing the sequential cursor. Imported service logos identify the services. Artwork sources are Dashboard Icons for Disney+, Apple TV, Paramount+ and Netflix, and the HBO Max wordmark from the public Nuvio artwork repository.

## Final defaults (owner approved)

- VPN: connect on opening; reconnect on drop; resume after verified reconnect; disconnect on leaving (do not interrupt active protected PiP/recording; never disconnect another app's VPN); remember last successful location; no VPN status indicator beside clock; revalidate network changes; manual location switching enabled; automatic alternative location selection disabled; optional encrypted WireGuard sharing enabled; diagnostics enabled; session-only Watch anyway; Strict Require available.
- Require: Live TV, catch-up, IPTV movies, IPTV TV shows, Add ons streams. Optional: trailers and external streaming apps. Require attempts connection, warns on failure, offers retry, location, explicit Watch anyway or cancel. Strict Require never offers override. External apps system-managed, no protection guarantee.
- VPN route: IPTV provider and Add ons streams. Direct: ESPN, API-Football, TMDB, Dropbox, trailers. Direct only when verified and allowed; otherwise normal route or fail safely; protected traffic never silently bypasses. Extend existing exact-host allowlist carefully for Dropbox/trailers; validate redirects and CDN boundaries before enabling.
- Dropbox default sync: IPTV accounts/credentials, playlists, API keys, configured add-on manifests/settings, group ordering/visibility by source and content type, favourites, watchlists, progress/history, teams, Home layout/theme, channel merges and quality preferences. Optional off: VPN routing/profile sharing, playback/buffer and device display settings. Exclude OAuth tokens, pairing secrets, caches, artwork, EPG, temporary files, diagnostics and device performance. WireGuard private keys only in explicitly opted-in encrypted profile transfer, never logs or pairing codes. Preserve new groups and handle duplicate names.
- General: hardware-aware UI optimisation; preserve settings on updates; remember preferred movie/show source; auto next episode with cancel countdown; hide sports scores in spoiler-free mode; prefer verified quality over labels; device-local quality measurements; manual correction of matches; reversible merging; confirm playback transfer; check connection allowance before recording; local recordings; detect updates on open; owner testing feedback before next major phase.
- Dark glass default, High contrast focus, Automatic channel quality, merging enabled, standalone Add ons hidden by default, Dropbox channel preference sync enabled.

## Implementation notes

The Dropbox public app key was supplied in planning; retrieve from owner-approved configuration (not a secret); never commit credentials or tokens. OAuth redirect registration remains to be implemented/verified. Exact buffer values, cache TTLs other than explicitly specified, and release numbers require audit. Existing route validation evidence is IPv4 only; do not claim IPv6 or leak protection without controlled tests.

## 0.21.49 · Owner-directed corrections to D048, D054, D067, D078, D079 and D092–095

Use the cached IPTV database and atomic per-catalogue Add ons files. Reconcile visible partitions using source IDs, external IDs and conservative title evidence. Refresh stale sources after six hours while the app is running. Discovery accepts three concurrent Add ons catalogue requests and one sequential IPTV refresh. Search remains independent. Xtream returns whole movie and series lists per request.

Inspect only the open title or selected episode. Defaults are automatic checks for both source types, one probe, five seconds per media request sequence and a seven-day variant cache. Retry unknown results after 15 minutes or on manual recheck. Keep a two MiB media limit. A probe reports source metadata and initial latency. Only normal playback supplies observed starts, stalls and errors. Device HDR and Atmos output require separate verification.

Add-on playback follows the movie or episode VPN rule, including saved links and stream changes. Ambiguous legacy VOD links follow the stricter rule.
When the preferred resolution has no eligible match, show the highest lower known resolution within all other requirements. Strict resolution disables fallback. Keep the original preference and sync the option with existing VOD filters.

Explicit successful selection takes priority when eligible. Automatic, quality, stability, IPTV, Add ons, 1080p and ask modes apply to known links. Keep specials accessible and start new sessions on a regular episode when available.

## 0.21.50 · Stability override for Phase 4A/4B

Automatic media checks default off, including on upgrades from 0.21.49. A new explicit opt-in enables them. Catalogue refresh remains independent. Manual checks retain the five-second default and 2 MiB read budget. Probe evidence defaults to seven days, while playback evidence survives probe expiry. Provider status failure skips an optional Xtream probe but permits a user playback request. A confirmed full account gets one delayed recheck before playback is held. A local handoff retires stale opens and drains probe and player work before switching. A provider counter is a snapshot and cannot reserve a slot.

Keep quality visibility separate from identity and retain the original provider records for source selection. Leave Phase 4C gated on device feedback.

## 0.21.51 · Android 9 stability

Keep the existing largeHeap request. Budget against the granted Java limit, Android low-RAM flag and total physical memory. Retain playback buffer preferences and persistent storage. Trim disposable caches on pressure. Sampling and memory limits do not correct bytecode verification. Automatic checks stay off by default. Skip optional IPTV checks without a matching provider and confirmed capacity. Preserve normal playback on a status API failure.

## Hardening review on feature/hardening-fixes

- Keep provider traffic on the existing route. Accept HTTP and HTTPS, require successful HTTP status and cap playlist imports at 32 MiB of actual data. Allow 15 seconds to connect and 60 seconds per read. Preserve existing raw catch-up links and encode new credential segments once.
- Serialise catalogue refreshes separately from settings and reject stale results after a source replacement. Preserve damaged settings before reset and treat corruption copies as sensitive local files.
- Keep the provider login encrypted in device preferences. Verify encryption before removing the JSON login. Preserve the existing passphrase-protected account row for transfer between devices. Keep THIRKS01 and UTF-8 PBKDF2-HMAC-SHA256 at 600,000 iterations on all supported APIs.
- The owner accepted the integrated performance overhaul and explicitly approved production R8 and resource shrinking in 0.24.18. Use the non-debuggable release variant for the existing signed APK. Keep debug available locally. Block publication on a signer or package mismatch. Preserve version sequencing, data formats and the updater contract. Store only an encrypted R8 mapping in Actions, separate from public release assets. See [production notes](docs/PRODUCTION.md).
