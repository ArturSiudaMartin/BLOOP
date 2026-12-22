# BLOOP

Android app (Kotlin, Jetpack Compose) that syncs a WHOOP 4.0 band over Bluetooth and computes its own scores. The owner,
Artur, tests on real phones and edits some code by hand, so keep files small, named after what's on screen, and explain
changes in plain words.

- `android/`: the app; almost all work happens here
- `docs/EDITING.md`: **which file holds what**. Look there first, and update it when a file is added, moved or renamed
- `android/CHANGELOG.md`: what each version changed; new version at the top
- `docs/PROTOCOL.md`: the band's Bluetooth protocol
- `src/whoop4/`, `web/`, `examples/`, `android-legacy/`: original Python toolkit, web app and old Java app; rarely touched.
  `web/strava.html` is live: the app opens it through GitHub Pages

## Commands (from `android/`)

- Tests: `./gradlew test` (one module: `:core:analytics:test`, `:app:testDebugUnitTest`)
- Build: `./gradlew assembleRelease` → `app/build/outputs/apk/release/app-release.apk`
- Needs Android SDK platform 37 and JDK 17+. In a cloud session the network must allow `dl.google.com`

## Rules that break things if missed

- **Stored scores:** changed a formula or a number in `ScoreModel.Params`? Change `ScoreModel.VERSION` too (or that
  calculation's `METHOD`), or days already stored keep their old scores.
- **Database:** a change to `core/data/.../Entities.kt` needs a higher `version` and an `AutoMigration` in
  `BloopDatabase.kt`, and the new schema JSON committed. Never use a destructive fallback: it erases history.
- **Sync:** save a batch to the database before acknowledging it to the band; the band frees acknowledged data.
- **Band commands:** never send unknown command bytes. 0x80 and up may be firmware commands.
- **Signing:** updates only install if signed with the owner's own debug key, on their PC. A cloud build can test but
  must not be released.
- **Never commit** `google-services.json`, health data or captures. The repo is public.
- Screens never invent numbers: a missing value shows "—" with the reason.

## Style

- One screen or card per file in `ui/screens`, starting with a one-line comment saying what it shows. Aim for under 350 lines.
- Reuse `Components.kt`, `Rings.kt`, `MetricPieces.kt`, and colours from `ui/theme/Theme.kt`. Icons over text where possible.
- The page is called "Device settings"; the app is "BLOOP" in anything the user reads.
- When a formula or limit changes, also update the "How … works" text on its screen.

## Releasing (only when Artur says so, e.g. "push to app update")

1. Raise `versionCode` by 1 and `versionName` in `android/app/build.gradle.kts`; add a line to `CHANGELOG.md`.
2. Run the tests, build on Artur's PC, commit as `Bloop X.Y.Z: what changed`, push to `main`.
3. Create a GitHub **pre-release** tagged `bloop-vX.Y.Z` with the APK attached as `bloop-X.Y.Z.apk`. The in-app updater
   looks for that tag prefix and an `.apk` file, and shows the release text to users.
