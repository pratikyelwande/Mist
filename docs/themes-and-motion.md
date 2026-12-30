# Themes and Player Motion

This guide documents Mist’s five-preset theme system and player motion design, shipped in Mist **5.6.0** and updated in **5.8.0** for layered **Song Thumbnail** theming.

## Mist Themes

Mist stores the selected preset under the `lw_mist_theme` DataStore key in `ThemePreferences` without overwriting unrelated appearance preferences. Explicit legacy configurations (signature theme, manual accent, monochrome) remain active until a user picks a Mist theme in Settings.

| Preset | Storage value | Polarity | Visual palette |
| --- | --- | --- | --- |
| **Midnight Mist** | `midnight_mist` | Dark | Deep slate/indigo surfaces (`#0B0F1A` / `#0F1524`), soft lavender-purple accents (`#B8A5FF`) |
| **Song Thumbnail** (default) | `dynamic_album` | Dark | Derived from the active track’s major cover color via `buildThumbnailDarkScheme`; falls back to Midnight Mist when idle or art is missing |
| **Frost / Nordic Mist** | `frost_nordic` | Light | Ice-blue surfaces (`#ECF3F8`), dark slate text (`#1B303E`), muted teal-blue accents (`#2B6F85`) |
| **Cyber Vapor** | `cyber_vapor` | Dark | OLED black (`#000000`), neon cyan (`#00E5FF`), electric purple (`#B77CFF`), restrained magenta (`#E56EF5`) |
| **Light Mist** | `light_mist` | Light | Off-white surfaces (`#F5F6FA`), charcoal text (`#1E222E`), soft lavender accents (`#6D5BD0`) |

### Unified Theme card

In **Settings → Appearance**, the **System / Light / Dark** mode selector and the five Mist theme swatches live inside a single **Theme** card (`MistThemePickerCard` in `SettingsAppearanceSection.kt`).

- Selecting **Light** or **Dark** switches Mist to `Light Mist` or `Midnight Mist` when the current preset has the opposite polarity (keeping `Frost / Nordic Mist` on Light or `Cyber Vapor` / `Dynamic Album` on Dark).
- Selecting **System** matches the current system dark/light polarity (`Midnight Mist` or `Light Mist`).
- Selecting any preset keeps the mode selector synchronized and transitions colors live without recreating the player or restarting playback.
- In Mist **5.8.0**, **Dynamic Now Playing** defaults to `true` and operates as a temporary layer over any selected base preset (e.g., `Cyber Vapor`, `Frost / Nordic Mist`, `Light Mist`, or `Midnight Mist`). Choosing a different base preset keeps cover-art tinting active while playing and restores your chosen base preset when playback stops or when **Dynamic Now Playing** is toggled off.

### Theme architecture & contrast

- **Semantic colors:** `MaterialTheme.colorScheme` provides semantic roles; every preset maintains ≥ 4.5:1 contrast for primary/onPrimary, primaryContainer/onPrimaryContainer, background/onBackground, and surface/onSurface pairs (verified in `MistThemeTest`).
- **Extra tokens & crossfades:** `MistThemeTokens` (`LocalMistThemeTokens` in `MistTheme.kt`) holds gradients, frosted surfaces, player foreground/controls, and progress-bar accents. Tokens crossfade with `animateColorAsState` (`snap()` when `ANIMATOR_DURATION_SCALE == 0f`). Updating the root `ColorScheme` directly avoids the full-app per-frame recomposition stall noted in `Theme.kt`.
- **Dynamic palette extraction:** `NowPlayingPaletteExtractor` reuses the shared Coil `ImageLoader` off the main thread (`Dispatchers.IO`, software bitmap capped at 128 px), caches results in a bounded `LruCache<String, ArtworkAccent>(64)` keyed by artwork URL, and clears accents immediately when artwork is missing. `ThemeRepository` pairs `collectLatest` with an atomic request token (`shouldApplyPaletteResult`) so slow extractions from a previous track cannot overwrite a newer track’s colors.
- **Light-theme readability:** `QueuePanel` and non-hero player surfaces read `LocalPlayerForeground` instead of hardcoded white. Full-bleed artwork and video views retain a dark scrim behind white text for legibility.

## Player & Queue Motion

- **Mini ↔ Full shared transition:** `PlayerHost` wraps the mini-player and full Now Playing screen inside a single `SharedTransitionLayout` with `updateTransition.AnimatedContent`. Matching artwork uses `sharedElement`, while title and background surface use `sharedBounds` with `spring(dampingRatio = 0.78f, stiffness = 280f)`. Keys are stable slot identifiers (`"player-artwork"`, `"player-title"`, `"player-surface"`), keeping transitions continuous if tracks change mid-morph. Portrait hero and sleeve artwork hooks are mutually exclusive so duplicate keys never coexist.
- **Player & Queue sheet drag physics:** `PlayerSheetMotion.kt` defines shared anchor helpers (`resolveSheetTargetAnchor` and `resolveExpansionTargetAnchor`) driven by finger offset, fling velocity, and measured container height. Both `PlayerHost` vertical dismiss drags and `QueuePanel` nested-scroll `onPreFling` settle with a velocity-sensitive spring (`PlayerSheetSettleSpec`) while preserving nested queue scrolling, swipe-to-remove/quick-add, predictive Back handling, and system insets.
- **Tap-only Like feedback:** `PlayerLikeButton` animates `1.0 → 1.3 → 1.0` with an 8-dot radial `Canvas` burst only when `pulseTrigger` increments from an intentional tap result (`onHeartClick` or artwork double-tap), which also emits a single haptic. Initial composition, recomposition, rotation, and background sync do not replay the burst or scale animation, and existing error handling in `PlayerViewModel.toggleLiked` is preserved.
- **Geometric Play/Pause morph:** `AnimatedPlayPauseIcon` in `MiniPlayer.kt` (reused by `MainControls`, `ExpressiveTransportControls`, and `ModernLyricsControls`) morphs compatible 4-vertex halves between the Play triangle and Pause bars in a `Canvas` with a subtle spring rotation (`±18° → 0°`). Buffering indicators and `"Play"`/`"Pause"` accessibility labels remain intact.
- **Performance & accessibility:** Per-frame transforms and morph progress are read inside `graphicsLayer {}` or `Canvas` draw callbacks. Reduced motion (`rememberPlayerReduceMotion()`) snaps shared bounds, sheet settles, Like burst, Play/Pause morph, and theme token crossfades. Interactive controls preserve `RadioButton` / `selected` semantics and ellipsis/wrapping behavior at larger font scales.

## Verification

Unit tests cover the pure logic and persistence contracts:

- `app/src/test/java/com/lastwave/app/ui/theme/MistThemeTest.kt` (7 tests)
- `app/src/test/java/com/lastwave/app/ui/player/PlayerMotionDesignTest.kt` (5 tests)

Mist Rooms (WebSockets, avatars, and Jam waveform) remains out of scope for this change.
