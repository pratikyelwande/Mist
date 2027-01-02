# Mist Changelog

All notable Mist releases follow [Semantic Versioning](https://semver.org/) and the spirit of [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## 5.9.0 · 2026-12-31

Mist 5.9.0 introduces the minimalist animated Home redesign with on-device **Rediscover**, ships the full **Audio Studio** (Sound Profiles) tuning experience with **17 bundled AutoEQ quick profiles**, unifies Stats and Rediscover with **YouTube Music Takeout** history imports, and upgrades **Speaker Mode** with automatic Wi-Fi/hotspot/Nearby room discovery and tighter playback sync.

### Added
- **Minimalist animated Home & Rediscover** (PR #37, PR #38): redesigned Home into a borderless 4-zone layout (`Greeting → Speed dial → Quick access → Rediscover → Infinite Radio → My genres → Discover New Music`) with reduced-motion-aware spring animations (`HomeMotion.kt`), an animated Speed Dial pill, a Quick-Picks-style **Rediscover** shelf (collapses cleanly when no eligible history exists), and a dedicated **Rediscover** screen with deterministic scoring, recency windows (30/60/90 days, 6 months, 1 year), artist diversity, hide/snooze feedback, and fixed multi-group sorting (`Best Match`, `Oldest`, `Most Played`).
- **Audio Studio (Sound Profiles)** (PR #37, PR #33): consolidated EQ/AutoEQ/loudness into device-aware local Sound Profiles under **Settings → Audio → Audio Studio** with **17 real measured offline AutoEQ quick profiles** (including Apple EarPods and TANGZU Wan'er 2 from `jaakkopasanen/AutoEq`, MIT), 8,800+ searchable models, Simple tone presets (**Balanced, Deep Bass, Vocal, Warm, Bright, Acoustic, Custom**) with bass/midrange/treble sliders, Advanced 15-band graphic + up to 20-band parametric EQ, animated reduced-motion-aware response curve, level-matched A/B preview, combined headroom management, car-mode display hints, private JSON/PEQ import-export, and automatic bypass/restore during Speaker Mode.
- **YouTube Music Takeout history import & unified Stats** (PR #38, #36): streaming pure-Kotlin JSON/ZIP importer (`64 MB` / `100k` event cap, Zip-Slip rejection, YouTube Music only, drops URLs/IPs/private fields), batched overlap-deduplicated Room inserts (180 s one-to-one window), per-source coverage & delete controls, and `ytTakeoutAccount` integration across all Rediscover SQL queries. See [Listening History Import](docs/listening-history-import.md).
- **Speaker Mode automatic discovery** (PR #39): added `HybridSpeakerLink` running Wi-Fi/hotspot (`MulticastLock`, mDNS `_mistjam1._tcp.`, and validated `<256 B` UDP broadcast beacons on port `45877` across both AP-owner and `TRANSPORT_WIFI`-client routes) alongside Google Nearby simultaneously. Joining phones no longer pick Wi-Fi/Nearby or Online/Offline toggles; every discovered room and the always-visible manual address form display an explicit `48dp` **Connect** button, guests auto-adopt the host's music mode on the first queue, and hotspot owners can join a client's room via unbound socket fallback. Optional Nearby permissions never block Wi-Fi/hotspot discovery.

### Changed
- **Speaker Mode sync accuracy** (PR #37, #35): updated `RoomClock` to track RTT and uncertainty (`<= 120 ms` gate) and filter median clock deltas to `minRtt * 2 + 20`; added `outputDelayMs`/`maxOutputDelayMs` warm-up lead compensation, a 20 s online buffer-ahead gate, muted `primeAudioOutput()` calibration (with `SpeakerSync` diagnostics), and `<= 2 ms` countdown polling in the final 25 ms. Audio Studio EQ/normalization/volume caps suspend while Speaker Mode is active and restore on exit. Hardware two-phone audible spread measurement (`<10 ms` target) remains tracked in #35.
- **Stats duration accuracy** (PR #38): removed the fabricated `210,000 ms` fallback duration from `ListeningHistoryDao.getListeningTimeMs()` and `ListeningStatsViewModel`.

### Fixed
- **Rediscover cold-start stale cache** (PR #38): invalidated a cached empty snapshot on cold start whenever listening history exists so Rediscover immediately repopulates after restores or external database updates.
- **Speaker Mode discovery & pairing resilience** (PR #39): fixed malformed-packet handling to call `disconnect(id)` instead of `disconnect(key(id))`, deferred unselected transport teardown until pairing succeeds (`onJoined`), cleared selection on pre-join failure, reset connecting state cleanly on `unreachable()`/`requestConnection` failure, and surfaced disconnects for joined guests.
- **Audio Studio & Home polish** (PR #37): sorted all Rediscover groups properly when switching sort order, prevented duplicate AutoEQ/graphic stacking by default, and preserved full-bleed Now Playing artwork.

### Compatibility Note
- Speaker Mode uses strict JSON frames (`outputDelayMs`, `maxOutputDelayMs`, `Signal.Volume`, `Signal.Queue.revision`); install Mist **5.9.0** on every phone in a room.

## 5.8.0 · 2026-12-30

Mist 5.8.0 switches the default Mist Fog Badge icon and splash screen to pure black, replaces Home's Quick Picks rows with a **Speed dial** 3×3 pager, and enables temporary **Song Thumbnail** color tinting layered on top of any chosen Appearance theme while keeping Now Playing's zoomed full-bleed cover artwork.

### Added
- **Speed dial 3×3 pager on Home** (`SpeedDialPager` replacing `QuickPicksRows`): swipe across up to 4 pages (32 tracks) of rounded-square artwork cards with a bottom gradient scrim, single-line white title, active-track highlight and wave bars, an accent `>` header button to play the queue, and a bottom-right **5-dot die** tile to play a random track. Pull-to-refresh resets Speed dial to page 0, and the internal `"quick_picks"` section key is preserved for existing layout preferences (PR #28).
- **Rich Song Thumbnail palette (`buildThumbnailDarkScheme`):** boosts neutral, neutral-variant, and primary chroma so backgrounds, cards, nav bar, and player controls carry the playing cover's major hue while maintaining ≥ 4.5:1 text contrast (verified in `MistThemeTest`).

### Changed
- **Black default Mist Fog Badge & splash:** updated default launcher, adaptive, round, legacy, splash, in-app, and Wrapped logo resources to white strokes on `#FF000000` (`splash_background`, `ic_launcher_background`, `splash_logo_foreground`) while keeping the existing `AppIcon.DEFAULT` launcher alias intact (PR #28).
- **Layered temporary Song Thumbnail theme:** unconfigured installs now default to `DYNAMIC_ALBUM` (**Song Thumbnail**) and `dynamicNowPlayingEnabled = true`. Changing your base preset in **Settings → Appearance** (such as `Cyber Vapor`, `Frost / Nordic Mist`, `Light Mist`, or `Midnight Mist`) no longer turns off `Dynamic Now Playing`; track covers temporarily tint the app while playing and return to your selected base theme when idle or disabled (PR #28).
- **Now Playing artwork:** preserved Mist's original zoomed full-bleed artwork and animated canvas (`canvasFullBleedEnabled`) alongside the tinted theme palette (PR #28).

### Fixed
- Fixed `ThemeRepository` ignoring `dynamicNowPlayingEnabled` whenever `mistThemeActive` was enabled.
- Synced `LastWaveTheme` status bar polarity and `LocalMistThemeTokens` with the active overlaid preset (`isNowPlayingThemed`) so light base themes (`Frost`, `Light Mist`) switch cleanly to dark status bar styling when a track cover tints the app.

## 5.7.0 · 2026-12-29

Mist 5.7.0 ships experimental **Speaker Mode** (replacing the legacy Listen Together WebSocket client) and adds the Mist screenshot gallery and concept previews to the README.

### Added
- **Speaker Mode (2–5 phones)** in the account menu, Settings, and track menus with **Offline Party** (SHA-256 + file-size verified local files) and **Online** (exact video IDs) modes, code-matched pairing, clock-offset estimation, committed start barriers, bounded drift correction, and per-phone **Speaker delay** calibration (PR #21, PR #25).
- Host **Room size** selector (**Auto** `2–5` default, or fixed **2**, **3**, **4**, **5** targets) with pre-start dropped-guest reconnect clearing and explicit **Continue with remaining phones** recovery.
- Host master **Room volume** sync via in-app slider and hardware volume buttons (`Signal.Volume`), with `deck.volume` fallback and automatic guest `STREAM_MUSIC` restore on exit.
- Persistent singleton `SpeakerModeController` and `SpeakerModeOverlayHost` mini banner mounted in `PlayerHost`, letting hosts and guests minimize Speaker Mode to browse Home, Search, and Library while keeping the room live; host song taps intercept and replace the room queue (`Signal.Queue.revision`) centered in a 60-track window.
- Mist screenshot gallery and concept previews in `README.md` and `docs/screenshots/` (PR #23).
- Deterministic unit tests (`SpeakerRoomTest`: 16, `SpeakerSocketTest`: 2) and updated documentation in [Speaker Mode](docs/jam-speaker-mode.md).

### Removed
- Removed the legacy Listen Together WebSocket service, invite deep links, chat/station UI, and player Jam hooks (`JamProtocol`, `JamRepository`, `JamPlaybackSync`, `JamExtras`, `JamScreen`, `LastWaveJamSheet`, `LastWaveJamViewModel`, and unused localized strings). The saved display name preference is retained for Speaker Mode.

### Compatibility Note
- Speaker Mode uses strict JSON frames (`Signal.Volume` and `Signal.Queue.revision`); install the same build on every phone in a room.

## 5.6.0 · 2026-12-29

Mist 5.6.0 introduces the Mist theme system, a unified **Theme** control in Settings, and refined player/queue motion, alongside dependency updates from PR #17.

### Added
- Five persisted Mist theme presets stored under `lw_mist_theme` in `ThemePreferences` without overwriting unrelated appearance settings: **Midnight Mist** (default), **Dynamic Album Palette**, **Frost / Nordic Mist**, **Cyber Vapor**, and **Light Mist**.
- `MistThemeTokens` (`LocalMistThemeTokens`) with animated `animateColorAsState` crossfades for gradients, frosted surfaces, player foreground/controls, and progress-bar accents — switching themes live without recreating the player or restarting playback.
- Shared 64-entry LRU cache (`artworkPaletteCache`) and atomic stale-result protection (`shouldApplyPaletteResult` + `collectLatest`) in `NowPlayingPaletteExtractor` and `ThemeRepository`, with immediate fallback to Midnight Mist when artwork is missing or unusable.
- Documentation for [Themes and Player Motion](docs/themes-and-motion.md) and the [Release Process](docs/releasing.md).

### Changed
- Merged **System / Light / Dark** and the five Mist theme presets into a single **Theme** card at the top of **Settings → Appearance** (`MistThemePickerCard`), keeping mode and preset polarity synchronized.
- Wrapped the mini-player and full Now Playing screen in a shared `SharedTransitionLayout` + `updateTransition.AnimatedContent` (`spring(dampingRatio = 0.78f, stiffness = 280f)`, stable slot keys, mutually exclusive hero/sleeve artwork hooks).
- Unified vertical dismiss drag and Queue nested-scroll `onPreFling` settlement via `PlayerSheetMotion.kt` velocity- and height-aware anchors while preserving nested queue scrolling, swipe actions, predictive Back, and system insets.
- Replaced the Play/Pause icon crossfade with a compatible 2-quad geometric `Canvas` morph and subtle spring rotation across mini-player, Classic/Expressive controls, and lyrics controls.

### Fixed
- Restricted Like button `1.0 → 1.3 → 1.0` pop, 8-dot radial burst, and single haptic strictly to intentional taps (no replay on initial composition, recomposition, rotation, or background sync).
- Fixed hardcoded white Queue header text in `QueuePanel` by following `LocalPlayerForeground` on light themes (`Frost / Nordic Mist`, `Light Mist`).
- Added reduced-motion (`ANIMATOR_DURATION_SCALE == 0f`) snapping for shared bounds, sheet settles, Like burst, Play/Pause morph, and theme token crossfades.

### Dependencies & Maintenance
- Updated Ktor OkHttp and CIO engines to `3.6.3`, Hilt to `2.61`, KSP to `2.3.16`, and MockK to `1.14.13` (PR #17).
- Updated GitHub Actions (`actions/cache@v6`, `actions/download-artifact@v8.0.2`, `softprops/action-gh-release@v3.1.1`) and refreshed Mist community/contributor documentation (PR #10, PR #17).

## 5.5.1 · 2026-12-29

Mist’s first regular release follows the Android version number shown in the preview, 5.5.0.

- Save songs, playlists, and Liked Songs for a trip. Choose a quality, storage cap, network preference, and expiry time.
- Play ready tracks offline. Mist reuses existing downloads and local files and removes temporary copies when the trip ends, unless you choose to keep them.
- Find Quick Picks at the top of Home and return to the first pick when you refresh.
- Removed legacy support prompts and updated in-app branding.

## 0.1.0-alpha.1 · 2026-12-28

- Added **Audio Studio** (device-aware Sound Profiles): simplified layout with **17 built-in offline AutoEQ quick profiles** (AirPods, Buds, IEMs, Headphones), migrated AutoEQ/15-band EQ/loudness into one local library with per-device defaults, active-route switching, car-mode display hints, 8,800+ AutoEQ model search and caching, Simple tone presets (Balanced, Deep Bass, Vocal, Warm, Bright, Acoustic, Custom) with bass/midrange/treble sliders, Advanced PEQ + animated reduced-motion-aware response curve, level-matched A/B preview, combined headroom management, private JSON/PEQ import-export, and Now Playing / Audio Controls status.
- Established the Android phone baseline, Mist branding, and a distinct Android application ID.
- Published the Mist project website and set up contributor documentation and issue forms.

This is the Mist changelog, not a record of upstream releases. The upstream history is linked from [Credits](docs/credits.md).
