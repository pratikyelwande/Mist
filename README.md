<div align="center">
  <img src="mist-logo.png" alt="Mist logo" width="144" />
  <h1>Mist</h1>
  <p>A streaming-first, open-source music player for Android.</p>
  <p><a href="https://pratikyelwande.github.io/Mist/"><strong>Visit the Mist website ↗</strong></a> · <a href="https://github.com/pratikyelwande/Mist/issues">Report an issue</a></p>
</div>

## About Mist

Mist is an independent Android project maintained by [Pratik Yelwande](https://github.com/pratikyelwande). It’s designed around fast online listening, an easy-to-control queue, and clear feedback when a track can’t play. Local playback is optional. Mist doesn’t run its own music-hosting backend or require a Mist account.

**[Download Mist 5.9.0 for Android 10 or newer](https://github.com/pratikyelwande/Mist/releases/latest)** · [Changelog](CHANGELOG.md) · [All releases](https://github.com/pratikyelwande/Mist/releases)

[![Get it on Orion Store](https://raw.githubusercontent.com/RookieEnough/Orion-Store/main/assets/orion-badge.png)](https://rookieenough.github.io/Orion-Data/app/?id=mist)

## Screenshots

<p align="center">
  <a href="docs/screenshots/mist-home.webp"><img src="docs/screenshots/mist-home.webp" alt="Mist Home showing Quick Picks and Infinite Radio" width="210" /></a>
  <a href="docs/screenshots/mist-now-playing-card.webp"><img src="docs/screenshots/mist-now-playing-card.webp" alt="Mist Now Playing with full-screen artwork and playback controls" width="210" /></a>
  <a href="docs/screenshots/mist-themes.webp"><img src="docs/screenshots/mist-themes.webp" alt="Mist appearance settings showing five themes" width="210" /></a>
</p>
<p align="center">
  <a href="docs/screenshots/mist-travel-mode.webp"><img src="docs/screenshots/mist-travel-mode.webp" alt="Mist Travel Mode settings for saving music before a trip" width="210" /></a>
  <a href="docs/screenshots/mist-stats.webp"><img src="docs/screenshots/mist-stats.webp" alt="Mist listening statistics and recent tracks" width="210" /></a>
</p>

<details>
<summary>Speaker Mode and design previews</summary>

The Speaker Mode screen shows its setup interface. The artwork study and Stats redesign are mockups, not screenshots of released features.

<p align="center">
  <a href="docs/screenshots/mist-speaker-mode.webp"><img src="docs/screenshots/mist-speaker-mode.webp" alt="Speaker Mode setup on Android" width="210" /></a>
  <a href="docs/screenshots/mist-now-playing-artwork-study.webp"><img src="docs/screenshots/mist-now-playing-artwork-study.webp" alt="Now Playing artwork study with a fictional demo track" width="210" /></a>
  <a href="docs/screenshots/mist-stats-concept.webp"><img src="docs/screenshots/mist-stats-concept.webp" alt="Listening Stats redesign concept with sample data" width="210" /></a>
</p>

</details>

## Travel Mode

Choose **Save for trip** on a song, playlist, or Liked Songs. Set an expiry time, storage cap, and download quality. Mist reuses local files and permanent downloads. Only temporary copies are cleaned up when the trip ends. Use offline saving only where the source permits it.

## Themes and Motion

Choose from five persisted Mist themes (**Midnight Mist**, **Song Thumbnail**, **Frost / Nordic Mist**, **Cyber Vapor**, and **Light Mist**) alongside **System / Light / Dark** in a single **Theme** card under **Settings → Appearance**. **Dynamic Now Playing** is on by default so each song's major cover color temporarily tints the app on top of your selected base theme (returning to your base theme when idle or toggled off), while keeping Now Playing's zoomed full-bleed cover artwork. Switching themes crossfades player colors without restarting playback. Player transitions use shared-element morphing between the mini-player and Now Playing, velocity-sensitive sheet and queue drag settling, tap-only Like burst feedback, and geometric Play/Pause morphing with reduced-motion support. Home now opens with a 3×3 **Speed dial** pager with a 5-dot die random-play tile. See [Themes and Player Motion](docs/themes-and-motion.md).

## Home & Rediscover

Home uses a minimalist, reduced-motion-aware 4-zone layout starting with the 3×3 **Speed dial** pager, **Quick access**, an on-device **Rediscover** shelf (collapsing cleanly when empty), and **Infinite Radio**. Open **See all** on Rediscover to filter by recency (30 days to 1 year), sort by **Best Match**, **Oldest**, or **Most Played**, and hide or snooze suggestions. You can also import **YouTube Music Takeout** JSON/ZIP history locally to unify **Stats** and **Rediscover** without sending history to a backend. See [Rediscover](docs/rediscover.md) and [Listening History Import](docs/listening-history-import.md).

## Speaker Mode

Open **Speaker Mode** from the account menu, Settings, or a track’s three-dot menu to play in sync across **2–5 Android phones**. Mist automatically scans **Wi-Fi, phone hotspots (whether the host or guest owns the hotspot), and Google Nearby** and displays explicit **Connect** buttons — joining phones need zero transport or music-mode toggles and auto-adopt the host’s **Offline Party** or **Online** mode. Hosts can choose **Auto (2–5)** or a fixed room size (**2–5**), sync **Room volume** via slider or hardware volume buttons (guests restore their previous media volume on exit), and minimize to browse Home, Search, or Library while keeping the room live. See [Speaker Mode](docs/jam-speaker-mode.md).

## Audio Studio (Sound Profiles)

Open **Settings → Audio → Audio Studio** to save different tunings for each output (IEMs, AirPods, earbuds, headphones, USB DACs, car audio and speakers). Pick from **17 built-in offline AutoEQ quick profiles**, search 8,800+ models, or tune in Simple (Balanced, Deep Bass, Vocal, Warm, Bright, Acoustic, Custom + bass/midrange/treble) or Advanced (15-band graphic + up to 20-band parametric EQ) mode. [Sound Profiles](docs/sound-profiles.md) explains automatic switching, offline use, sharing and processing limits.

## Roadmap

- Reduce the time from tapping a track to hearing audio.
- Make queue, background playback, and lock-screen controls reliable.
- Improve discovery across Marathi, Hindi, and English music.

## Build and contribute

Mist uses Kotlin, Jetpack Compose, and Media3. See [Contributing](CONTRIBUTING.md) for Android setup, local checks, and contributor PRs into `dev`, and the [Release Process](docs/releasing.md) for signing and verification. See the [Code of Conduct](CODE_OF_CONDUCT.md) and [Security Policy](SECURITY.md) before reporting concerns.

## Disclaimer

Mist is an independent, open-source Android music player developed for educational and research purposes.

- **No affiliation:** Mist isn’t sponsored, endorsed, or operated by Google LLC, YouTube, YouTube Music, Spotify, Apple Inc., Last.fm, or their affiliates.
- **Content delivery:** Mist does not operate a music catalog, host songs on a project server, or distribute music in this repository. Availability depends on the source, and use remains subject to applicable law and provider terms. Offline saving should only be used where permitted.
- **Trademarks:** Product names, logos, and trademarks belong to their respective owners. References identify their respective services and do not imply endorsement.

## Credits and license

Mist is based on [LastWave Native](https://github.com/Clash-Projects/LastWave-Native) by Clash Projects and its contributors. Mist is an independent project, not an official upstream release.

Thank you to everyone whose work Mist builds on:

### Open-source projects

- [Metrolist](https://github.com/MetrolistGroup/Metrolist): InnerTubeX & stream resolving
- [InnerTubeX](https://github.com/MetrolistGroup/innertubex): YouTube stream extraction engine used for playback
- [faraday](https://github.com/MetrolistGroup/faraday): player-config registry for deciphering age-restricted streams
- [SimpMusic](https://github.com/maxrave-dev/SimpMusic): Canvas extraction & Liquid Glass inspiration
- [InnerTune](https://github.com/z-huang/InnerTune): InnerTube extraction architecture
- [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor): stream extraction & media URL resolving
- [Decent USB Audio Driver](https://github.com/silva96/decent-usb-audio-driver): bit-perfect direct USB DAC audio engine
- [AutoEQ](https://github.com/jaakkopasanen/AutoEq): headphone & IEM frequency-response calibration targets
- [SponsorBlock](https://sponsor.ajay.app/): video segment detection for music video intro sync
- [LRCLIB](https://lrclib.net/): synced lyrics database
- [Better Lyrics](https://github.com/better-lyrics/better-lyrics): word-synced lyrics API & Unison community lyrics
- [YouLyPlus / LyricsPlus](https://github.com/ibratabian17/YouLyPlus): word-synced lyrics backend
- [Paxsenix Lyrics API](https://lyrics.paxsenix.org/): Apple Music lyrics lookups
- [SoX Resampler (libsoxr)](https://github.com/chirlu/soxr): high-quality sample-rate conversion in the native audio engine
- [Oboe](https://github.com/google/oboe): low-latency native audio output
- [Jellyfin media3-ffmpeg-decoder](https://github.com/jellyfin/jellyfin-androidx-media): FFmpeg audio decoding for ExoPlayer

### Libraries

- [AndroidX Media3 / ExoPlayer](https://github.com/androidx/media): playback, HLS & DASH
- [Jetpack Compose & Material 3](https://developer.android.com/jetpack/compose), Navigation, Room, DataStore, Glance, Car App
- [Kyant Backdrop & Shapes](https://github.com/Kyant0/AndroidLiquidGlass): Liquid Glass effects
- [Liquid](https://github.com/FletchMcKee/liquid) by FletchMcKee: Liquid Glass shaders
- [Hilt / Dagger](https://github.com/google/dagger): dependency injection
- [Kotlin Coroutines](https://github.com/Kotlin/kotlinx.coroutines) & [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization)
- [OkHttp](https://github.com/square/okhttp) & [Retrofit](https://github.com/square/retrofit)
- [Ktor](https://github.com/ktor/ktor): HTTP client for InnerTubeX
- [Coil](https://github.com/coil-kt/coil): image loading
- [jsoup](https://github.com/jhy/jsoup): HTML parsing
- [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd): local server for Cast
- [Guava](https://github.com/google/guava)

### Free & community services

- [ListenBrainz](https://listenbrainz.org/), [MusicBrainz](https://musicbrainz.org/) & [Cover Art Archive](https://coverartarchive.org/): listening history, metadata & covers
- [Libre.fm](https://libre.fm/): open scrobbling
- [lastfm.ghan.nl](https://lastfm.ghan.nl/) & [mainstream.ghan.nl](https://mainstream.ghan.nl/): scrobble CSV exports
- [lrc.red](https://lrc.red/): community synced lyrics

See [full upstream credits and contributor acknowledgments](docs/credits.md) and the [GPL-3.0 license](LICENSE).
