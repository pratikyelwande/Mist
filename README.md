<div align="center">
  <img src="mist-logo.png" alt="Mist logo: three dark fog strokes on a blue circle" width="144" />
  <h1>Mist</h1>
  <p>An Android music player project focused on fast playback and a library that stays on your device.</p>
  <p><a href="https://pratikyelwande.github.io/Mist/"><strong>Visit the Mist website ↗</strong></a></p>
</div>

## Project status

Mist is in planning. This repository currently contains the project documentation and logo, not a buildable Android app. There is no APK yet.

## What we're building

- A native Android app using Kotlin, Jetpack Compose, and Media3.
- Local music playback, including FLAC, with the actual source quality displayed when known.
- On-device discovery based on likes, replays, and skips, with Marathi, Hindi, and English listening in mind.
- No Mist-hosted backend. GitHub is for source code and future releases, not for hosting music.
- Optional online playback only after we verify an authorized provider. A commercial catalog and online lossless streaming are not part of the initial setup.

## Development roadmap

1. Verify a clean upstream build and measure app launch and tap-to-audio on a physical Android device.
2. Give Mist its own Android application ID and branding so it can install alongside LastWave.
3. Validate local playback, queue restore, and background playback.
4. Add on-device discovery and publish the first Android release after testing.

## Credits and licensing

Mist plans to build on [LastWave Native](https://github.com/Clash-Projects/LastWave-Native) by [Clash Projects](https://github.com/Clash-Projects) and its contributors. LastWave Native is distributed under [GPL-3.0](https://github.com/Clash-Projects/LastWave-Native/blob/main/LICENSE). When upstream code is imported, its license and attribution will be retained. Mist is an independent project and is not an official LastWave release.
