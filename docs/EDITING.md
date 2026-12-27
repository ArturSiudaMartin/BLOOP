# Editing BLOOP yourself

Open the `android` folder in Android Studio. To jump to a file, press **Shift** twice and type its name. To find
something by the words you see in the app, press **Ctrl+Shift+F** and search for those words.

Screens are in `android/app/src/main/kotlin/dev/whoop4/bloop/ui/screens/`. Every file there starts with a line saying
what it shows.

## Where is it? (screens)

| What you see | File |
|---|---|
| Home | `HomeScreen.kt` (pop-ups: `HomePopups.kt`, update card: `UpdateCard.kt`) |
| Recovery | `RecoveryScreen.kt` |
| Sleep | `SleepScreen.kt` |
| – naps, sleep heart rate, last night's data | `SleepNightCards.kt` |
| – sleep debt / consistency | `SleepDebtCard.kt` / `SleepConsistencyCard.kt` |
| Strain | `StrainScreen.kt` |
| Activity tab: list and tiles | `ActivityList.kt` |
| Activity tab: Go live | `LiveScreen.kt` |
| One activity's page | `SessionScreen.kt` |
| Activity pop-ups (type, effort, distance, times) | `ActivityDialogs.kt` |
| Heart-rate chart | `HeartRateChart.kt` |
| Alarm | `AlarmScreen.kt` |
| Device settings: order of cards, Band, Sync | `DeviceScreen.kt` |
| – its other cards | `ProfileCard.kt`, `WhoopTuneCard.kt`, `AccountCard.kt`, `StravaCard.kt`, `DebugLogCard.kt`, `AboutCard.kt` |
| Strava upload | `StravaUploadScreen.kt`, `StravaShare.kt` |
| Buttons, cards, folding boxes (all screens) | `Components.kt` |
| Score rings | `Rings.kt` |
| Metric rows and 14-day charts | `MetricPieces.kt` |

One folder up, in `ui/`: tabs, top bar and page animations are in `BloopApp.kt`, SYNCING in `SyncStatus.kt`, icons in
`BloopIcons.kt` and `ActivityIcons.kt`.

## Easy things to change

| Change | Where | Look for |
|---|---|---|
| Any colour | `ui/theme/Theme.kt` | `BloopColors` (`0xFF` followed by the hex colour) |
| Text sizes | `ui/theme/Theme.kt` | `typography` |
| Order of cards on a page | that page's file | move the whole card's lines up or down |
| Animation speed | `ui/BloopApp.kt` | `TAB_MS`, `PUSH_MS`, `SETTINGS_MS` (thousandths of a second) |
| Activity types | `app/Activities.kt` | the list; never change the `key` of an existing type |
| Low-battery level (25 %) | `app/BatteryAlert.kt` | `LOW_PCT` |
| How often it syncs by itself | `app/AutoSync.kt` | `INTERVAL_MS` |
| Shortest and longest nap | `Naps.kt` in `core/analytics` | `MIN_NAP_MS`, `MAX_NAP_MS` |
| Hours a nap can start (7:00–21:59) | `app/AutoWorkouts.kt` | `NAP_HOURS` |
| Shortest detected workout | `WorkoutDetector.kt` in `core/analytics` | `MIN_DURATION_MS` |
| How long a pause can be before a detected workout ends | `WorkoutDetector.kt` in `core/analytics` | `PAUSE_MS`, `LONG_PAUSE_MS` |
| How sure BLOOP must be to suggest a type | `ActivityTypeGuess.kt` in `core/analytics` | `MIN_EXAMPLES`, `MIN_SHARE` |
| Recovery, strain and sleep formulas | `ScoreModel.kt` in `core/analytics` | `Params` |

Times ending in `_MS` are milliseconds, and `10 * 60_000L` means 10 minutes.

If you change a number in `ScoreModel.kt`, also change `VERSION` in that file (for example `whoop-fit-v1` to
`whoop-fit-v2`). Otherwise days already saved keep their old scores. The "How … works" texts at the bottom of each page
are plain text in that page's file, so update them to match.

## Try it

1. Plug in the phone with USB debugging on and press the green **Run** arrow. Use the same PC as for releases, so
   the app updates in place and keeps its data. If Android Studio offers to **uninstall** the app first, say no: that
   erases your heart-rate history on that phone.
2. Run the checks from Android Studio's Terminal: `.\gradlew.bat test`

## When something breaks

| Problem | What to do |
|---|---|
| Red text or "Build failed" | Click the first error in the Build panel; the first one usually causes the rest |
| `Unresolved reference` | A name is misspelt, or needs an import: click it and press **Alt+Enter** |
| It worked before your edit | Right-click the file → **Git** → **Rollback** puts back the last committed version |
| The app crashes | Device settings → Debug log → Share, and look for `CRASH` |
| A score looks wrong | Strain tab → "Today's data" shows the heart rates used; "Recalculate today" runs it again |
| Sync problems | Force stop the WHOOP app, then check the debug log |

Leave these alone unless you're sure: `core/protocol` and `core/ble` (what is sent to the band), and `Entities.kt` in
`core/data` (a wrong change can stop the app opening its saved history).

## Asking Claude

Say what you see and name the page, for example "on the Sleep page, move Naps above Sleep debt". Claude reads
`CLAUDE.md` at the top of the project by itself, so you don't have to explain how the project is laid out.
