# ThirksIPTV 0.1.0 — development preview
Android phone/tablet and Fire TV (API 23+). Untested source preview, not a compiled APK.

## Build from a phone
Create a private GitHub repository, upload the extracted project including .github/workflows/android.yml, then open Actions > Build ThirksIPTV APK > Run workflow. Download the ThirksIPTV-debug artifact, unzip and install app-debug.apk on your device. Alternatively use Gradle 8.7, JDK 17 and Android SDK 34 locally: gradle :app:assembleDebug.
Debug signing is for testing only; cloud runners may generate different signing keys, requiring uninstall before updating. Uninstall removes local settings.

## Features
Settings supports M3U import, Xtream sync and profile selection. Sports Centre filters sports channel names/groups; no live score or fixture API yet. Stremio Add-ons accepts HTTPS manifest URLs and supports basic catalog, metadata episode and direct HTTP(S) stream resources. Torrent, external URL, custom headers, subtitles and advanced add-on resources are not supported. Recordings is a placeholder. Favourites are stored by channel name. TV guide and catch-up depend on provider data and timezone. Remote editor removed from this build because it exposes credentials without authentication. Credentials remain in app-private storage without additional encryption; HTTP sources are permitted for legacy IPTV compatibility. Use authorised sources only.

## Validation
No Android SDK or Gradle available in the authoring environment; compilation and device testing are pending. Fire TV remote focus and playback lifecycle require device validation.
