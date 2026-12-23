# Gemini AI enrichment — research handover (23 December 2026)

Owner-approved direction: optional shared AI, existing providers first; prioritise UFC/boxing artwork. Technical feasibility tested, not production acceptance. Keep 4K/Settings first. No keys or raw response signatures in repository.

## API and economics
REST POST https://generativelanguage.googleapis.com/v1beta/interactions, x-goog-api-key header, JSON, store:false. Tested gemini-helium with google_search and thinking_level low/medium; gemini-3.5-flash-lite minimal without tools. Free grounding attempts returned quota errors; paid grounding succeeded. Free non-grounded matching succeeded. Verify current model availability, pricing, grounding allowance, attribution/search suggestions, retention and image rights before implementation. Owner reported £5 prepaid, auto reload off, actual research spend £0.17 and remaining balance £4.83. Tier ceiling is not an app budget.
Illustrative estimates use Helium $1.50/$7.50 per million input/output (including thoughts), Lite $0.30/$2.50, GBP/USD conversion 0.79 GBP per USD, included grounding allowance, no tax. Not actual invoices.

## Test ledger (reported API usage and owner feedback)
| Test | Input | Output | Thoughts | Searches | Estimated pence |
|---|---:|---:|---:|---:|---:|
| Four football broadcaster fixtures low | 370 | 840 | 1416 | 8 | 1.38 |
| Same medium | 370 | 1720 | 3915 | 22 | 3.38 |
| UK digital movies low | 335 | 384 | 0 | 8 | 0.27 |
| Same medium | 335 | 1616 | 2148 | 30 | 2.27 |
| UK new/returning TV | 352 | 869 | 808 | 12 | 1.04 |
| Combined recent movie/TV | 378 | 702 | 0 | 7 | 0.46 |
| Combined upcoming 30 days | 388 | 2229 | 0 | 7 | 1.37 |
| Lite catalogue identity | 119 | 126 | 0 | 0 | 0.028 |
| Lite natural language search 1 | 177 | 109 | 0 | 0 | 0.026 |
| Lite natural language search 2 | 174 | 152 | 0 | 0 | 0.034 |
| Lite recommendations | 258 | 163 | 0 | 0 | 0.038 |
| Lite playback advice | 137 | 547 | 0 | 0 | 0.111 |
| Combined combat artwork | 415 | 2692 | 0 | 10 | 1.64 |

Earlier artwork tests returned guessed/unverified URLs or source pages only. Oxford United test: owner confirmed three usable images and unsuitable player portrait (cropped limb); URL validity alone insufficient. Combined Helium Low test: UFC Rodriguez/Garcia (16 Jan 2027) and boxing Cacace/Ball (19 Dec 2026), event identities supplied as test inputs, not independently verified. Eight returned URLs: UFC banner, Wikipedia poster, Getty Rodriguez, UFC Garcia, PXL8 boxing banner, BoxingScene poster, Queensberry Cacace and Ball. Owner confirmed all eight load and look good; banner looked odd in portrait preview, landscape presentation remains unverified. No confirmed reuse permission for any; five unknown dimensions, Wikipedia poster 250px wide. Getty not a default free source. Technical retrieval pass only, not rights or 4K acceptance. No further paid discovery tests needed now.

## Implementation direction
AI.1 shared optional engine off by default; encrypted key using existing Keystore/storage, masked settings, test connection, usage display. Owner-approved economy target £0.50/month, warning £0.40, pause automatic paid requests at estimated £0.50, explicit manual override with confirmation. Concurrency one, batch 4–8 where suitable; additional request/query caps configurable. Reserve estimated cost before calls, reconcile actual usage, bounded retries/backoff, no automatic key rotation, no background enrichment during playback, deduplicate in-flight requests, cache negative results. Cloud alerts not hard limits. Verify terms before caching grounded content (provisional maximum 30 days where permitted); preserve citations and required search suggestions. Never send provider credentials, stream URLs, VPN data, raw logs or private history without appropriate consent. No API key in URL or logs. Suggested shared client/store/prompts/enrichment modules; audit current architecture first.

AI.2 combat artwork: permitted cache > existing sports providers > permitted direct promoter/profile sources > Helium Low source discovery > local composed banner with permitted portraits > styled placeholder. Wikimedia API optional for football later. Forward scan upcoming UFC/boxing events 30 days ahead; batch only missing assets, retry missing at most daily, manual Find better artwork/Refresh artwork within budget. No scroll/focus triggers. Require actual image retrieval, MIME/decode/dimensions, correct event/fighter, face/upper body, provenance and reuse permission; reject unknown rights for reuse. Never invent URLs or portraits. Prefer extracting actual image metadata from permitted source pages over guessed URLs. Preserve original aspect ratio, landscape 16:9 proportional crop with safe faces/text, portrait poster 2:3 fit, cutouts fit; no stretching or fake 4K. Verify landscape on TV and responsive mobile. Optional Lite visual validation not yet tested.

AI.3 sports: ESPN/live APIs remain authoritative for live scores; TSDB and existing providers first for event-specific broadcasters. Helium Low fallback batch fixtures, UK then English international then others, exact channels/territory/language/linear vs streaming; no inferred blackout or generic rights as event confirmation. Medium manual enhanced only. Validate against sources; no automatic playback from AI claim.

AI.4 release discovery: combined UK movies and new/returning TV Monday/Friday default, configurable including manual-only, rolling 14 days; upcoming combined weekly 30 days (configurable 60). Optional separate Home rows, countdown, returning watched priority, watchlist, manual Movies/TV/Both refresh. Existing providers/TMDB first, merge/dedup within permitted cache, validate UK dates/service/season and TMDB identity; distinguish release from actual local availability. Exclude cinema-only, repeats, ongoing individual episodes and old catalogue additions. TMDB/local episode tracking separate. Low routine, Medium manual enhanced. Tests produced conflicting/missing candidates; no completeness or date accuracy guarantee.

AI.5–7 later: Lite minimal identity grouping (six variants correctly grouped), natural language to allowlisted JSON filters (first test omitted Drama and strict rating semantics; second explicit genres_all/exclude_genres and gt succeeded), local parameterised SQLite only, editable chips, no per-keystroke calls; verified quality not labels. Recommendations local shortlist then opt-in AI rank only supplied IDs, exclude watched/hidden, cache on changes, TMDB fallback; larger shortlist untested. Diagnostics explicit sanitized submission, advisory only; SurfaceView/TextureView test identified plausible hypotheses, not confirmed decoder cause; verify suggested APIs, never auto-change playback. No invented titles, SQL or results. 
Economy allocation target: artwork 15p, recent releases 5p, upcoming 6p, broadcasters 10p, search/matching/recommendations 5p, reserve 9p including rare manual diagnostics. Flexible allocations, not guaranteed costs. Reuse forward discoveries when dates arrive; existing providers first, batch unresolved broadcasters near events, only new/ambiguous catalogue entries and meaningful recommendation changes. Reduce cadence when budget requires. Separate Gemini CLI development evaluation remains open.

## Usage and balance settings
Owner approved estimated prepaid balance rather than live billing integration. No documented prepaid-balance endpoint established in research. Record manual starting balance, corrections and top-ups; subtract estimated token and grounding costs, clearly label estimates and external usage limitations. Show monthly spend, budget, feature breakdown, projected expenditure and estimated remaining lifespan; link to Google billing. Track actual returned usage and current pricing without extra AI calls. Sync deduplicated usage records via existing Dropbox mechanism; avoid double counting, disclose offline/concurrent-device limitations, conservatively reserve budget before requests. Suspend automatic enrichment on exhausted estimated balance or provider credit errors; preserve normal app operation. Diagnostics manual only, reserve funded. No automatic top-up.

## Acceptance
Validate schema and fenced JSON handling, source attribution, limits, consent, cancellation, offline/cache expiry, fallback, malformed responses and 429/401, no secrets, no playback regression. Owner device tests required. Production implementation follows approved 4K/Settings phase; no APK from this handover.
