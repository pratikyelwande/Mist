# Mist Release Process

This runbook documents how official Mist Android releases are built, verified, and published.

## Versioning

Mist uses [Semantic Versioning](https://semver.org/) (`MAJOR.MINOR.PATCH`) paired with a strictly increasing Android `versionCode` in `app/build.gradle.kts`.

- **MAJOR:** incompatible data/architecture changes or major overhauls.
- **MINOR:** backwards-compatible features (for example, `5.6.0` for Mist Themes & Player Motion).
- **PATCH:** backwards-compatible bug fixes or targeted updates.

## Signing

Release APKs are signed with Mist’s private release keystore (never committed to git and never stored inside the repository or release artifacts).

- Public certificate SHA-256 fingerprint: `bdea225eb115b8804bf2b73baeacbe16fb3b350bae69f7f690e90684e394c8cb`
- APK Signature Schemes **v2** (Android 7–8 compatibility) and **v3** must both verify.
- Release builds clear the inherited upstream `SENTRY_DSN` field via a local Gradle init script so crash reports are never sent to an external account.

## Release Checklist

1. **Branch from `origin/main`:** create `release/mist-<version>` from the latest `main` commit.
2. **Bump version & docs:**
   - Update `versionCode` and `versionName` in `app/build.gradle.kts`.
   - Promote changes in `CHANGELOG.md` with release date and Keep a Changelog sections.
   - Update `README.md`, `index.html`, and relevant feature docs under `docs/`.
3. **Commit and build signed universal release APK:**
   - Build `:app:assembleRelease` from a clean checkout with `RELEASE_STORE_FILE`, `RELEASE_KEY_ALIAS`, `RELEASE_STORE_PASSWORD`, and `RELEASE_KEY_PASSWORD` supplied from secure local storage.
   - Keep the generated R8 mapping file (`mapping.txt.gz`) strictly private for crash diagnosis; do not commit or upload it.
4. **Verify APK integrity & policy compliance:**
   - Verify signature with `apksigner verify --verbose --print-certs` and `--min-sdk-version 24`.
   - Verify 16 KB ZIP alignment with `zipalign -c -P 16 4`.
   - Verify package ID (`com.pratikyelwande.mist`), `versionCode`, `versionName`, `Mist` label, `minSdk 29`, `targetSdk 35`, non-debuggable flag, and absence of TV/Wear feature tags via `aapt dump badging`.
   - Confirm `BuildConfig.SENTRY_DSN` is empty, `BuildConfig.DEBUG` is `false`, all four ABIs (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) include `liblastwave_audio.so`, `libdecent_usb_audio.so`, and `libsoxr.so`, and 64-bit native libraries satisfy 16 KB ELF alignment.
   - Confirm no keystores, `.env`, `local.properties`, or inherited reporting endpoints exist in the archive.
   - Run relevant unit test suites on the exact release commit.
5. **Merge & publish:**
   - Push `release/mist-<version>`, open a PR into `main`, and merge it.
   - Create annotated tag `v<version>` at the merged `main` commit.
   - Publish a GitHub Release with exactly two public assets:
     - `Mist-v<version>-universal.apk`
     - `SHA256SUMS.txt`
   - Include install/upgrade guidance (preview vs debug signing keys), certificate SHA-256 fingerprint, credits link, and GPL-3.0 link in the release notes.
6. **Verify public artifacts & website:**
   - Download the published APK and `SHA256SUMS.txt` from GitHub Releases and verify the SHA-256 digest matches.
   - Sync `index.html` to `gh-pages` so `https://pratikyelwande.github.io/Mist/` points to the new release.
