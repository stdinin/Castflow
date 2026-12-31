# API contracts (observed, undocumented)

Host: https://amp-api.podcasts.apple.com. Public authorization is discovered from the official web client's public assets at runtime; do not hardcode a captured bearer. Account requests use the media-user-token header from CookieManager. Do not log header values or account response bodies. Prefer the app's official Apple login flow to manual token entry.

| Purpose | Observed path / behavior |
|---|---|
| Account storefront | GET /v1/me/storefront |
| Followed shows | GET /v1/me/library/podcasts |
| Saved episodes | GET /v1/me/library/podcast-episodes |
| New/latest episodes | GET /v1/me/library/new-episodes or /library/latest-episodes |
| Continue/recent | GET /v1/me/continue-playing/podcast-episodes or /recent/played/podcast-episodes |
| Follow/save | POST /v1/me/library/{podcasts or podcast-episodes}/{id} -> 202 |
| Unfollow/unsave | DELETE same singleton path -> 204 |
| Position read | GET /v1/me/playback/positions/podcast-episodes?ids={id} |
| Position write | PUT /v1/me/playback/positions/podcast-episodes/{id} -> 204 |
| Charts | GET /v1/catalog/{storefront}/charts |
| Search | GET /v1/catalog/{storefront}/search |
| Show episodes | GET /v1/catalog/{storefront}/podcasts/{id}?include=episodes |
| Episode/audio | GET /v1/catalog/{storefront}/podcast-episodes/{id} |
| Editorial/search categories | GET /v1/editorial/{storefront}/groupings, names podcasts / search-landing |

Pagination may expose multiple next links; preserve pending cursors. Write paths are singletons, not query-id collections. Position attributes include positionInMilliseconds, completed and recordedAtTimestamp. Respect account storefront and provider access restrictions. An attempted generic recommendations endpoint was unavailable; do not replace personalized recommendations with charts under a misleading label.

Editorial detail routes require web context. A grouping detail such as `/v1/editorial/{storefront}/groupings/{id}` returns 400 unless `platform=web` and a content language are supplied. Preserve the same context when normalizing cached category routes.

Podcast transcript entities require media permissions unavailable to the public web
bearer, so the app does not request Apple's protected transcript relationship.
Episode responses are extended with the public `feedUrl`; the app then resolves
Podcasting 2.0 `<podcast:transcript>` entries from that RSS feed. Supported timed
formats are WebVTT, SubRip, PodcastIndex JSON and TTML. Plain text or unsynchronized
documents are not presented as timed subtitles.

Tests do not prove future endpoint availability. Revalidate changes with an authorized account without checking responses or tokens into git.

## GitHub Releases update contract

`GET https://api.github.com/repos/stdinin/Castflow/releases/latest` is independent of the Apple Podcasts API. Requests use `Accept: application/vnd.github+json` and an identifying `User-Agent`. `tag_name` is normalized from a leading `v` and compared with `BuildConfig.VERSION_NAME` using SemVer precedence. `body` is displayed as release notes. Entries in `assets` whose names end in `.apk` provide the streaming download URL and size; when multiple APK assets exist, the client prefers a non-debug release APK asset. `html_url` is the browser fallback, defaulting to the latest Release page.

The APK is downloaded directly from GitHub into `cacheDir/updates/castflow-update.apk`, including GitHub's HTTPS asset redirects. Manual checks bypass the optional 48-hour startup cooldown. Before installation the client validates the APK size, package name, higher version code, version name and signing certificate, then exposes it through the non-exported FileProvider. Release signing must remain compatible with the installed application even though the package ID is unchanged.
