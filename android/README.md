# Bloop: Android companion for the Whoop 4.0

Bloop is a Kotlin / Jetpack Compose app that talks to the Whoop 4.0 directly over Bluetooth, stores everything on the
phone and computes its own, clearly labelled metrics. No Whoop subscription or cloud account is needed.

- Plan, architecture, risks and decisions: [`../docs/ANDROID_APP_PLAN.md`](../docs/ANDROID_APP_PLAN.md)
- The original minimal Java app (live HR + session tracking) is kept in [`../android-legacy`](../android-legacy).
  Bloop has a different app ID (`dev.whoop4.bloop`), so both can be installed at once.

## Status

| Phase | State |
|---|---|
| 1. Audit & plan | ✅ Done (`docs/ANDROID_APP_PLAN.md`) |
| 2. Project setup & APK build | ✅ Done (see below) |
| 3. Discovery & connection | ✅ Works on a real band (Samsung A16, Android 16) |
| 4. Live HR + RR ("Go live") | ✅ Live HR seen on a real band; RR via the Heart Rate service still to confirm |
| 5. Historical sync | ✅ Real band: ~16 h of history in ~8 min, resumed correctly after the app was killed; HISTORY_COMPLETE not yet reached |
| 6. Kotlin ↔ Python decoder parity | ✅ Done (see below) |
| 7. Database | ✅ Done (see below) |
| 8. Analytics | ✅ Engine done and unit-tested on synthetic nights (v0.3.0); awaiting validation on real nights |
| 9. UI | 🟡 All tabs show real metrics with measured/derived/estimate tags; polish pending |
| 10. Background & reliability | Not started |
| 11. Release | Not started |
| 12. Concept2 PM5 | Planned (§8 of the plan) |

### What Phase 2 contains

- Gradle Kotlin DSL, version catalog (`gradle/libs.versions.toml`), AGP 9.1 with built-in Kotlin 2.4, Compose (BOM 2026.11),
  Material 3, Room 2.8 via KSP, Coroutines.
- Modules: `app` (UI), `core:protocol` (pure JVM), `core:ble`, `core:data` (Room), `core:analytics` (pure JVM).
- `core:protocol`: UUIDs, packet types, CRC8/CRC32 and frame builder ported from `src/whoop4/packet.py`. **6 unit tests**
  check the Kotlin output byte-for-byte against values produced by the Python reference.
- `core:data`: Room database with one `device` table; the schema is exported to `core/data/schemas/`.
- `core:analytics`: the `Metric` type (Measured / Estimated with method + confidence / Missing) that every displayed value will use.
- `app`: dark theme, original icon and nav icons, bottom navigation (Home, Recovery, Sleep, Strain, Live) and a Device screen.
  **No screen shows numbers yet.** Every card says what it will show and in which phase.
- Verified on the Android emulator (API 37): launches, navigates and has no crashes. No Bluetooth testing is possible on the emulator.

### What Phase 6 contains

- `core:protocol` ports every decoder from the Python reference: frame parsing (`Packet.parse`), HISTORICAL_DATA records,
  EVENT packets (battery, skin temp, wrist on/off, sensor snapshot, state markers, unknown types kept as raw hex),
  METADATA (HISTORY_START/END/COMPLETE, trim offset), GET_CLOCK responses, CONSOLE_LOGS text (including detection of the
  "RTC timestamp … is invalid" message) and the standard 0x2A37 heart-rate measurement.
- `Commands` builds **only** the five verified commands (SET_CLOCK with its 5-byte payload, GET_CLOCK,
  SEND_HISTORICAL_DATA, ABORT_HISTORICAL_TRANSMITS, HISTORICAL_DATA_RESULT). There is no way to send arbitrary bytes.
  The unverified 0x03/0x0E "enable HR" commands used by the web and legacy apps are deliberately **not** ported; Phase 4 decides on them.
- **Parity tests:** `tools/golden.py` runs the Python reference (`packet.py`, and `reader.py`'s HR parser) over 360 frames:
  4 real captures from `docs/SAMPLE_SESSION.md`, about 55 edge cases and a seeded random sweep of 300 records. It writes
  `core/protocol/src/test/resources/golden/vectors.json`. `GoldenVectorsTest` checks that the Kotlin decoder matches it
  field for field. Regenerate the vectors with `python -I tools/golden.py` whenever the Python code changes.
- **Deliberate differences from Python:** accelerometer values keep the raw float32 (Python rounds to 4 decimals; tests
  allow for that); RR from the HR service stays in raw 1/1024 s units with an `rrMs` view; malformed HR packets return
  `null` where `reader.py` would raise.
- **Bug found and fixed:** frame reassembly now validates the header CRC-8 before treating a notification as a new
  frame. The SOF-only check in the web and legacy apps loses a frame when a continuation chunk starts with `0xAA`
  (caught by the test that splits all vectors into 20-byte notifications). The band's header CRC-8 was verified on real captures.

### What Phase 7 contains

- **Room schema v2** (`core/data`), exported to `core/data/schemas/2.json`. All timestamps are UTC epoch ms.
  Tables: `device`, `hr_sample`, `rr_interval`, `band_event`, `raw_packet`, `sync_run`, `activity_session`,
  `sleep_session`, `sleep_stage`, `daily_summary`, `metric_value`. Bloop-computed values always carry
  `method`, `methodVersion` and `confidence`; missing data is no row, never a guessed number.
- **No duplicates:** unique indices act as dedup keys and rows are inserted with IGNORE.
  - Historical samples are keyed on (device, timestamp, sub-second).
  - Live samples are keyed on the phone's receive time.
  - Events are keyed on their raw bytes, which include the band's event clock.
  - Raw frames are keyed on a SHA-256-derived 64-bit hash.
  - Re-syncing the same data adds nothing (tested).
- **Commit-before-ACK:** `IngestRepository.ingestFrames` stores a batch (raw frames, samples, RR, events) in **one
  transaction**, so the Phase 5 sync engine can ACK a batch only after it is durably stored. Atomicity is tested.
- **Raw archive:** every sync frame is kept verbatim (as `drain.py` does) so it can be re-decoded later. It can be
  switched off, and there is a retention query.
- **Interrupted syncs:** runs left `RUNNING` by a crash or kill are marked `PARTIAL` on the next start.
- **Export:** `JsonlExporter` writes `hr.jsonl` in `drain.py`'s exact format (same keys, `.NNN` same-second counter,
  Python-style 4-decimal rounding of accel), so Bloop data merges with data from the Python toolkit or the web app.
- **Upgrade from the Phase 2 preview:** Room auto-migration 1 → 2, tested with `MigrationTestHelper`. Destructive
  fallback is never enabled.
- **Tests:** 11 Robolectric tests (`./gradlew :core:data:testDebugUnitTest`); 23 tests across the project.
- **Open point for Phase 5:** the historical dedup key assumes (timestamp, sub-second) is unique per record. The
  band's record sequence counter is stored too, so this can be checked on the first real sync.

### What Phases 3–5 contain (v0.2.0, needs real-band testing)

Tested remotely: the user installs a build, tries it, and shares the **debug log** (Device screen → Share log).

- **Discovery (`BandScanner`)**: lists bands already connected or paired at OS level (they stop advertising), plus a
  12 s scan. Identified by the Whoop service UUID or a "WHOOP" name; falls back to all devices if none match.
- **Connection (`GattClient`, `WhoopLink`)**: coroutine GATT wrapper with a serialised operation queue and timeouts,
  MTU 247, service discovery, notifications on CMD_FROM / DATA_FROM, and frame reassembly.
- **Live (`BandManager.startLive`)**: subscribes to the standard Heart Rate service and stores every measurement.
  It reconnects automatically while live is on and keeps running with the screen off (foreground service).
  - If no HR arrives within 7 s, it sends the **unverified** 0x0E / 0x03 enable-HR commands once (as the web and legacy
    apps do) and logs the outcome, to settle whether they matter.
- **Sync (`SyncEngine`)**: port of drain.py.
  - Each pass sends SET_CLOCK (5-byte), SEND_HISTORICAL_DATA and GET_CLOCK.
  - Each batch is committed to the DB, then ACKed (or not, in read-only mode).
  - Multi-pass with reconnects, 20 s idle / 10 min cap, stop after 3 empty passes.
  - Detects an invalid RTC and band reboots, and frames received before a disconnect are still saved.
  - After a sync Bloop disconnects unless live is on.
- **Tests**: 7 `SyncEngineTest` cases against a simulated band. They cover:
  - a full sync, with every ACK only after the batch is stored (asserted by the fake band)
  - read-only mode (no ACKs)
  - a dropped connection mid-batch (resumes with no loss and no duplicates)
  - an invalid RTC (from GET_CLOCK and from the console log)
  - reboot detection, stop/abort, and an empty band
- **UI**:
  - Device screen: permissions, find/choose band, connect/disconnect, battery, Sync now / Stop, a read-only switch,
    progress, sync history, and the debug log with Share and Clear.
  - Live screen: Go live / Stop, HR, last RR, source, a 3-minute sparkline, and an explanation when no HR arrives.
- **Scheduled syncs (Phase 10, 0.7.0):** Bloop syncs in the background every hour (exact, Doze-proof alarm → foreground service → connect, download, disconnect), also with the app closed and after a reboot. Skipped while a sync runs, while the band buzzes, or within 15 min of a completed sync. Switch: Device → Sync → "Sync every hour" (on by default).
- **Sleep consistency (0.7.3):** WHOOP-style: the Sleep Regularity Index over the last 4 days (each minute asleep/awake compared with the same minute 24 h earlier, 200·P − 100), with a chart of the 4 nights. Long lists (14-day histories, sleep debt nights) are collapsed into tap-to-open dropdowns.
- **Low battery alert (0.7.4):** a notification once when a fresh battery reading (from a sync or live session) is under 25 %; armed again after the band is back at 30 % or more. Switch: Device → Band → "Low battery alert" (on by default).
- **Charging alerts (0.7.5):** "Band is charging" when a battery reading is 2+ points above the previous one, and "Band fully charged" at 99 %+; the Device screen shows "· charging". Inferred from the level (no charging flag is decoded), so it shows at the next sync. Switch: Device → Band → "Charging alerts".
- **New look, session distance (0.7.6):** WHOOP-inspired restyle: slate-to-black page gradient, condensed caps type, a strain blue; Home has Sleep / Recovery / Strain dials (tap to open), a daily outlook and key statistics with arrows against the 28-day average; 14-day histories are tap-to-open bar charts. Sessions take a typed-in distance (km, shows pace) that goes into the TCX, so Strava gets it (schema v3, `activity_session.distanceMeters`). The in-app Strava page explains instead of dead-ending when Google, Apple or Facebook sign-in is tapped (they refuse embedded pages). Fix: Add a past activity / Start activity no longer crash when opening the new session.
- **WHOOP-style sleep and recovery (0.7.7):** awake time inside the sleep period is scored per 30 s from movement plus a heart-rate rise (a posture change with steady HR stays asleep; 2 min of movement is awake); wake bouts are counted as disturbances. HRV and resting HR use 5-min windows every 30 s with wake left out, weighted toward calm (lowest-HR third) and later windows (`SleepWindows`). Breathing rate from RSA (`RespiratoryRate`, spectral, 6–27 /min). Sleep need = usual + debt + 4 min per strain point above 8 (max 50 min); sleep performance = 70 % sufficiency + 15 % efficiency + 15 % consistency. Recovery = 0.60 HRV, 0.25 RHR, 0.15 sleep, 0.10 breathing (z-scores vs 28 days). Weights are Bloop's choices (WHOOP publishes none). Every stored day is recomputed once.
- **Transitions, Activity page (0.7.8):** the five tabs sit in a `HorizontalPager` (swipe or tap; title slides along; back returns to Home). Pages opened from a button (activity, Strava) slide in from the right over 560 ms with the page behind shifting and dimming; Device settings (now titled so) scales out of the sliders icon's corner and closes with an X. Live is renamed Activity: Start / Add past tiles, a running-activity card, a day box of activity cards with strain (swiping the box changes day, not tab), and Go live at the bottom with the live panel expanding above it only while live. Buttons carry simple icons with shorter labels.
- **Settings tidy-up, date of birth, HRR zones (0.7.9):** Device settings puts App updates above Strava, and Profile, Strava and Debug log fold open from their title rows. Age is replaced by a date of birth (a date picker; a saved age converts to a date half a year past the birthday). Displayed heart-rate zones are now Karvonen heart-rate-reserve zones (50/60/70/80/90 % of the way from resting to max), as WHOOP's are; max HR is still Tanaka from the date of birth unless entered. Strava notes that personal API applications need a paid Strava subscription since June 2026.
- **Update prompt fix (0.7.10):** App updates moves to the top of Device settings, and the first update check after each app start always runs (the result lives only in memory, so a restart within the hourly limit used to leave Home without its "Update available" card).
- **Gestures, Commute, smoother settings (0.7.11):** Commute activity type (briefcase icon; uploads to Strava as a Ride with the commute flag). A day's activities list earliest first; swiping an activity card left uncovers a bin that asks before deleting (a rightward swipe still changes day). Swiping right on an activity's page or Device settings goes back; pops are guarded so a double back can't pop the tabs. Device settings opens as a plain rounded panel growing from the sliders corner with its contents fading in late, and closes the reverse way. Collapsible boxes slide open (AnimatedVisibility) instead of animateContentSize; the date-of-birth picker opens as a calendar in Bloop colours.
- **Alarm page, charts up, better swipes (0.7.12):** the wake alarm moves off the Sleep screen to its own drop-down page (alarm-clock icon beside settings, same container-transform and swipe-to-close as Device settings; behaviour unchanged). The 14-day charts sit right under the rings on Recovery, Sleep and Strain; Last night's band data is a collapsible box above the explanation cards. Swipe-right-to-exit watches touches on the Initial pass and claims drags up to ~60° from horizontal (page follows the finger, flings count), so the page scroll can't steal it; a touch that starts on a heart-rate chart stays the chart's (SwipeShield) and scrubs immediately on a sideways drag. The date-of-birth calendar opens inline in Profile instead of a dialog.
- **Your own watts and pace (0.7.13):** activities get an Effort entry (powerWatts, speedMps; DB v4, AutoMigration 3→4) for the user's own averages, so warm-up and cool-down don't count; kept in Bloop only, never in the TCX. ActivityType.paceUnit: rowing per 500 m, running and all bike types per km, everything else km/h. The activity page shows Distance plus a Pace/Speed | Watts tile with a toggle; without a set pace it shows the average pace from distance in the type's unit.
- **Tile label (0.7.14):** the activity page's first tile reads AVG BPM (AVERAGE BPM was cut off).
- **New icon (0.7.15):** a green-to-blue ring around a heart whose pulse rises into an arrow, with a matching one-colour themed icon.
- **Pull to sync (0.7.16):** pulling down at the top of Home runs Sync now (asks for Bluetooth permission or says to pair first when needed); the spinner stays until the sync ends.
- **Sync status in the top bar (0.7.17):** any sync shows SYNCING with green dots counting 0–3 left of the alarm button, then SYNC COMPLETE (or FAILED / STOPPED) for 3 s; the Home pull no longer leaves a spinner over the dials and also checks for app updates.
- **Slide-down sync (0.7.18):** pulling Home slides the page down with a SYNC label above it (green once far enough); letting go there syncs, pushing back up cancels; no spinner. The top-bar sync status is centred.
- **Rubber-band pull (0.7.19):** the Home pull resists more the further it goes, springs back with a slight bounce, and SYNC pops green with a haptic tick once letting go will sync.
- **BLOOP (0.7.20):** the app is now called BLOOP, in capitals, on the launcher and everywhere the name is shown.
- **New repo address (0.7.21):** updates and the Strava upload helper now come from the renamed ArturSiudaMartin/BLOOP repo (the helper's old GitHub Pages link stopped working after the rename).
- **About (0.7.22):** Device settings ends with an About card: the app version and a bold note that BLOOP is independent, not affiliated with or endorsed by WHOOP, Inc.
- **Past days (0.7.23):** tap TODAY at the top of Home to open a calendar of the last 30 days (dots in each day's recovery colour) and see Home for that day; Back to today or the Back button returns.
- **Fitted scores (0.7.24):** recovery, strain, sleep debt, sleep need, consistency and sleep performance use formulas fitted to WHOOP's own scores (core/analytics ScoreModel.kt, one parameter set). Day strain = workout loads + calories outside workouts; Profile adds weight and sex for the calorie estimate and drops the sleep-need setting. Stored days are recomputed once. Skin temperature and the wrist-motion muscular load are not used.
- **Tune to your WHOOP data (0.7.25):** Device settings → pick a WHOOP data export (zip or CSVs) and BLOOP re-fits every score formula on the phone (core/analytics WhoopExport + WhoopFit), keeping each fit only if it matches that person's WHOOP numbers at least as well; Back to the standard formulas resets. Also fixes 0.7.24's skipped one-off recompute of past days.
- **Profile reminder (0.7.26):** while date of birth, weight or sex is missing, a red dot shows on the settings button and on the Profile card (Settings.profileMissing).
- **Profile fields (0.7.27):** red dots on the missing date of birth, weight or sex field; a gold ring round Save and recompute while there are unsaved changes, and the button greys out when there's nothing to save; the HR note moved below the button.
- **Folding Band and Sync (0.7.28):** the Band and Sync cards in Device settings open and close like the others (battery and last sync shown while closed); the sex reminder dot sits above the Male/Female pair.
- **Accounts (0.7.29):** optional login with Google or email (Device settings → Account) that carries your profile, scores, sleep and activities to another phone. Raw heart-rate and motion readings, the Strava login and the wake alarm stay on the phone. Builds need your own Firebase `app/google-services.json` (not in this repo); without it the app builds and runs with no Account card. Database rules are in `firebase/firestore.rules`.
- **Naps (0.7.30):** a nap is an activity (type Nap) on the Activity page, added by hand or detected (NapDetector: 20 min to 4 h of stillness starting 7:00-22:00, heart rate near resting and lower than before, reported after an hour up). It also shows on the Sleep page and lowers that night's sleep need; it never counts as a workout. The detection limits are not yet checked against real naps.
- **Shorter naps (0.7.31):** naps are detected from 10 minutes instead of 20.

### What Phase 8 contains (v0.3.0)

`core/analytics` (pure Kotlin, 25 unit tests on synthetic nights with known truth) and `app/AnalyticsRunner`:

| Metric | Method | Kind |
|---|---|---|
| RR cleaning | 300–2000 ms and ±20 % of the median of the last 5 beats; gaps > 3 s break runs | quality |
| HRV | RMSSD per 5-min window over clean RR in the sleep period; nightly = median (also ln RMSSD) | derived |
| Resting HR | lowest 5-min mean HR in the sleep period (80 % coverage); 5th percentile kept as a check | derived |
| Sleep | van Hees arm-angle: HDCZA sleep period (2018) + 5°/5-min sustained inactivity (2015), 18:00–14:00 window; no stages | estimate |
| Sleep performance | asleep ÷ sleep need (Profile, default 8 h) | estimate |
| Strain | Banister TRIMP on heart-rate reserve (HRR ≥ 30 %), shown as 21 · T^1.1 / (T^1.1 + 70^1.1), tuned to read like WHOOP day strain; HRmax from Profile, age (Tanaka) or the highest observed | estimate |
| Recovery | 0.5·z(ln RMSSD) − 0.3·z(RHR) + 0.2·z(sleep) vs the previous 28 days, normal CDF → 1–99 %; hidden until 4 nights | estimate |

Metrics are recomputed after every sync (from the run's earliest record) and on app start; only band-stored
samples are used. A metric that can't be computed is deleted for that day rather than left stale.

### Real-band findings (v0.2.1, from the first shared debug log, 2026-11-20)

- **Sync works.** ~2 batches/s, ~50 records per batch; a pass that hits the 10-minute cap reconnects and
  continues. After the process died mid-sync, the next sync resumed at the next trim (19843 → 19848).
- Records with HR = 0 (band off the wrist) are rejected exactly as `packet.py` does; a stretch of them
  explains a pass with many batches but few new samples. Their raw frames are still kept in `raw_packet`.
- **REALTIME_DATA (0x28)** streams once a second after TOGGLE_REALTIME_HR, and keeps streaming on later
  connections. Layout decoded in `RealtimeData.kt` (Unix time + HR byte); Live uses it when the
  standard Heart Rate service is silent, labelled "band realtime stream". RR is not in it.
- The band's console log repeats link chatter ("Nordic Neg MTUs…") many times a second and arrives with
  single characters missing. v0.2.1 counts that noise instead of logging it, matches the RTC-invalid
  message tolerantly, and summarises batches every 100 instead of logging each one (the v0.2.0 log
  rotated away its own start).
- v0.2.1 records crashes and the previous process's exit reason in the debug log, and asks before
  stopping a sync (the button replaces "Sync now", so a double tap stopped one).

### WHOOP 5.0 / MG support (v0.5.0, untested on a real 5.0 band)

Bloop detects the band generation from its Bluetooth services on every connect:

- **Service** `fd4b0001-cce1-4033-93ce-002d5875f58a`. Commands go to `fd4b0002`; notifications come from `fd4b0003` (responses), `fd4b0004` (events) and `fd4b0005` (data).
- **Framing**: `[AA][01][len u16][00][01][CRC-16/MODBUS of bytes 0-5][inner, padded to 4][CRC-32]`. Bloop builds 4.0 commands, and `WhoopLink.write` re-encodes them for a 5.0 band.
- **Pairing**: a 5.0 band refuses commands from a phone it isn't bonded with. Bloop asks Android to pair, which shows the system prompt once. The official app must not be holding the band.
- **Sync**: SET_CLOCK, then ENTER_HIGH_FREQ_SYNC (0x60), then SEND_HISTORICAL_DATA. Each HISTORY_END is ACKed with `[01]` plus its 8-byte token echoed back, and the sync ends with EXIT_HIGH_FREQ_SYNC. Bloop does not send GET_CLOCK to a 5.0 band.
- **Records**: heart rate, RR intervals (in ms) and gravity come from layout-18 records. Other layouts (raw optical, IMU) are stored raw only.

Sources: the MIT-licensed community schema and captured frames at github.com/LeonardSEO/wearable5.0, and github.com/Sophonbot0/whoop-vault. `Gen5Test` checks the code against those captured frames.

### Known issues / notes

- Current AndroidX libraries require `compileSdk = 37`. AGP 9.1 officially recommends up to 36 and prints a warning; the
  build and the app work. `targetSdk` stays at 36.
- No Bluetooth permissions are declared yet; they arrive with the code that needs them (Phase 3).

## Build

Requires the Android SDK (platform 37) and JDK 17+ (Android Studio's bundled JBR works):

```bash
cd android
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
JAVA_HOME="/path/to/Android Studio/jbr" ./gradlew test assembleRelease
# → app/build/outputs/apk/release/app-release.apk (debug-key signed, for sideloading)
```
