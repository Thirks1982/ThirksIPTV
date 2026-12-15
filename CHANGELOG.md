# ThirksIPTV

## 0.21.43 · Dropbox milestone 1

- Settings → Dropbox Sync & Backup adds manual encrypted backups and validated, category-by-category restore. Use the same passphrase on both devices. Store it separately.
- Connect through Dropbox in a browser or scan the authorisation QR on a trusted phone and enter Dropbox's one-time code on the TV.
- To move WireGuard profiles, opt in on both backup and restore. Disable source auto-connect and disconnect it before handover. Choose the new profile manually on the destination. Simultaneous use requires separate identities.
- Automatic cleanup reserves the newest authenticated backup, checks revisions and pauses on unsafe cleanup. Disconnect retains local settings and remote backups.
- Reopen after restoring settings. Refresh the catalogue after changing providers. No automatic sync or cloning.

[Signed build 338-2](https://github.com/Thirks1982/ThirksIPTV/releases/tag/build-338-2) · 0.21.43 · Android versionCode 438002 · c157169. [CI](https://github.com/Thirks1982/ThirksIPTV/actions/runs/49514575877) compiled, verified signing and published after a Maven 429 on attempt 1. Focused JVM tests passed 10/10. Device and live Dropbox checks pending.
