# QuickSettings

A widget drawer that floats over every app on the Jaecoo 7 head unit (Android Automotive 11).
Closed, it is a 6 dp hint on the screen edge. Touch it to open the drawer semi-open: small
square widgets you read at a glance. Open it fully for larger cards and full controls.
English, Brazilian Portuguese, Spanish and French.

The car's own back gesture takes any swipe that starts within 30 px of the left or right screen
edge, so the handle opens on touch. "Touch the edge handle to open" in settings (on by default)
switches to swipe-only. With the info bar on, a pull down just below the car's top bar opens the
full drawer (not over CarPlay: while it is in front the bar and its touch strip are off, so no
CarPlay touch is held and passed on), and **Two-finger swipe down** (off by default) opens it on the car's own
two-finger gesture, with no gesture app needed. A gesture app that launches QuickSettings by
package opens the full drawer too.

Style: **Night Glass**, the approved styleguide.

## Widgets

| Widget | Semi-open | Open |
|---|---|---|
| Media | Album art, play/pause. Press and drag: up/down volume, left/right previous/next | Source (an app, tap to open it, or one of the car's own: Bluetooth, USB, CarPlay, Android Auto, …), title, progress, transport, volume, voice search sent to the app that owns the session |
| Climate | Temperature × fan quadrant. Press and drag moves the marker: up/down temperature, left/right fan, set on release | The seat with wind curls in the temperature's colours over a fan dial that shows the level, temperature and fan sliders set on release, and buttons that follow the car's state: climate on/off, automatic mode, zone sync, air recirculation and A/C. While the zones are split, the passenger temperature takes the top of the passenger-side slider column |
| Car mode | Battery-mode glyph and regen bars. Press and drag: up/down battery mode, left/right regen | Two buttons that show the state as a symbol and step to the next on tap: battery mode (marker with bolt = Initial, light bulb = Smart, charging battery = Forced) and regeneration (a brake disc whose rim lights one, two or three arcs for Low, Medium, High); hold-target slider for Forced |
| Autonomy | Battery ring (outer) and fuel ring (inner), electric km | Electric and fuel range, km and %, total |
| Navigation | Next manoeuvre and distance; with no route, a tap starts a voice destination search | Nav app (tap to open it), next turn, street, ETA, voice destination. With **Navigation on the cluster** on (settings), a route starting in the nav app in front moves it to the instrument cluster, once per route. With **Next turn on the head-up display** on (off by default), the patched Waze's next turn, distances and street go to the head-up display (CarInfo HUD item 200, through jconfig-carbus `HudGuidance`; not yet confirmed on the car) |
| Cluster (open drawer's header) | | Moves the app in front to the instrument cluster and switches the cluster to its navigation view, or brings it back (only on a car with a cluster display; needs the foreground-app grant below). The patched Waze (`com.carlosrpg.waze`) stays on the centre screen, for searching and reports, and a second Waze window shows its map on the cluster; bringing it back closes that window. The patched Google Maps ([maps-cluster-patcher](https://github.com/carlosrpg/maps-cluster-patcher)) does the same; an unpatched Maps is moved whole. With **Waze on both screens** on (settings, needs tap pass-through), that happens each time Waze comes to the front, and when Waze closes the cluster gets its own view back |
| Notifications (open drawer's header) | | A bell with the number waiting. A tap, or a swipe right on the open drawer, slides in a second page with every notification on the car: tap one for its whole text and buttons (a message can also be read aloud, and answered by voice), swipe it away, or clear them all. Starting the car again empties it. See [docs/notifications.md](docs/notifications.md) |
| Assist | Emergency braking, auto hold, lane departure prevention (status) | Same, with On/Off, plus forward collision warning (a tap cycles Off, Near, Standard, Far; Off only below 10 km/h); tap a row to switch it. The car's own rules apply: ignition on, emergency braking only below 10 km/h, and a second tap to turn emergency braking or lane prevention off |
| Trips (**experimental**, off the semi-open drawer by default) | Route glyph and the trip in progress or the last trip's distance | Recorded drives as a deck you swipe or flick (older left, newer right) over a date scale with day, week and month ticks. Each card: the route on the map; electric consumption (kWh/100 km) and fuel economy (km/L) with what was used and its share of an 18.3 kWh battery and a 60 L tank (both set in the **Trips** section of the settings screen; the battery's is then corrected from the car's own last-50-km average once two 50 km stretches in a row driven on the battery alone agree, so the trips come to agree with the car's energy page); time and speed. A trip opens with the ignition and ends after the chosen parking time. While one is recording, the header shows its electric and fuel consumption so far. Trips are kept for 3 months by default (1, 3, 6, 12 months or forever in the settings); a pinned trip is never deleted by age. Electric energy comes from the battery's charge × its capacity: in hundredths of a percent, which the J7 sends though it shows them nowhere, or in whole percents on a car that doesn't. Braking and the engine's charging are the power the car says is going into the battery, split by whether the engine runs; without it, braking is an estimate from the speed lost (a fixed 1,900 kg, 70 % of it reaching the battery). A trip setting also uses the car's Trip B: with it on, the app clears Trip B when each new trip opens (a write to the car's own trip computer, which may reset its fuel and charging totals too). **Every figure that can be had in more than one way is worked out in each, with an estimate of how far off it may be, and the trip shows the surest** ([`Estimates.kt`](app/src/main/java/com/carlosrpg/cherry/quicksettings/trip/Estimates.kt)): the energy by the charge or by Trip B (the car's average leaves out what standing still takes, so on a short trip with the air conditioning on the charge is surer), the litres by the car's counter or its average, and the km the fuel answers for by the engine's km plus what it charged, or by the whole distance less what the battery gave. km/L shows its error when that is 10 % or more (`±26%`) and nothing when it is over 50 %. Trips on the battery alone that stood still little correct the battery capacity in the settings, once they add up to 30 % of charge, counting only what driving took. The app's own figure and the Trip B reading are both kept with the trip. What the car's items were shown to hold, and what is still open, is in [the findings](docs/trip-research/FINDINGS.md). Phones see the same trips (`GET /api/trips`), and `GET /api/trips.csv` gives the whole history as a table, over the internet too ([how](docs/companion-api.md#trips)) |

Media volume: up, down and mute go through `AudioManager.adjustVolume`, the call the
steering-wheel keys end in. The car's audio service moves whichever source is playing by one step
and shows its own volume bar. The level itself can't be read by an app on the car, so there the
drawer shows only + and − (the number appears on a phone-style system and, simulated, in debug
builds).

### Widgets on the instrument cluster

Settings > **Widgets on the cluster** draws small widgets over whatever the cluster's navigation view shows
(Waze, Maps or nothing): the current trip (distance, time, kWh/100 km
and km/L), the car's own averages over the last 50 km, battery mode (with its target when forced) and regeneration as icons, the four driver assists, tyre pressures,
the air conditioning's temperature (both zones when they are apart) and fan level, the weather with the
outside temperature, battery, fuel, total range and the track playing. **Customize** opens a miniature of the cluster to drag them
onto; the cluster follows the finger. Tap one and pull a corner to resize it; with none picked, the slider sizes all of them. The widgets have no background, only an outline and shadow. They are only seen while the cluster is in its navigation view, which **Show on the
cluster** turns on while placing them. The oval drawn there is approximate.

The tyre pressures are read-only item 140: a byte per wheel (front left, front right, rear left, rear right) in steps of
1.373 kPa, 255 for no reading, as the car's own cluster reads them. They show once the sensors wake up, after driving a
little. The per-wheel warning (read-only 95) turns the wheel red. The car sends no tyre temperature. Not yet confirmed on the car.

## How it gets its data

- **Car**: CarInfo items through [jconfig-carbus](https://github.com/carlosrpg/jconfig-carbus), bundled as two
  prebuilt AARs in `app/libs/`: `carbus` (the Kotlin layer) and `vdbus-client` (the vendor client
  classes it talks through). Both must ship: the head unit has no copy of the vendor client that
  an app can load. CarInfo has no subscribe, and values also change from the stock settings, voice
  and buttons, so the app **polls**, on one heartbeat shared by car, media, the cluster sync and
  the Wi-Fi monitor ("Keep watching": the chosen phone connected and Wi-Fi off opens Wi-Fi):
  every 2 s while the drawer is out, a paired phone shows it or the cluster shows widgets (with the ignition on), every 5 s while only the top bar
  or the cluster sync or the monitor needs it, not at all while nothing does, and again right
  after each write.
- **Media**, from two feeds that never overlap:
  - Apps installed on the head unit: the active `MediaSession`, found through the notification
    listener.
  - The car's own sources (Bluetooth audio, USB, CarPlay, Android Auto, the built-in online
    apps): the vendor media service, through jconfig-carbus. These never publish a media
    session. Radio and DAB show only their name for now.

  An app that is playing wins; otherwise the car's current source is shown.
- **Navigation**: the navigation app's turn-by-turn notification (title, text, arrow). When
  an app draws its directions with a layout of its own and leaves the standard fields empty,
  the texts and the arrow are read from that layout.
- **Climate**: temperature and fan move one step per command, on the car's "set" items (HVAC
  76 and 77); the fan is never written on the item it is read from (12), because the car
  answers that by opening its own full-screen climate panel. As a fallback the app still
  watches for the panel's open request for about two seconds after a write and sends the
  panel's close request, unless the panel was already open.

**Always on.** The drawer runs as a foreground service that starts at boot, and again whenever
the app's process starts for any reason. If the process is killed, the system re-binds the
notification listener, which restarts the process and with it the drawer, so this depends on
notification access being granted.

The **Status** panel at the bottom of the settings screen shows, live, whether the car-data
link, the car-media link and notification access are up. Its **Debug log** button prints, as text to
photograph, the navigation state, every notification posted right now and the last ones the
listener was handed. A navigation app that is guiding and has no line there is not posting one.
Its **drawer** section lists the last 40 attempts to open the drawer: each touch on the handle or
the top strip and what came of it, each gesture the car reported (a two-finger swipe the car read
as a pinch or a long press shows up as such), each launch from a gesture app, and when a touch
zone was hidden or briefly untouchable, and why. A touch with no line never reached the app.

Nothing writes to the car on its own, apart from clearing Trip B when a new trip opens if the
trip setting "Use car Trip B" is on. Every other write comes from a tap, a slider release or a
drag release. Regen and battery mode aren't gated on speed: the stock settings app doesn't gate
them either.

## Phone control

Everyone in the car can use the drawer from their phone. Off by default: **Settings → Phones →
Phone control** starts a small web server on the car (`http://<car>:8080`) that answers only
devices on a local network, and only phones someone at the head unit allowed.

1. **Install the phone app.** QS Companion for Android is on the
   [site](https://carlosrpg.github.io/QuickSettings/#phone) and in every
   [release](../../releases) (`QSCompanion-<version>.apk`). On an iPhone, or without the app, the
   phone uses the same page in its browser, and can keep it as an app: **Share → Add to Home
   Screen** in Safari on an iPhone, then pair inside that app with the six-digit code (iOS gives a
   home-screen app its own storage, so a pairing made in Safari does not carry over).
2. **Pair.** Put the phone on the car's Wi-Fi (or the car on the phone's hotspot) and tap **Add
   phone** on the car. It shows a QR code and a six-digit code, both valid for five minutes and
   one attempt. The app finds the car by itself and asks for the code; a browser opens the QR
   code's link. Keep the settings screen open: the car asks **Allow <name>?** there.
3. **Use it.** The page shows the drawer's cards in the open-drawer order, in English,
   Portuguese, Spanish or French, with a status line: connected over Wi-Fi, over the internet, car offline (last
   seen), or no connection. **Remove** on the car takes a phone off at once.

Commands go through the drawer's own calls and gates: ignition and speed rules for driver
assist, and a second tap before emergency braking or lane keeping goes off. A phone counts as
watching while it polls, and the car is then read every 2 s as with the drawer open.

**Over the internet (optional).** `relay/` is a Cloudflare Worker with one Durable Object per car.
The car keeps one outbound WebSocket to it and the relay forwards each phone request; the car still
checks every token. A phone can pair through it too (**Add phone → Internet**), always with the code and the tap on Allow in the car. Through the relay driver assist is
read-only unless **Settings → Phones → Driver assist over the internet** is on (it asks first).
While it is connected, a car with at least one paired phone also leaves the relay a copy of its
page, last state and trips (with the hashes of its phones' tokens), so a paired phone still shows
the car's last figures, consumption and trips when the car is off; removing the last phone makes
the relay drop the copy. The relay holds no shared key: each car proves itself with a random secret of its own, and the
relay binds a car id to the first secret it connects with. So the relay's address ships in the
releases (the repository variable `RELAY_URL`), and the drawer's phone button and the settings show
the page's QR code over the internet. The [site](https://carlosrpg.github.io/QuickSettings/#phone) has a box that opens
it from any browser, by the car's code; the browser remembers the code and the site never sees it. To run your own:

```bash
cd relay
npx wrangler deploy                    # Free plan is enough; prints https://qs-relay.<you>.workers.dev
```

Then set the repository variable `RELAY_URL` to that address (CI builds it in), or build with it in
`local.properties` (`qs.relayUrl=https://qs-relay.<you>.workers.dev`). Nothing is set on the car. Without a relay the drawer's phone button shows
the car's Wi-Fi address instead.

Design, API and what differs from the first draft: [docs/companion-api.md](docs/companion-api.md).

## Install on the car

**From the browser:** open the
[setup page](https://carlosrpg.github.io/QuickSettings/#setup-section)
([em português](https://carlosrpg.github.io/QuickSettings/pt/#setup-section),
[en español](https://carlosrpg.github.io/QuickSettings/es/#setup-section)) in Chrome or Edge, plug the
car in with a data cable and click Connect. **Install latest** installs the newest release on the
car: the page pushes the APK and `docs/car-setup.sh` to `/data/local/tmp` and runs the script. The
car refuses a plain `pm install` from the adb-shell uid, so the script installs the APK through a
`PackageInstaller` session opened by a small embedded helper run with `app_process`, opens the app
and deletes the pushed files (if that session is refused too, it copies the APK to the Download
folder for a file-manager install). Then it shows which of the grants below are missing and applies them
over WebUSB, with the same commands. The page lives in `docs/`; CI deploys it to GitHub Pages
with the released APK under `latest/` (Settings → Pages → Source: GitHub Actions).

**Easy path (Windows):** download `QuickSettings-FirstInstall.zip` from the latest
[release](../../releases), unzip it, enable ADB on the car, connect the cable and double-click
`First-Install.cmd`. It fetches adb if needed, copies the APK to the car's Download folder when
the app is missing (you install it from a file manager there), then applies every grant below
that is still missing. The manual steps follow.

1. Download the signed APK from the latest [release](../../releases) and copy it to a USB stick.
2. Install it on the car with a file manager.
3. Open QuickSettings. Its settings screen lists what is still missing and updates by itself
   as each grant lands.
4. From a PC connected over adb, type the two commands below. The car has no settings page for
   either.
5. Tap **Grant** next to Microphone and allow it (voice search only).

**Draw over other apps** (the drawer itself). Required:

```
adb shell appops set com.carlosrpg.cherry.quicksettings SYSTEM_ALERT_WINDOW allow
```

**Notification access** (media apps and navigation). Required:

```
adb shell cmd notification allow_listener com.carlosrpg.cherry.quicksettings/.nav.QsNotificationListener
```

The app targets the head unit's own Android version (API 30), so there is no "built for an older
version" notice; the cost is that the overlay is no longer granted at install.

**Foreground app** (optional, for "Info bar at the top of the screen"; one of the signals that
tells the bar a full-screen app such as Android Auto is up, so it steps aside. Also how the
drawer's cluster button and "Navigation on the cluster" know the app in front, and how the
steering-wheel buttons switch between media and navigation):

```
adb shell appops set com.carlosrpg.cherry.quicksettings GET_USAGE_STATS allow
```

**Tap pass-through** (optional; needed with "Touch the edge handle to open" turned off, and for
the info bar, whose pull-down zone replays taps and whose full-screen check reads the window
list. Also for the steering-wheel "recent apps" action to open the car's own screen: after the car's
interface restarts that screen stays empty until its button on the bottom bar is pressed, so the app
presses it, once you have tapped it yourself one time to show where it is). The first command appends to the existing list, so the car's own accessibility services
stay on:

```
adb shell 'settings --user current put secure enabled_accessibility_services "$(settings --user current get secure enabled_accessibility_services):com.carlosrpg.cherry.quicksettings/.overlay.TapRelayService"'
adb shell settings --user current put secure accessibility_enabled 1
```

**Wi-Fi and ADB automation, steering-wheel star button** (the star's own action is silenced with it
when its short press has an action; without it the car's settings screen shows for a moment
before yours runs). Also lets the app switch its own accessibility services (the automation and the tap pass-through) on, now and after every
force-stop, which takes them off Android's list:

```
adb shell pm grant com.carlosrpg.cherry.quicksettings android.permission.WRITE_SECURE_SETTINGS
```

Until a permission is granted, the app's settings screen lists it with the same command, and the open
drawer shows a warning that leads to the setup page.

## Build

Requires JDK 21 and the Android SDK (`local.properties` with `sdk.dir`).

```bash
./gradlew app:testDebugUnitTest app:lintDebug app:assembleDebug   # emulator build, in-memory car
./gradlew app:assembleRelease -Pqs.mock=false                       # head-unit build, signed
./gradlew companion:testDebugUnitTest companion:assembleRelease     # QS Companion phone app, signed
```

Versioning follows AABrowser-Motion: CI passes `-PappVersionName`; local builds take the next
patch after the latest `vX.Y.Z` tag with `-dev` (e.g. `0.1.1-dev`), and versionCode is
`major*1000000 + minor*1000 + patch`, so CI and local builds (same key) always install over older
ones. Builds are copied to `app/build/renamedApks/<variant>/QuickSettings-<version>[_debug].apk`.

Release signing reads `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and
`RELEASE_KEY_PASSWORD` from Gradle properties, `local.properties` or the environment.

To update the two bundled AARs from a jconfig-carbus checkout:

```bash
scripts/update-carbus.sh ../jconfig-carbus
```

## CI

`.github/workflows/ci.yml` runs unit tests and lint and builds a signed release APK on every pull
request (signed with a throwaway key) and on `main` (signed with the release key, then published
as a GitHub release). It builds the QS Companion phone app alongside, under the same version, and
the Pages deploy serves both APKs from `latest/` (`QuickSettings.apk`, `QSCompanion.apk`). Secrets: `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`,
`RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`.
