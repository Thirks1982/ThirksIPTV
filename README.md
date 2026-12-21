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
