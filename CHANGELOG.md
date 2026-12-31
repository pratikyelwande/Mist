# Mist Changelog

All notable Mist releases follow [Semantic Versioning](https://semver.org/) and the spirit of [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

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
