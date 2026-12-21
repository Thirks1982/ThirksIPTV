# Codex development instructions

## Default development workflow

- Inspect the files relevant to the request. Consult DECISIONS.md and other project docs when the change touches their scope. Implement only the requested changes and preserve documented decisions and compatibility.
- Run `bash scripts/environment.sh` when local tools need provisioning. Use `bash scripts/check.sh` for essential app compilation when CI will not already compile the same revision. Skip extended testing unless explicitly requested or essential for the change. The owner performs functional device testing.
- Deliver approved app changes as signed in-place updates unless the owner requests local verification only. For an approved app release, update the version and use the existing **Build ThirksIPTV APK** workflow on main. The push already starts the signed release build. Use manual dispatch only when a new run is needed. Keep documentation-only changes out of builds.
- Use the Actions summary or `bash scripts/report.sh STATUS` to report the version, build number, changed files, build status, and APK URL when available. State any testing gaps and stop after successful publication.

## Project constraints

- Security: never commit/log provider credentials, tokens, API keys, signing secrets, private keys, authenticated URLs or raw IPs. Redact diagnostics. Respect provider permissions, single-connection allowance, Android VPN consent/lockdown; no silent VPN bypass. Release old stream before retries/transfer. Do not disconnect another app's VPN.
- ExoPlayer/HLS live default, original VOD format, Android Native alternative, no VLC. Preserve SurfaceView preference and optional TextureView. No artificial saturation changes. Verify actual quality rather than infer from labels.
- UI: Dark glass, high contrast focus, TV remote and touch accessibility, TV shows and Add ons terminology; Favourites within Live TV. Keep external app launch distinct from verified progress.
- Cloud: authenticated encryption, Keystore, PKCE, explicit pairing, selective restore/rollback, local diagnostics, no secrets in pairing codes. See decision register for scope and retention.
- Do not implement deferred items without approval. Ask only for material unresolved choices; report assumptions. No application work is authorised by the documentation-only handover itself.

## Approved visual design supplement

Read [DESIGN.md](DESIGN.md) before UI or related feature work. It records the subsequent owner-approved design and interaction requirements. Existing decision defaults and phase order remain authoritative; conceptual artwork is not implementation evidence.

## Context budget and historical records

- Start with the task, current source and relevant sections of BACKLOG.md. Read DECISIONS.md and DESIGN.md only for applicable requirements; SPORTS_DATA.md only for relevant sports provider work.
- Do not routinely read docs/archive/, old release notes, historical HANDOVER.md or historical ROADMAP.md sections. Open specific historical sections only for a concrete regression, migration, compatibility or decision question. Prefer targeted search/ranges over whole-file reads.
- Keep BACKLOG.md concise and current; archive superseded release notes without discarding unresolved acceptance or approved decisions. Do not assume archived unchecked items are missing or passed. No APK build for documentation-only maintenance.
