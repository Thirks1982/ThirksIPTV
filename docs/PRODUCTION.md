# Production APK and trace recovery

## Release contract

From 0.24.18 the existing main workflow builds `:app:assembleRelease` with AGP 8.5.2, the Android optimised default rules, R8 shrinking, optimisation, obfuscation and resource shrinking. Local development still uses debug. No keystore is configured in Gradle. Only the signing step receives the existing Actions secrets. The shortcut app is independent.

The reference is [0.24.17, code 571001](https://github.com/Thirks1982/ThirksIPTV/releases/tag/build-471-1). The published APK is 40,514,255 bytes. Its GitHub asset digest is `df44bff623de5f7e91d14166e5eda948e92d486839a393ebb7ba2149df077d11` (SHA-256). The certificate fingerprint verified with apksigner is `c47b0de69c12f6b50af06b06fd95c94a21f7ffc701a7aba8c6c01788469dc595` (SHA-256).

Before upload, `scripts/verify-release.sh` checks the signed APK against that certificate, the package `com.thirks.iptv`, the workflow run and attempt code, the debug flag, packaged resources and ARM VPN libraries. A mismatch stops the job. Investigate the signing inputs and retain the installed app and its data. Never uninstall to bypass verification.

Keep the tag `build-RUN-ATTEMPT`, title `ThirksIPTV vVERSION (code CODE)` and single public asset `ThirksIPTV.apk`. The updater checks asset identity, size, published digest when available, package, higher code, version and installed signer before handing off to Android.

## What must survive shrinking

- Gson 2.10.1 reads unannotated fields in existing SQLite payloads, preferences, files, encrypted archives, sync records and the AI ledger. Update the explicit root inventory in ReleasePersistenceTest and targeted keep rules when adding a schema. Preserve generic signatures, enum strings and existing no-argument constructors.
- The merged manifest and AAPT supply entry points for the activity, FileProvider, scheduled jobs, VPN service and XML PlayerView. WireGuard uses named native methods. Media3, OkHttp and Coil use their packaged rules where provided. ZXing and the trailer WebView use direct APIs. There is no custom JavaScript bridge or resource lookup by computed name in the app.
- Preserve ThirksPerf and owner diagnostics. Check the minified DEX, packaged resources, trace recovery and the [device regression plan](../TEST_PLAN.md). Compare the two signed APKs on the same device with the [individual ADB checks](FIRE_TV_HOME.md). R8 alone establishes no runtime improvement.

## Private mapping recovery

The public repository's Actions artifacts can be downloaded by others. The workflow encrypts the mapping with AES-256-GCM and a per-file HKDF-SHA256 key derived from the exact bytes of the existing keystore. The workflow uploads only `mapping.enc` in `R8-VERSION-CODE-SHA` for 90 days. Keep the original binary keystore backup. Re-exporting the same certificate or changing the container can produce different bytes. Save the encrypted artifact privately before expiry if longer support is needed.

Use the version and build code from the crash report to choose the matching artifact. Extract it in a restricted directory on a trusted machine. With Node.js and Android SDK command-line tools installed, run these commands individually.

```sh
node scripts/mapping.mjs open /secure/original.jks mapping.enc mapping.txt
```

```sh
"$ANDROID_HOME/cmdline-tools/latest/bin/retrace" mapping.txt android-stack.txt
```

For the app's compact `class.method:line` entries, convert each entry to the standard `at class.method(SourceFile:line)` format before Retrace. Keep the mapping, decoded trace and keystore private. Redact any sensitive content from diagnostics before sharing them.
