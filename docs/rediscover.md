# Rediscover

Rediscover surfaces songs from your own listening history and favourites that you have not played recently — entirely on-device, with no server, paid API, LLM, or new music provider.

## How tracks qualify

- Either **liked** or played at least **3 qualified times** (same-second duplicates collapse into one play).
- Last actual listen was at least **30, 60, 90, 180 (6 months), or 365 (1 year) days ago** (default: **30 days**).
- Excludes the currently playing track, recent replays, permanent exclusions (`recommendation_exclusions`), active 30-day snoozes, podcasts, and tracks confirmed unavailable during lookup.
- Liked tracks with zero historical listens appear in a separate **Unplayed favourites** group, never as remembered listens.
- Insufficient history shows a helpful empty state instead of random discovery tracks.

## Ranking & reasons

`RediscoverRanker` (`app/src/main/java/com/lastwave/app/data/rediscover/RediscoverRanker.kt`) uses a deterministic, explainable weighted score:

- **40% engagement:** log-scaled qualified play count (`ln(1 + plays) / ln(1 + 50)`).
- **25% liked status.**
- **25% time since last listen**, capped at 365 days.
- **10% consistency** across distinct listening days (`ln(1 + distinctDays) / ln(1 + 10)`).

A small deterministic daily tie-breaker (`±0.02` from SHA-256 of day, account fingerprint, and track key) keeps the Home shelf stable for 24 hours and rotates daily or on explicit refresh.

- **Diversity:** at most 2 tracks per primary artist on the 10–20 track Home shelf, preferring distinct albums on the first pass.
- **Version safety:** keeps distinct `videoId`s and preserves recording qualifiers like `(Live)`, `(Acoustic)`, `(Remix)`, and `(Demo)` — never silently swapping a live recording for a studio track.
- **Truthful reasons:** one label per track (`"A favourite from October"`, `"Played 18 times"`, or `"Last played 82 days ago"`).

## Privacy & account isolation

- Reuses existing `listening_history`, `song_play_stats`, `recommendation_exclusions`, and `downloaded_tracks` tables — no redundant database or Room migration.
- Remote scrobble rows (`lastfm`, `listenbrainz`, `librefm`) and local Google Takeout YouTube Music imports (`youtube_takeout`, scoped to the active YouTube account or `default` when unlinked) are queried **only** when their `sourceAccount` matches the currently signed-in account (and bare usernames match only on the default server). Ambiguous remote rows with blank accounts and foreign-account rows are excluded. See [Unified Listening History & Google Takeout Import](listening-history-import.md).
- Local plays (`source = 'local'` and `song_play_stats`) can be turned off with **Include local device plays**.
- Feedback (`Hide song`, `Snooze 30 days`, `Not interested`) is stored strictly on-device (`recommendation_exclusions` + bounded local DataStore map in `RediscoverPreferences`). Zero telemetry leaves the device.
- Cache snapshots are keyed by account fingerprint, recency window, and day; account changes, history clears, new replays, and exclusions invalidate or filter immediately.

## Home shelf & offline behaviour

- Added as a reorderable Home section (`"rediscover"`) in **Home Sections** without replacing Quick Picks or Radio. *(Note: `origin/dev` does not yet contain `main`'s Speed Dial, Travel Mode, or Speaker Mode branches.)*
- `Play all`, `Shuffle`, `Add to queue`, and individual tap reuse existing `MusicPlayer` entry points without interrupting the active queue unless playback is started.
- **See all** (`Screen.Rediscover`) adds recency chips (`30d` / `60d` / `90d` / `6m` / `1y`), sorting (`Best match` / `Oldest` / `Most played`), `On this day` (shown only with ≥ 2 prior-year matches), `Forgotten favourites`, `Old regulars`, and `Unplayed favourites`.
- Metadata lookups for tracks lacking a stored `videoId` run only on user tap via existing `InnerTubeMusicApi.searchSongs` with version-compatibility validation. Offline mode displays cached picks and clearly marks downloaded vs. **Internet required** tracks.

## Performance

- Candidate queries aggregate and bound rows directly inside SQLite (`LIMIT 400` history, `LIMIT 400` local stats, `LIMIT 40` On this day) using existing `listenedAtMillis` and `trackKey` indices.
- Work runs on `Dispatchers.IO`; stale refresh/lookup jobs are cancelled on refresh or account change. Cached snapshots render independently so Home startup is never blocked.
