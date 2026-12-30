# ThirksIPTV

Android and Fire TV media application built with Kotlin, Jetpack Compose and AndroidX Media3. Use authorised media sources only.

## Installation and development

- [Signed APK releases](https://github.com/Thirks1982/ThirksIPTV/releases) — use the existing signed update path to preserve app data.
- [Build workflow](https://github.com/Thirks1982/ThirksIPTV/actions) — see AGENTS.md for release and compilation instructions.
- Android API 23+, compile SDK 34, JDK 17. See app/build.gradle.kts for the current source version and dependencies.

## Project documentation

| Document | Purpose |
| --- | --- |
| [AGENTS.md](AGENTS.md) | Development workflow, safety and build constraints |
| [DECISIONS.md](DECISIONS.md) | Owner-approved requirements and defaults |
| [DESIGN.md](DESIGN.md) | Visual and interaction requirements |
| [ROADMAP.md](ROADMAP.md) | Historical approved phase order and priority exceptions |
| [BACKLOG.md](BACKLOG.md) | Active work and outstanding device acceptance |
| [SPORTS_DATA.md](SPORTS_DATA.md) | Sports provider research, integration evidence and limitations |
| [TEST_PLAN.md](TEST_PLAN.md) | Release acceptance and regression checks |
| [HANDOVER.md](HANDOVER.md) | Historical development handovers |

## Working on the project

Start with AGENTS.md and the documents relevant to the requested change. Check current source and recent backlog entries before relying on older handovers or phase descriptions. A checked backlog item is not proof of device acceptance. Preserve owner-approved defaults and obtain approval before implementing deferred features.

Keep credentials, private provider URLs, signing secrets and unredacted diagnostics out of this public repository. Documentation-only changes should not trigger APK builds.

Historical release notes and the original backlog: [archive](docs/archive/BACKLOG-through-2026-12-21.md). Consult only when needed for a specific historical question.

### Netflix UK

Enable Netflix and arrange its 21 categories in **Settings → Streaming Service Hubs**. Position is shared with Appearance. Configure an existing TMDB key in API settings. The first full catalogue can take several minutes of idle foreground time. During initial sync a preview shows up to 80 titles per unfinished media type and either completed section remains browsable while the other finishes. Interrupted scans resume after the last saved page within 24 hours. Inconsistent scans restart without replacing the last complete catalogue. Movies and TV scan concurrently within the existing idle limits. Manual refresh remains available. Refresh waits during navigation or playback. Search and categories use the local catalogue. Visibility and row preferences travel with encrypted UI sync. Provider data stays on this device.

[JustWatch via TMDB](https://developer.themoviedb.org/reference/movie-watch-providers) supplies GB subscription listings. Availability does not establish entitlement, playable local links or exact episode coverage. Daily discovery stages both media types in catalogue.db and rejects incomplete or oversized scans. A missing result alone leaves status unknown. New releases use the past 30 days of original release dates. Recently Added tracks local observations after baseline. Recommendations depend on cached discovery results. Unsupported Originals, upcoming UK releases and new episodes stay hidden.

For optional weekly rankings, obtain the [official Netflix country TSV](https://www.netflix.com/tudum/top10/data/all-weeks-countries.tsv) and select **Import Netflix country TSV** with an Android document picker. Only the latest complete UK week is accepted. The supplied file must be genuine. Unmatched and ambiguous titles are omitted without renumbering. Two seasons may rank separately. No automatic Netflix requests or chart redistribution. Opening Netflix uses installed-app preferences, saved links or a title search, with confirmation before app home. External viewing does not update local progress.

### Streaming Service Hubs · 0.24.27

HBO Max, Disney+, Apple TV and Paramount+ are opt-in under **Settings → Streaming Service Hubs**. Enable each service separately to show it in navigation and schedule its weekly idle refresh. Visibility, order and category preferences use the encrypted UI scope. My Library combines available watchlist and unfinished titles from existing records.

The device checks TMDB’s GB movie and TV provider directories against direct-service names and candidate IDs before scanning GB flatrate offers. Candidates are Netflix 8/1796, HBO Max 1899/384, Disney+ 337, Apple TV subscription 350 and Paramount+ 531/2303/2304. Directory listings vary. Missing or inconsistent evidence retains the previous snapshot. Store rentals, purchases and separate Amazon Channels do not count. New services have no supported official UK ranking feed. The Netflix import remains Netflix-only.

Branded collections are small editorial selections by TMDB media type and ID intersected with confirmed membership. Family favourites uses the Family genre. Coverage is incomplete. No Original status is inferred from provider membership. Upcoming releases and individual episodes require further UK-specific evidence. Cached links and installed apps vary by device.
