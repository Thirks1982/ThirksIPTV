# ThirksIPTV — Development backlog

**Current release** 0.21.37 · [Thirks1982/ThirksIPTV](https://github.com/Thirks1982/ThirksIPTV) · Fire TV, Android TV and Android mobile

**Immediate priority** — Review 0.21.36 feedback and resolve regressions first. Then proceed with Cinematic Home refinements, followed by Match Day Companion.

Review the existing implementation before starting each item. Some features are partially implemented. Unchecked items still need verification or development. Update this file as work ships, recording the release and any remaining gaps.

## 0.21.37 — Movie quality inspection

- [x] Add manual MKV/MP4 family checks, optional checks on opening details, and optional limited scanning while browsing Movies. Reuse playback metadata and preserve provider labels on failure.
- [ ] Verify on Fire TV and mobile with real provider streams, including a server without range support.

## Cinematic Home refinements (next after 0.21.37)

- [ ] Use full-screen, borderless cinematic backgrounds with artwork distinct from posters and thumbnails.
- [ ] Speed up artwork loading with caching and preloading.
- [ ] Smooth background transitions during navigation.
- [ ] Prioritise official transparent movie and series title logos.
- [ ] Retain the trending carousel with poster rows underneath.
- [ ] Improve Home customisation, section ordering and visibility.
- [ ] Hide watched movies from discovery recommendations.
- [ ] Add long-press actions to remove items from Continue Watching and mark titles watched.
- [ ] Automatically mark content watched when less than 10 minutes remain.
- [ ] Keep watched titles accessible through Recently Watched.
- [ ] Expand the sports banner only when a fixture is selected.
- [ ] Restore navigation position and focus after playback or details.

## 0.21.38 — Match Day Companion ⚽

- [ ] Show live score updates while watching other content.
- [ ] Add a per-fixture **Notify me** option with individually configurable alerts for confirmed line-ups, kick-off, goals and scorers, red cards, half-time and full-time.
- [ ] Add spoiler-free mode.
- [ ] Provide small, dismissible score overlays.
- [ ] Build interactive pitch formations from player grid coordinates.
- [ ] Show player photographs, ratings and substitutions.
- [ ] Compare match statistics graphically, including expected goals.
- [ ] Add a match incident timeline.
- [ ] Allow quick switching between available IPTV channels showing the match.
- [ ] Provide identical match details from Home and Sports Centre.
- [ ] Support favourite teams and competition filters.

### Football data integration

API-Football worked with a free account and the VPN enabled. The following endpoints were confirmed working in user testing.

```text
/fixtures?live=all
/fixtures?id=1548580
/fixtures/events?fixture=1548580
/fixtures/lineups?fixture=1548580
/fixtures/statistics?fixture=1548580
/fixtures/players?fixture=1548580
```

- [ ] Prefer the combined fixture endpoint to conserve requests. Avoid the `next` parameter on free accounts.
- [ ] Cache responses and respect daily API allowances.
- [ ] Use the preferred provider consistently across Home and Sports Centre. ESPN frequently returns HTTP 403 with the VPN enabled.
- [ ] Investigate alternative UFC/MMA data sources. API-Sports MMA may require a separate subscription.
- [ ] Keep API keys user-configurable and exclude them from diagnostics.

## 0.21.39 — Entertainment discovery

- [ ] Personalise recommendations using viewing history, including **Because you watched…** rows.
- [ ] Support actor and director discovery with expanded biographies and filmographies.
- [ ] Show upcoming movie releases.
- [ ] Notify users about new episodes and returning series.
- [ ] Automatically advance Continue Watching to the next episode.
- [ ] Improve streaming service deep links on Fire TV.
- [ ] Offer multiple trailers, teasers, clips and behind-the-scenes videos.
- [ ] Keep trailer playback clear of permanent control overlays.
- [ ] Prioritise recommendations available in the user's library.
- [ ] Improve ratings and streaming availability presentation.

## Movie quality and playback enhancements

Build on 0.21.36. Release timing remains open.

- [ ] Add resolution badges to movie posters.
- [ ] Display video and audio codec information.
- [ ] Identify HDR10, HDR10+, Dolby Vision and Atmos sources where possible.
- [ ] Group duplicate movies under one title with a source selector. Prefer the highest-quality version.
- [x] Offer optional, throttled background quality scanning.
- [x] Persist detected playback metadata.
- [ ] Add filters for CAM, telesync, SD and 720p. Keep unknown quality visible unless explicitly excluded.
- [ ] Separate playback preferences for Live TV, Movies and Series.
- [ ] Remember successful playback configurations per title.
- [ ] Improve handling of expired stream URLs and HTTP errors.
- [ ] Improve startup and buffering diagnostics.

### Established playback findings and preferences

- Prefer ExoPlayer with SurfaceView. This combination appears to restore the preferred vibrant picture. Avoid artificial colour or saturation adjustments.
- Prefer HLS for Xtream Live TV. Keep the original provider stream format for Movies and Series.
- Android Native sometimes produces video without audio on Fire TV and can remain stuck buffering on Samsung devices.
- The same movie played successfully through ExoPlayer at 3840 × 1600 with HEVC, Dolby Digital Plus 5.1 and zero dropped frames.
- Preserve Android Native and TextureView as optional alternatives. Retain playback configuration controls in the mini player.

## 0.22.0 — Performance and polish

- [ ] Optimise Fire Stick memory use and speed up cold startup.
- [ ] Improve image and metadata caching and reduce unnecessary API requests.
- [ ] Optimise large IPTV catalogues.
- [ ] Make remote navigation smooth and consistent. Prevent focus loss and unexpected navigation jumps.
- [ ] Improve mini player layouts across all sections.
- [ ] Display the current time and estimated programme finish time.
- [ ] Improve startup crash recovery.
- [ ] Improve update checking and rollback recovery options.
- [ ] Organise diagnostics into clear sections.
- [ ] Remove unnecessary developer controls from Fire TV.
- [ ] Maintain responsive mobile layouts alongside TV layouts.

## Future ideas

- Multiple user profiles and personalised Home layouts per profile.
- Cross-device watch history synchronisation.
- Cloud backup and restore of preferences.
- Multiview for live sports.
- Picture-in-picture enhancements.
- Sports calendar and reminders.
- Automatic selection of the best working stream.
- Smart recommendations based on favourite genres, actors and teams.

## Design direction

Aim for a premium entertainment experience inspired by UHF, Netflix and Apple TV. Use cinematic artwork, clean typography, subtle glass effects, consistent spacing and animations, and clear remote focus indicators. Minimise clutter and reveal information when relevant. Prioritise reliability and responsiveness on Fire TV.

## Development and release workflow

- Work directly on the main application on `main`. Do not produce separate preview APKs.
- Increment the application version for each release.
- Validate changes before publishing. Use GitHub Actions for compilation, signing and publication.
- Publishing is authorised without repeated confirmation.
- Preserve existing user settings, playlists, favourites and viewing history.
- Never commit provider credentials, API keys or signing secrets.
- Keep changes focused and avoid unnecessary rewrites.
