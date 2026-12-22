# BLOOP for Android

A Kotlin / Jetpack Compose app that talks to the WHOOP 4.0 directly over Bluetooth, stores everything on the phone and
computes its own scores. No WHOOP subscription is needed, and an account is optional.

| I want to… | Read |
|---|---|
| change or fix something myself | [`../docs/EDITING.md`](../docs/EDITING.md) |
| see what each version changed | [`CHANGELOG.md`](CHANGELOG.md) |
| know how the band talks | [`../docs/PROTOCOL.md`](../docs/PROTOCOL.md) |
| know why it was designed this way | [`../docs/ANDROID_APP_PLAN.md`](../docs/ANDROID_APP_PLAN.md), [`../docs/ANDROID_HISTORY.md`](../docs/ANDROID_HISTORY.md) |

## Modules

| Folder | What it does |
|---|---|
| `app/…/ui` | Screens, navigation, colours and icons |
| `app/…/app` | Settings, background sync, alarms, Strava, updates, and running the calculations |
| `app/…/cloud` | Optional login and the online copy of scores and history |
| `core/analytics` | All the formulas: sleep, naps, recovery, strain (no Android code) |
| `core/ble` | Bluetooth: finding the band, connecting, syncing |
| `core/data` | The database on the phone |
| `core/protocol` | Decoding the band's bytes (no Android code) |

The older, minimal app is in [`../android-legacy`](../android-legacy). It has a different app ID, so both can be installed.

## Build

Needs the Android SDK (platform 37) and JDK 17+ (Android Studio's bundled one works). Opening this `android` folder in
Android Studio is the easy way. From a terminal:

```bash
cd android
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
JAVA_HOME="/path/to/Android Studio/jbr" ./gradlew test assembleRelease
# → app/build/outputs/apk/release/app-release.apk (debug-key signed, for sideloading)
```
