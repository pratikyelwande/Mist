<div align="center">
  <img src="mist-logo.png" alt="Mist logo" width="144" />
  <h1>Mist</h1>
  <p>A streaming-first, open-source music player for Android.</p>
  <p><a href="https://pratikyelwande.github.io/Mist/"><strong>Visit the Mist website ↗</strong></a> · <a href="https://github.com/pratikyelwande/Mist/issues">Report an issue</a></p>
</div>

## About Mist

Mist is an independent Android project maintained by [Pratik Yelwande](https://github.com/pratikyelwande). It’s designed around fast online listening, an easy-to-control queue, and clear feedback when a track can’t play. Local playback is optional. Mist doesn’t run its own music-hosting backend or require a Mist account.

**Status:** In development. Android source is available. See [Mist Releases](https://github.com/pratikyelwande/Mist/releases) for any published builds. Roadmap items aren’t release promises.

## Audio Studio (Sound Profiles)

Open **Settings → Audio → Audio Studio** to save different tunings for each output (IEMs, wireless earbuds, headphones, USB DACs, car audio and speakers). Choose an exact AutoEQ measurement or tune in Simple (Balanced, Deep Bass, Vocal, Warm, Bright, Acoustic, Custom + bass/midrange/treble) or Advanced (15-band graphic + up to 20-band parametric EQ) mode, set a default per device, and adjust normalization and an app volume limit. [Sound Profiles](docs/sound-profiles.md) explains automatic switching, offline use, sharing and processing limits.

## Roadmap

- Reduce the time from tapping a track to hearing audio.
- Make queue, background playback, and lock-screen controls reliable.
- Improve discovery across Marathi, Hindi, and English music.
- Make Travel Mode clear about what’s already available offline and when trip copies expire. Batch streaming downloads aren’t part of the current scope unless a provider supports and permits them.

## Build and contribute

Mist uses Kotlin, Jetpack Compose, and Media3. See [Contributing](CONTRIBUTING.md) for Android setup, local checks, and contributor PRs into `dev`. See the [Code of Conduct](CODE_OF_CONDUCT.md) and [Security Policy](SECURITY.md) before reporting concerns.

## Disclaimer

Mist is an independent, open-source Android music player developed for educational and research purposes.

- **No affiliation:** Mist isn’t sponsored, endorsed, or operated by Google LLC, YouTube, YouTube Music, Spotify, Apple Inc., Last.fm, or their affiliates.
- **Content delivery:** Mist does not operate a music catalog, host songs on a project server, or distribute music in this repository. Availability depends on the source, and use remains subject to applicable law and provider terms. Offline saving should only be used where permitted.
- **Trademarks:** Product names, logos, and trademarks belong to their respective owners. References identify their respective services and do not imply endorsement.

## Credits and license

Mist is based on [LastWave Native](https://github.com/Clash-Projects/LastWave-Native) by Clash Projects and its contributors. Mist is an independent project, not an official upstream release. See [upstream credits and third-party acknowledgments](docs/credits.md) and the [GPL-3.0 license](LICENSE).
