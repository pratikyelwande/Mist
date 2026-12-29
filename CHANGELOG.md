# Mist Changelog

## Unreleased

- Added five persisted Mist theme presets (`Midnight Mist`, `Dynamic Album Palette`, `Frost / Nordic Mist`, `Cyber Vapor`, and `Light Mist`) with animated token crossfades that switch live without restarting playback.
- Unified **System / Light / Dark** and the Mist theme presets into a single **Theme** card under **Settings → Appearance**, with shared cached album-palette extraction and stale-result protection.
- Updated player motion with `SharedTransitionLayout` mini↔full morphing, velocity-sensitive player/queue sheet settling, tap-only Like `1.0 → 1.3 → 1.0` pop + particle burst, geometric Play/Pause morphing, light-theme queue header contrast fixes, and reduced-motion support. See [docs/themes-and-motion.md](docs/themes-and-motion.md).

## 5.5.1 · 2026-12-29

Mist’s first regular release follows the Android version number shown in the preview, 5.5.0.

- Save songs, playlists, and Liked Songs for a trip. Choose a quality, storage cap, network preference, and expiry time.
- Play ready tracks offline. Mist reuses existing downloads and local files and removes temporary copies when the trip ends, unless you choose to keep them.
- Find Quick Picks at the top of Home and return to the first pick when you refresh.
- Removed legacy support prompts and updated in-app branding.

## 0.1.0-alpha.1 · 2026-12-28

- Established the Android phone baseline, Mist branding, and a distinct Android application ID.
- Published the Mist project website and set up contributor documentation and issue forms.

This is the Mist changelog, not a record of upstream releases. The upstream history is linked from [Credits](docs/credits.md).
