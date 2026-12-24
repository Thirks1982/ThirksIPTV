# Phase 4 · YouTube integration in progress

The original YouTube work predates the networking release. This branch now builds on 0.23.68 and uses its shared OkHttp transport. The 0.23.68 release contains Phase 2 only. No Phase 4 APK has been published.

This is a partial integration. Keep automatic cross-provider associations off pending a current [YouTube API Developer Policies](https://developers.google.com/youtube/terms/developer-policies) review. The Cloud network returned 403 on the policy request. Verify the current rules for attribution, metadata display, retention, API client identification, privacy notices, aggregation and association with external records before distribution. Review the [YouTube terms](https://www.youtube.com/t/terms) and [Google privacy policy](https://policies.google.com/privacy).

## Configuration and privacy

Open Settings → API settings → YouTube. Save a YouTube Data API v3 key locally, enable, and test. Saving a replacement switches the provider off. The key uses Android Keystore with its own alias. Removal disables the provider and clears the local video cache. Revoke compromised keys at Google. Google receives key-authenticated API requests, IP address, channel and video identifiers. Thumbnail requests go to YouTube. Playback uses the YouTube iframe or the external YouTube app/site, which may store cookies or use a signed-in account. No OAuth, stream extraction, video files, unrestricted search, analytics collection or Gemini dependency.

Dropbox Streaming services preferences include user-entered channel IDs, selected publisher labels, categories, enablement per channel, removed suggestions, cadence, daily budget and spoiler option. Home layout follows existing UI sync. Upgrade peers before editing. The master switch, credentials, estimated usage, errors, refresh dates, returned metadata, thumbnails and responses stay outside the sync schema. Video and artwork caches are device-local. Clear the cache in Settings. Disable first to prevent repopulation. The app discards individual metadata records at 28 days. A daily Android job also removes expired records and orphaned thumbnails while retaining fresh records from other feeds. Android can defer jobs, particularly on force-stopped devices.

## Publisher verification register

**0 of 27 independently verified in this workspace.** No guessed IDs ship enabled. Publisher starting points are in YouTubeSettings.kt. Follow the publisher’s own link and confirm the official handle and canonical UC ID. Enter the publisher’s @handle in the suggestion. One channels.list call returns both the canonical ID and its uploads playlist. If you also enter an ID, the two must match. A successful lookup establishes consistency only. It cannot establish ownership of a user-supplied link. Custom channels also accept an explicit ID alone and check the uploads playlist. Record each official source URL, exact ID and check date here after independent verification.

| Group | Pending publishers |
| --- | --- |
| Football | Sky Sports Premier League, Sky Sports Football, TNT Sports, Premier League, EFL, Oxford United, Manchester United |
| Combat | UFC, UFC Europe, Queensberry, Matchroom Boxing, DAZN Boxing, Top Rank, PFL |
| Movies and TV | Netflix, Netflix UK & Ireland, Prime Video, Apple TV, Disney+, BBC, HBO, Paramount+, Focus Features, Universal Pictures, Warner Bros., Sony Pictures, Lionsgate |

## Behaviour and limitations

- As with release discovery, scheduling is best effort in an idle foreground session. Default intervals are 6 and 84 hours. Manual mode is available. API and artwork calls use MetadataRoutes with normal system routing and redirects disabled. Only API calls carry the local key, in a request header. Active playback suspends refresh. An in-flight connection can finish before cancellation.
- Up to 50 channels and the latest 50 playlist entries per channel. Public processed uploads only. The device locale country (GB fallback) is an estimate. YouTube enforces actual regional and account restrictions. Explicit Shorts markers are excluded. Short duration alone is insufficient. Missing metadata, unavailable uploads and ambiguous trailers can reduce coverage.
- Requests use partial fields and batches of up to 50 IDs. The local estimate counts routine list requests at one unit each. Search usage remains zero. Estimates cannot account for other devices or clients. Check Google Cloud quota separately. Warning at 80%, automatic pause at 95%, hard stop at the local limit. The daily limit resets at Pacific midnight, including daylight-saving changes. The next automatic refresh waits for the latest of the configured interval, a server retry delay and any quota pause.
- Customise Home controls all six rows. Rows use publisher category and title keywords. A preview label cannot confirm the event is still upcoming. The My Teams and detail controls require an explicit local text filter. Match and fight filters use a 21-day window either side of the event. Title filters use the open catalogue item, including TVmaze and TMDB release details, and exclude conflicting numbered seasons. These are possible matches only. No automatic identity association or write-back. Original TMDB videos remain available.
- Sports titles and thumbnails require reveal by default. Global Hide scores takes precedence. Descriptions are checked for Shorts markers and discarded. Artwork is bounded by the device budget and may be missing. Only the API definition field supplies HD/SD. Embedding requires explicit permission. Back from the iframe returns to the originating page. When the iframe reports a player error, the video actions offer Open on YouTube. External playback always requires an explicit selection. If a device fails to load the player script entirely, press Back and select the video again to open it externally.

## Acceptance still needed

1. Verify policies and publisher evidence. The Cloud environment returned HTTP 403 for the policy page and Oxford United site. Confirm each channel using independent first-party evidence. With a local restricted key, test connection and a single known channel. Compare IDs, timestamps, privacy, embed and territory restrictions. Verify billing estimates and key removal. Do not paste keys into logs.
2. On both Fire TVs and Android mobile check D-pad focus, touch, reveal, fullscreen, Back, failed embeds, external fallback and origin restoration. Start from an active IPTV preview and confirm release, VPN behaviour and single connection. Check ads, controls and branding.
3. Check six Home rows, ordering, hiding, sizes and artwork on low memory. Check TVmaze upcoming shows, season changes, TMDB trailers, favourite clubs and combat events. Check ambiguous titles and missing artwork. Verify no scroll/focus API requests or startup regression.
4. Confirm Dropbox preference round trip, local-only secrets/data, offline cache expiry and deletion, manual/automatic refresh, cancellation and quota reset on all devices.
