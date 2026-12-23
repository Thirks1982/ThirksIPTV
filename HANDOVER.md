# Codex handover — 15 December 2026

## Hardening branch awaiting owner review

`feature/hardening-fixes` adds debug JUnit to `bash scripts/check.sh`. Run the [device checklist](TEST_PLAN.md#hardening-device-regression) before approval. Keep production releases and merges on hold. The separate release build phase is recorded in ROADMAP.md.

Treat catalogue URLs, playlist URLs, historical state and corruption backups as sensitive. Only the provider login record is migrated. A lost device key requires reconnecting or restoring the provider from a portable backup. Before any downgrade retain an encrypted backup. Older builds cannot read the encrypted preference. Never uninstall to force a signing mismatch.

Repository: Thirks1982/ThirksIPTV, main. Pre-documentation head b2f299f12e40e7e65ca4ba07bac8ef00286865d1. Existing BACKLOG.md identifies current release 0.21.42; this is repository documentation, not a fresh APK verification. Planning completed with 104 decision references and 11 ordered phases; five features deferred. No app code changes or builds in this handover.

Read AGENTS.md, DECISIONS.md, ROADMAP.md, BACKLOG.md and TEST_PLAN.md. Start Phase 1 only when asked. Audit actual code, current branch/build and existing tests; reconcile partial implementations before proposing changes. Immediate historical verification: split routing/playback rules on Fire TV and Android mobile; manual WireGuard confirmed 0.21.38; IPv4 direct route tests on mobile 0.21.41, IPv6 unverified. Preserve this evidence and do not infer all playback is protected.

Known issues to reproduce: remote focus jumps to left pane, search keyboard steals focus, black screen with audio on some channels, Native diagnostics gaps, mobile rotation, deep link candidate button failures, Sports Centre competition/incident/lineup gaps. Some may already be fixed; audit before editing. Provider single connection and Fire TV Cube Gen 3 are key constraints. Existing backlog includes more historical findings.

Suggested first Codex prompt:
> Read the repository planning documents and audit Phase 1 against current code and tests. Report shipped/partial/missing features, regressions, and a small first release plan. Follow approved defaults and preserve existing behaviour. Do not start later phases without my testing feedback. Include build number and update-only checklist for each actual release.

Dropbox public app key was supplied in planning; obtain from owner-approved configuration before implementation; redirect registration pending. Do not embed secrets. Windscribe supported third-party login API not verified; manual WireGuard import remains the practical route. Exact buffer values and release numbering are to be decided after audit.

## Approved visual design supplement

Read [DESIGN.md](DESIGN.md) before UI or related feature work. It records the subsequent owner-approved design and interaction requirements. Existing decision defaults and phase order remain authoritative; conceptual artwork is not implementation evidence.

## 0.21.43 · Dropbox priority exception

Base e3ba04b, local code 91. CI derives versionCode from run number and attempt. Use the signed main workflow only. Dropbox App Folder uses the supplied public key and manual no-redirect offline PKCE. The QR contains the public authorisation URL only. Check account_info.read, files.metadata.read, files.content.read and files.content.write.

Storage is an allowlist over the existing single provider, source-hashed group preferences, library, Add ons, API keys, followed teams, Home and theme settings. WireGuard is separate and off by default. No catalogue, EPG or OAuth state in archives. Gzip JSON is bounded to 8 MB before compression. Version THIRKS01 uses PBKDF2-HMAC-SHA256 (600,000 iterations) and AES-256-GCM. Keep the same passphrase for automatic pruning. Unrecognised files count towards space but are never removed. Only perform one upload at a time across devices.

Validate the update on both devices per TEST_PLAN.md Dropbox and relevant VPN/playback rows. Verify existing login, favourites and VPN selection survive upgrade. Stop source auto-connect and disconnect before selecting a restored profile. Refresh the provider after account changes. Reopen for cached UI state. Restore handles reported write failures with reverse-order undo in memory. Process death during local apply is not covered. No live Dropbox or physical-device results yet. Await owner feedback.

Focused JUnit run before CI passed 10/10 on the JVM, covering PBKDF, authenticated round trip, selection and WireGuard opt-in, session URL filtering, wrong passphrase, corruption, retention, quota, interruption and rollback order. No live API or device tests.

[Signed build 338-2](https://github.com/Thirks1982/ThirksIPTV/releases/tag/build-338-2) · 0.21.43 · Android versionCode 438002 · c157169. [CI](https://github.com/Thirks1982/ThirksIPTV/actions/runs/49514575877) compiled, verified signing and published after a Maven 429 on attempt 1. Focused JVM tests passed 10/10. Device and live Dropbox checks pending.

## 0.21.44 · Fire TV Dropbox code entry

Owner confirmed Android backup on 0.21.43 and reported inaccessible one-time code entry on Fire TV. The TV sign-in pane now focuses Enter one-time code alongside the QR, opens the existing masked system editor on Select and focuses Finish connecting after entry. Mobile retains its original field. Verify remote focus, Select, Cancel, Save and successful linking on Fire TV. Device checks pending.

## 0.21.45 · Dropbox restore reporting

Backup and restore show category counts, filtered values and duplicate WireGuard profiles. Select All covers ordinary categories while WireGuard retains its explicit switch. Restore checks imported WireGuard bytes against encrypted local storage and refreshes the VPN lists. Existing profiles remain inactive unless selected by the user. Destination-device acceptance pending.

## 0.21.46 · WireGuard backup retry

Keep WireGuard selected after upload failure, block empty opted-in exports and show explicit VPN counts. The cross-device regression uses the production encryption format and separate device keys. Fire TV acceptance remains pending.

## 0.21.47 · Phase 4A

Dropbox and VPN parked by owner. Stop for device feedback before Phase 4B. CatalogueGrid reads visible provider lists and configured browseable manifests in batches of three. It starts one page each from up to two providers. Use More Add ons, provider groups and Load more for further pages. Search filters loaded titles. Existing manifest and page caches are reused. Refresh IPTV once to populate new optional external ID and year fields on old installations.

Catalogue.kt retains original listings in memory. All opens the first eligible IPTV listing when available. Filter to Add ons or a specific group for its original details and episodes. Conflicting IDs or years and insufficient evidence may leave separate cards. History and playback keys are unchanged. No migration.

## 0.21.48 · Phase 4B

Unified browse shares the standalone Add ons search request and page cache. The search requires the manifest to advertise search support. Browse still fetches pages incrementally. Matching accepts explicit IDs and exact normalized titles with a compatible release year. Conflicting evidence can keep separate cards. A title opened before its other catalogue listings have loaded may have fewer sources; search or Find streams can discover more.

Source preference keys store hashes of original listing IDs and successful stream identities. Add ons links can expire. Refresh streams to resolve a new link. Resume uses existing viewing history and an explicit saved position. No progress migration. Episodes use source episode IDs when supplied and IMDb season/episode IDs when supported. Where to Watch uses the existing installed-app integration.

Stop before Phase 4C and await Fire TV and Android feedback.

## 0.21.49 · Catalogue corrections and quality selection

The Fire TV screenshots showed inconsistent groups between search and browsing. The grid previously rebuilt from a few in-memory pages and queried one metadata provider per detail entry. The index now owns automatic page refresh. Use Refresh catalogues from either grid. Playback → Stream quality scanning controls inspection and ranking. Select Remember after successful playback in the source dialog to pin an eligible source.

Check against actual provider listings and mappings. Stream URLs and manifest settings can change. A changed URL gets a new quality record. MP4 and Matroska header reads require enough initial metadata or working byte ranges. HLS reports advertised master-playlist limits. Other containers, encrypted streams, missing headers and large indexes may return unknown. Provider counters are snapshots. Check connection release and network routing on devices. Stop before Phase 4C.

## 0.21.50 · Phase 4A/4B stability gate

Code inspection found that Home relied on a previous grid visit, filtering could discard variants before matching, and stream lookup expected a single manifest to supply both search and playback. A status check for optional inspection could disable direct playback. Player stop did not wait for loader close. The changes address those paths. An empty full metadata response could replace artwork and other populated fields. An invalid IPTV episode row could fail the entire season. Unified details now shares one series response per IPTV series ID and merges non-empty metadata.

No device crash trace was available. The crash cause, decoder pressure, native release timing and provider-side disconnect remain unconfirmed. Diagnostics include player and index stages plus heap usage. Request the redacted report and reproduction steps if a crash recurs. Reproduce with automatic checks off before opting in. Check both engines. ExoPlayer loaders are tracked, Android Native exposes release and first-frame events but no server-side close acknowledgement. A 750 ms local grace is followed by a bounded account check where available. A retired loader still open after 22 seconds needs Retry.

Use Settings → Provider → Refresh catalogues for the global VOD refresh. Rebuild discards derived partitions and mappings and requests refresh. Clear drops derived caches, retaining source data and library. Background refresh can populate them again. Existing IPTV account, Add ons, VPN, Dropbox and viewing data do not require a reset. Signed links with unknown expiry may still need Refresh streams. Unknown identifiers, ambiguous remakes or insufficient corroboration can leave separate cards. Probe limits and unsupported stream types from 0.21.49 still apply. A playback format does not verify HDR or Atmos output.

## 0.21.51 · Android 9 startup hotfix

Reproduced on the official x86_64 Android 9 API 28 image with the published 0.21.50 APK. Logcat reported the same App line 1057 and StartLibrary line 147 as AFTGAZL. The verifier message, with the installation path omitted, was

```
java.lang.VerifyError: Verifier rejected class com.thirks.iptv.MainActivityKt$App$42: void com.thirks.iptv.MainActivityKt$App$42.invoke(androidx.compose.foundation.layout.BoxWithConstraintsScope, androidx.compose.runtime.Composer, int) failed to verify: void com.thirks.iptv.MainActivityKt$App$42.invoke(androidx.compose.foundation.layout.BoxWithConstraintsScope, androidx.compose.runtime.Composer, int): [0x1AAA] copy1 v3<-v259 type=Undefined cat=1
```

dexdump of classes3.dex at 0x1AAA confirms move/from16 v3, v259 just before remembered dialog setup. The failing invoke had 266 registers. The nested Content grew from 38,250 to 38,746 code units between 0.21.49 and 0.21.50. Splitting just Content still left 267 registers in invoke during a DEX-only check. Isolate both navigation dialogs and the screen bodies and reduce captures passed to Content. Kotlin 1.9.24 matches Compose compiler 1.5.14. The workflow uses D8 with core library desugaring, minSdk 23 and no R8 minification. No missing framework method was reported. These observations locate the invalid generated code but do not isolate a particular compiler pass. Keep API 28 cold startup in the regression gate.

The AFTGAZL report supplied 54 MiB used of 384 MiB maximum with media and catalogue idle. No normal/large class pair, native allocation or peak was available from that report. Read the new device metrics under Settings → Playback or copy the latest diagnostic in Recovery. Peak is sampled in the process and can miss brief spikes. Native heap excludes other processes and some graphics allocations. Diagnostics are local, limited to six records and 64 KiB of text characters. They include bounded ART messages and cause frames. Untrusted arbitrary provider errors omit message bodies.

For a regression, record screen, build, device, last actions and the redacted diagnostic. Do not clear data or uninstall. Keep further Phase 4 work on hold.
