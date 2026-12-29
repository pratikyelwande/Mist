# Contributing to Mist

Thanks for helping make Mist better. [Pratik Yelwande](https://github.com/pratikyelwande) maintains this repository. Please follow the [Code of Conduct](CODE_OF_CONDUCT.md).

## Open an issue

Use [Mist’s issue forms](https://github.com/pratikyelwande/Mist/issues/new/choose) for bug reports and feature ideas. Search for an existing issue first. For vulnerabilities, use the [Security Policy](SECURITY.md) instead. Don’t post cookies, tokens, or account details.

## Build and test on Android

1. Fork `pratikyelwande/Mist`, clone your fork, and start a feature branch from Mist’s `dev`.
2. Use the repository’s Gradle wrapper. Install a JDK 25 for the Gradle daemon, Android SDK API 37, CMake 3.22.1, and the NDK version selected by the Android Gradle plugin. The unit-test launcher defaults to Java 17 unless `TEST_JAVA_VERSION` is set. Set your SDK path locally rather than committing `local.properties`.
3. On an ARM64 Android device, build the debug APK with:

   ```sh
   ./gradlew :app:assembleDebug -PtargetAbis=arm64-v8a
   ```

   Use the ABI of your device or emulator. The debug APK is generated under `app/build/outputs/apk/debug/`.
4. Run relevant checks, such as `./gradlew :app:testDebugUnitTest :app:lintDebug`. For UI and playback changes, include the Android version and what you verified on a device or emulator. Don’t claim checks you didn’t run.

For device account selection and channel verification, follow the [YouTube sign-in setup and test checklist](docs/youtube-sign-in.md).

## Pull requests

- Open contributor PRs into **`dev`**, not `main`. The maintainer uses `main` for stable project updates and releases.
- Keep changes focused. In the PR, explain the problem, the change, and what you tested. Link the issue if there is one and add screenshots for UI changes.
- Never commit release keys, secrets, private logs, or media you don’t have permission to distribute. Keep existing license and attribution notices.
- A maintainer reviews outside contributions before merging. Automated review is guidance, not approval.
