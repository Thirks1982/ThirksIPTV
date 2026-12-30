# ThirksIPTV

## 0.24.31 · Details and VOD playback

Movie and TV details share a larger artwork panel, cast portraits and video thumbnails. Matching cached entertainment uploads appear in Videos. Open Find streams from details or Change stream in the player. Use Info to inspect release text, and Filters to save defaults. English only requires declared audio. TV episodes offer a cancellable 10-second transition and session-only Surprise Me shuffle.

## 0.22.2 · Live TV list quality details

Hold Select on a channel, or touch and hold, to compare advertised and confirmed quality for its sources. The list summarizes the default source and displays a warning if its latest attempt failed within 24 hours. Opening quality details leaves playback untouched.

## 0.22.1 · Match Live TV quality variants by name

Known provider prefixes, repeated country prefixes, and trailing quality labels now normalize across groups. Distinct time-shifted and regional feeds remain separate.

## 0.22.0 · Live TV channel quality

- Merge Live TV quality variants across visible groups with reversible manual overrides.
- Choose a preferred source or toggle a shared favourite from fullscreen and mini players.
- Persist detected quality and playback outcomes from normal viewing. Advanced fallback and Dropbox integration remain deferred.

## 0.21.43 · Dropbox milestone 1

- Settings → Dropbox Sync & Backup adds manual encrypted backups and validated, category-by-category restore. Use the same passphrase on both devices. Store it separately.
- Connect through Dropbox in a browser or scan the authorisation QR on a trusted phone and enter Dropbox's one-time code on the TV.
- To move WireGuard profiles, opt in on both backup and restore. Disable source auto-connect and disconnect it before handover. Choose the new profile manually on the destination. Simultaneous use requires separate identities.
- Automatic cleanup reserves the newest authenticated backup, checks revisions and pauses on unsafe cleanup. Disconnect retains local settings and remote backups.
- Reopen after restoring settings. Refresh the catalogue after changing providers. No automatic sync or cloning.

[Signed build 338-2](https://github.com/Thirks1982/ThirksIPTV/releases/tag/build-338-2) · 0.21.43 · Android versionCode 438002 · c157169. [CI](https://github.com/Thirks1982/ThirksIPTV/actions/runs/49514575877) compiled, verified signing and published after a Maven 429 on attempt 1. Focused JVM tests passed 10/10. Device and live Dropbox checks pending.

## 0.21.44 · Fire TV Dropbox code entry

Owner confirmed Android backup on 0.21.43 and reported inaccessible one-time code entry on Fire TV. The TV sign-in pane now focuses Enter one-time code alongside the QR, opens the existing masked system editor on Select and focuses Finish connecting after entry. Mobile retains its original field. Verify remote focus, Select, Cancel, Save and successful linking on Fire TV. Device checks pending.

## 0.21.45 · Dropbox restore reporting

Backup and restore show category counts, filtered values and duplicate WireGuard profiles. Select All covers ordinary categories while WireGuard retains its explicit switch. Restore checks imported WireGuard bytes against encrypted local storage and refreshes the VPN lists. Existing profiles remain inactive unless selected by the user. Destination-device acceptance pending.

## 0.21.46 · WireGuard backup retry

Keep WireGuard selected after upload failure, block empty opted-in exports and show explicit VPN counts. The cross-device regression uses the production encryption format and separate device keys. Fire TV acceptance remains pending.

## 0.21.47 · Unified catalogues

- Browse IPTV and configured Add ons together in Movies and TV shows, or filter by source.
- Group matching titles and share missing artwork and metadata. Keep original playback and episode IDs.
- Load additional catalogues and pages on demand. Retry individual failures while browsing other sources.

## 0.21.48 · Unified details and source selection

- Search configured Add ons directly from Movies and TV shows. Exact title matches appear first.
- Remove known provider and quality tags from titles while retaining the original streams and episode IDs.
- Open unified details with Watch now, Resume, Choose source, Find streams and a separate Where to Watch dialog.
- Remember a source after successful playback. Find streams queries compatible Add ons on demand.

## 0.21.49 · Catalogue refresh, episode matching and stream quality

- Restore cached catalogue pages automatically, refresh stale data and report source failures.
- Reconcile ranking labels, country tags and missing years with additional evidence. Combine episode mappings and keep specials accessible.
- Inspect known movie or selected episode variants sequentially. Choose playback preferences, follow progress and recheck quality from details.

## 0.21.50 · Catalogue and playback stabilisation

- Automatic media checks start off. Manual checks show progress and cancellation. Playback waits for probe cleanup and previous player requests.
- Home now prepares the same title groups as Movies and TV shows. Search and details retain duplicate variants. Consolidated TV metadata keeps valid episodes when another record is incomplete.
- Direct links remain selectable when inspection or the provider status API fails. Review sources after an error, filter Add ons links, refresh discovery and see playback evidence on Resume.
- Settings → Provider offers Refresh catalogues, Rebuild unified catalogue index and Clear catalogue and matching cache.

## 0.21.51 · Android 9 startup hotfix

- Isolate navigation dialogs, screen routing and pane bodies to avoid the generated register read that crashed 0.21.50 before Home.
- Show sampled heap use, native allocation and memory classes. Copy the latest local diagnostic from Recovery.
- Scale artwork, EPG, metadata and index prefetch budgets. Release temporary caches on Android memory pressure.
- Skip optional IPTV media checks without a known free slot. Preserve the existing playback preferences, account data and default-off automatic inspection.
