# Unified Listening History & Google Takeout Import

Mist unifies **Listening Stats** and **Rediscover** on top of the existing `listening_history` table (no schema migration required) across permitted, account-scoped sources:

| Source | Duration | Combined Stats & Rediscover | Notes |
| --- | --- | --- | --- |
| **Mist local plays** | Measured | Yes | Recorded on-device |
| **Last.fm / ListenBrainz / Libre.fm** | When provided | Yes | Account- & server-scoped; existing authorized imports |
| **YouTube Music (Google Takeout)** | Unavailable (`0`) | Yes | Local-only `.json` or `.zip` import; never uses cookies or undocumented APIs |
| **Spotify Web API** | N/A | **No (excluded)** | Policy restricts derived analytics/profiling from Spotify Platform data |

## How to export YouTube Music history via Google Takeout

Google's Data Portability API currently excludes India, so local **Google Takeout** is the practical option for YouTube Music history:

1. Open [Google Takeout](https://takeout.google.com/).
2. Select **Deselect all**, then check **YouTube and YouTube Music**.
3. Click **All YouTube data included** → select **history** only, and choose **JSON** format.
4. Download the `.zip` archive (or extract `YouTube and YouTube Music/history/watch-history.json`).
5. In Mist, open **Stats → YouTube Music history (Takeout) → Import**, pick the `.zip` or `.json` file, review the preview counts and date range, and confirm.

## Privacy, accuracy & limits

- **Streaming & bounded:** Parses JSON arrays object-by-object off the main thread (`64 MB` / `100,000` record cap). Rejects Zip-Slip path traversal (`..`, leading `/`, `\`).
- **Music only:** Keeps entries with `header == "YouTube Music"` or `titleUrl` under `https://music.youtube.com/`; skips plain YouTube videos, searches, deleted videos, and Google Ads.
- **No private data retained:** URLs, IP addresses, product arrays, and unrelated activity are discarded before saving. Only track title, artist, and timestamp are stored locally.
- **No fabricated listening time:** Both `ListeningHistoryDao.getListeningTimeMs()` and **Listening Stats** report **measured** duration only (`durationMs > 0`), never substituting a `210 s` estimate for imported plays lacking duration. Plays without duration are counted separately.
- **Idempotent overlap dedup:** `insertNewListens()` runs in timestamp-sorted `2,000`-row batches with `sourceAccount`-aware duplicate checks and one-to-one cross-source matching inside the 180 s window. Re-importing or importing overlapping slices leaves counts unchanged.
- **Per-source removal & cache invalidation:** Tap **Remove imported YouTube Music history** in Stats to delete only `youtube_takeout` rows for the active account without touching local plays; Rediscover refreshes automatically on any history count change.
