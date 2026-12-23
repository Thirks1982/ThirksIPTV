# Phase 3A owner test · 0.23.66

Settings → Release discovery controls movies and TV independently. Both start enabled. The default recent window includes today and the previous 13 UK calendar days. Coming Soon covers the next 30 days. Automatic checks run on the first eligible foreground session, then on Mondays and Fridays from 06:00 UK time. Daily and weekly use the last success. Manual keeps cached cards and stops scheduled calls. Refresh either feed or both when idle. Choose preferred services here or in Where to Watch.

Customise Home controls order, visibility and size for New Movies, New TV Shows, Returning TV Shows, Coming Soon and New Episodes. Empty rows disappear. A title can have separate events such as a recent premiere and a future episode. Local badges describe a matching catalogue **title**. They do not guarantee an episode, playable link or entitlement. Open details for sources and watchlist actions.

## Not interested · 0.23.67

Hold OK on the remote or long-press a movie or show in any of the five release rows. Choose **Not interested**. For TV, this hides the whole show across release rows, including future episodes and seasons. Regular OK still opens details. Search, catalogue browsing, watchlist, history, Continue Watching and other Home rows are unaffected.

Under **Settings → Release discovery**, choose **Manage hidden titles** to restore one title or all of them. Turn off **Respect Not interested** to see all titles temporarily. Choosing Not interested again re-enables filtering. Hidden titles use source and external identifiers, so an unrelated remake with the same name stays visible.

Hiding works offline, survives refreshes and leaves the cached data intact. The list follows the existing release preferences when release sharing and Dropbox Streaming services sync are enabled. Upgrade devices before editing these preferences, as 0.23.66 can discard the new list when saving settings. Concurrent settings edits use the existing Dropbox conflict rules.

## Evidence and limits

- [TVmaze](https://www.tvmaze.com/) supplies worldwide air dates under [CC BY-SA](https://creativecommons.org/licenses/by-sa/4.0/). TVmaze-derived schedule summaries are grouped, filtered and shared under the same licence. Daily web schedules cover recent releases and tomorrow. The streamed full schedule covers future listings and is reused for up to 24 hours. Initial history is limited to web listings. Regular episode one starts a series or season. Year-numbered seasons need the premiere year to classify a debut. Same-day drops share a card. TV dates can move and follow the source air date.
- TMDB uses the existing API key. Movies require an explicit GB digital date (type 4). The most popular page for each window is sampled. Theatrical-only listings are excluded. JustWatch via TMDB supplies separate UK subscription, free, rental and purchase evidence. A UK listing for a show cannot confirm that season or episode. Missing evidence is unknown. This product uses the TMDB API but is not endorsed or certified by TMDB.
- TV works without a TMDB key. Up to 32 titles per TV event category and time window are retained. Up to 40 uncached shows get TMDB lookups per pass. Home shows up to 30 cards per row. Preferred and tracked titles rank first. Coverage depends on schedule data, visible catalogue pages and reliable IDs or an unambiguous dated title. No paid AI or provider-stream probes run for discovery.
- Reads are local before network work. Playback suspends discovery. Failed refreshes retain the last successful batch for up to 14 days, subject to the selected windows. Schedules are best effort while open. A running HTTP operation may finish before cancellation takes effect.

## Owner checks

1. Upgrade every syncing device before sharing new settings. Check Settings → API settings for the existing TMDB key. Run both refreshes. Check timestamps, offer types and logos against a known UK movie and a TV season. Compare an unavailable title with IPTV, Add ons and combined matches.
2. Reorder, hide and resize rows. Open a card, change watchlist membership, go Back and check focus. Confirm tracked episodes rank higher. Test touch and D-pad. Start playback during refresh, switch streams, verify normal VPN routing and single-connection behaviour.
3. Warm the cache, disconnect, relaunch and refresh. Verify retained cards and unchanged last success. Repeat the startup measurements and pending sync acceptance in BACKLOG.md.
4. After upgrading all devices, select **Include releases in Dropbox Streaming services** on one device. With Streaming services sync enabled, allow one device to finish syncing before opening the next. Check original refresh times, no repeat fetch for fresh feeds, local catalogue differences and independent Appearance and Home controls. Test disabled categories and concurrent offline edits.
