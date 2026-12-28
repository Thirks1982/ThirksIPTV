# Codex development instructions

## Development and delivery workflow

- Owner authorises requested changes directly to main unless explicitly stated otherwise. Do not create feature branches or PRs or seek redundant merge approval. Preserve unrelated work; never force push.
- Implement the full requested functionality without scope creep or arbitrary extra approval stages. Inspect relevant source and applicable decisions only.
- Establish bug root cause before editing. Verify the affected end-to-end workflow, including callbacks, persistence, state updates and displayed results; compilation alone is not functional verification. Add focused regression tests. Distinguish automated evidence from physical-device acceptance.
- Reuse existing infrastructure and cached dependencies. Provision with `bash scripts/environment.sh` only when needed. Run necessary local checks using `bash scripts/check.sh` once after completing the change; repeat only for a specific failure or necessary validation. Prefer cached or mocked API data; avoid unnecessary paid requests.
- If repeated attempts fail, stop and report the specific blocker rather than continuing speculative fixes. Report unavailable checks explicitly.
- Update only relevant documentation. Do not mark owner acceptance without confirmation.
- For app submissions increment the version once, commit and push tested changes directly to main. GitHub Actions handles signed in-place APK publication. Do not assemble local APKs unnecessarily, dispatch duplicate builds or build for documentation-only changes.
- Confirm successful push, version, commit SHA, local test results, remaining verification gaps and Actions link. Stop immediately after submission; the owner monitors CI and tests the APK. Do not poll CI or wait for publication.

## Project constraints

- Security: never commit/log provider credentials, tokens, API keys, signing secrets, private keys, authenticated URLs or raw IPs. Redact diagnostics. Respect provider permissions, single-connection allowance, Android VPN consent/lockdown; no silent VPN bypass. Release old stream before retries/transfer. Do not disconnect another app's VPN.
- ExoPlayer/HLS live default, original VOD format, Android Native alternative, no VLC. Preserve SurfaceView preference and optional TextureView. No artificial saturation changes. Verify actual quality rather than infer from labels.
- UI: Dark glass, high contrast focus, TV remote and touch accessibility, TV shows and Add ons terminology; Favourites within Live TV. Keep external app launch distinct from verified progress.
- Cloud: authenticated encryption, Keystore, PKCE, explicit pairing, selective restore/rollback, local diagnostics, no secrets in pairing codes. See decision register for scope and retention.
- Do not implement deferred items without approval. Ask only for material unresolved choices; report assumptions. No application work is authorised by the documentation-only handover itself.

## Approved visual design supplement

Read applicable sections of [DESIGN.md](DESIGN.md) before UI or related feature work. It records the subsequent owner-approved design and interaction requirements. Existing decision defaults and phase order remain authoritative; conceptual artwork is not implementation evidence.

## Context budget and historical records

- Start with the task, current source and relevant sections of BACKLOG.md. Read DECISIONS.md and DESIGN.md only for applicable requirements; SPORTS_DATA.md only for relevant sports provider work.
- Do not routinely read docs/archive/, old release notes, historical HANDOVER.md or historical ROADMAP.md sections. Open specific historical sections only for a concrete regression, migration, compatibility or decision question. Prefer targeted search/ranges over whole-file reads.
- Keep BACKLOG.md concise and current; archive superseded release notes without discarding unresolved acceptance or approved decisions. Do not assume archived unchecked items are missing or passed. No APK build for documentation-only maintenance.
