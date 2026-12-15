# Codex development instructions

- Read DECISIONS.md, ROADMAP.md, BACKLOG.md, TEST_PLAN.md and HANDOVER.md before editing. Latest owner-approved decisions override historical backlog conflicts; preserve historical evidence. Do not treat approval as shipped or tested.
- Work in approved phase order, audit existing code and dependencies first; report any necessary earlier dependency. Small focused releases, no unnecessary rewrites or separate preview APKs. Preserve settings, accounts, favourites, history and compatibility (API 23, Fire TV/Android TV/mobile).
- For actual app releases increment version, validate, use existing GitHub Actions signing/publication; publishing authorised by historical workflow, but obtain owner testing feedback before next major phase. Documentation-only commits must not trigger builds; no workflow dispatch for docs.
- Give build number, changelog, APK/release link when available, and update-specific pass/fail/not-tested checklist. Never claim tests not run. Record release, evidence, gaps and regressions in backlog. Stop and report blockers.
- Security: never commit/log provider credentials, tokens, API keys, signing secrets, private keys, authenticated URLs or raw IPs. Redact diagnostics. Respect provider permissions, single-connection allowance, Android VPN consent/lockdown; no silent VPN bypass. Release old stream before retries/transfer. Do not disconnect another app's VPN.
- ExoPlayer/HLS live default, original VOD format, Android Native alternative, no VLC. Preserve SurfaceView preference and optional TextureView. No artificial saturation changes. Verify actual quality rather than infer from labels.
- UI: Dark glass, high contrast focus, TV remote and touch accessibility, TV shows and Add ons terminology; Favourites within Live TV. Keep external app launch distinct from verified progress.
- Cloud: authenticated encryption, Keystore, PKCE, explicit pairing, selective restore/rollback, local diagnostics, no secrets in pairing codes. See decision register for scope and retention.
- Do not implement deferred items without approval. Ask only for material unresolved choices; report assumptions. No application work is authorised by the documentation-only handover itself.

## Approved visual design supplement

Read [DESIGN.md](DESIGN.md) before UI or related feature work. It records the subsequent owner-approved design and interaction requirements. Existing decision defaults and phase order remain authoritative; conceptual artwork is not implementation evidence.
