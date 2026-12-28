# Trip recording: hand-off (temporary, delete when merged)

Branch `trip-recording`, cut from `assistant-speed-top-bar` on 2026-12-12. Work in progress: built,
unit-tested and linted, installed on the car once (v1 list layout, see below), **the current card
design has not been seen on the car yet**.

## Goal

Record trips the way jconfig does and show them on a two-column card in the fully open drawer:
one trip at a time, map on the left, numbers in two columns on the right, a thin slider at the bottom
that flips between trips, stacked edges left and right for the trips that lie that way, and the trip
being recorded only as a mark in the card header. What jconfig shows (from its screens; its code is
encrypted, so nothing was taken from it) is in [NOTES.md](NOTES.md).

## Where things are

| File | What |
|---|---|
| `trip/Trip.kt` | `Trip`, `GeoPoint`, `Place`, `TripSettings`; JSON; route maths (distance, Douglas–Peucker `simplify`/`simplifyTo`) |
| `trip/TripTracker.kt` | Pure state machine: readings + fixes → trips. Rules in its KDoc |
| `trip/TripStore.kt` | One JSON per trip in `files/trips/`, the open trip in `open.json`, settings in prefs `trips` |
| `trip/TripRecorder.kt` | Android glue (saves a finished trip before dropping `open.json`, adds the end address after): own poll loop (2 s driving / 15 s parked / 10 s idle), passive + 2 s GPS while driving, Geocoder for start/end, `addSamples`/`removeSamples`/`delete`/`endNow` |
| `trip/DemoTrip.kt` | Three made-up trips, flagged `sample` (button in the empty card and in the trips section of the settings screen) |
| `car/CarRepository.kt` | `readTrip()`: ignition, speed, odometer, run distance, run kWh/100 km, fuel used, SoC, fuel %, engine state |
| `ui/TripMap.kt` | `Mercator` maths, `MapTiles` (OpenStreetMap tiles drawn dark, no key; memory + disk cache, one download at a time). CARTO, used first, now needs an API key, `TripMap`, `RouteThumb` |
| `ui/TripsCard.kt` | The card: header mark, card deck (`TripPages` + `StackedCard`: follows the finger, flings like a list, older trips stacked left, newer right), `DateScale` + `TimeScale` (day/week/month ruler under the deck, swells around the selection, drag or tap to scrub), `TripPage` (map, key figures, other figures), `TripSettingsRows` (the trips section of the settings screen), `TripTile` for the half drawer |
| `settings/SettingsStore.kt` | `WidgetType.TRIPS`; off the half drawer by default; `addTrips` appends it to saved open layouts |
| `ui/Drawer.kt` | `span()` = 2 for TRIPS; the trips row is 1.5× as tall as the others; card and tile wired |
| `phone/PhoneState.kt`, `PhoneApi.kt`, `assets/web/app.js` | Phones (LAN and relay): `trip` + `tripsVersion` in the state, `GET /api/trips` (50 newest, read-only), a swipeable trips card on the page |
| tests | `trip/TripTrackerTest.kt`, `trip/TripPathTest.kt`, `ui/TimeScaleTest.kt`, `ui/LayoutLogicTest.kt` (trips migration) |

Strings: `widget_trips*`, `trips_*`, `trip_*` in all four languages.

## How a trip is computed

- Opens when the ignition comes on (`AssistIds.ITEM_POWER_MODE`, `ignitionOn`). Ends after being
  parked for the chosen time (0/5/10/30/60 min, default 10); the ignition back on before that carries
  on the same trip. A silence longer than that (head unit off, app killed) ends it at the last poll.
- Distance: the car's per-ignition counter (`ReadOnlyCounters.distanceAfterRunningKm`), summed from its
  increases across cycles; else the odometer; else the GPS route.
- Driving time counts only while moving; average speed = distance / driving time (matches jconfig).
- Energy is **estimated** (shown with ≈): each ignition cycle's average (`powerAfterRunning`) × its
  distance. Fuel: increases of `ReadOnlyCounters.fuelL`. Engine km: distance while item 74 reads 1.
- Cost: fuel price per L + electricity price per kWh, set in the app's settings, system currency.

## State on the car

- v1 (list layout) was installed and ran: no crash in logcat, sample trips and thumbnails drew, the
  live trip showed "Gravando · 0,0 km" with the ignition on while parked.
- `/sdcard/Download/QuickSettings-0.1.30-trips3.apk` (the current design) was copied but not
  installed or seen.

## Next steps

1. Install trips3 and screenshot the card (`am start -n com.carlosrpg.cherry.quicksettings/.overlay.OpenDrawerActivity`, then `screencap`).
2. Check that dragging the card deck doesn't trigger the open drawer's swipe-to-close; if it does,
   make the pager consume horizontal drags first.
3. Check map tiles load on the car's internet and the deck (peek 22 dp × 2 layers, 9 % shorter per layer, one card per 30 % of a card's width of drag) reads well at 160 dpi.
4. Drive once and compare distance, fuel and consumption against the car's own trip computer. The
   `ReadOnlyCounters` formats are static-analysis only, and item 74 (engine running) is unverified.
5. ~~Energy split like jconfig~~ done: from the charge % (new-energy 10) × capacity, rises sorted by the
   energy-flow mode (new-energy 8), engine km from the same mode. Check on a drive that the flow modes
   match (engine charging 5/11/12, braking 13/16). Old plan, kept for the record: energy split like jconfig (delivered by battery / recovered braking / charged by engine): likely
   from `ID_BATTERY_CURRENT` (204) and `ID_BATTERY_VOLTAGE` (205) in `READONLY_INFO`, produced in native
   code so their encoding is unknown. Add them to jconfig-carbus, log raw values on a drive, decode,
   then integrate power in the tracker and drop the "estimated" mark.
6. README widget table row for Trips; delete this file.

## Not in git

`docs/trip-research/*.png`, `dumpsys-*.txt` and the log hold the owner's real addresses and device
details; they stay local (this repo is public). The Google Maps 26.19.07 APK for the future cluster
patcher is in `../GoogleMaps/apk-26.19.07/`, outside this repo.
