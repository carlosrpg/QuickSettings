# Phone control (draft v2)

Everyone in the car controls it from their phone: climate, energy, driver assist, media,
navigation. QuickSettings on the head unit is the only thing that talks to the car and the
only thing that decides who may use it. Phones reach it directly on the same Wi-Fi, or through
a small relay on the internet when they can't.

Status: all four steps of section 8 are built: the car's server and page, the relay
(`relay/`), the car's relay connection with the internet assist setting, and the Android app
(`companion/`). Where the build differs from the draft below, section 9 says how.

## 1. Pieces

```
 same Wi-Fi (works with no signal)        anywhere with internet
 ┌─────────────┐                          ┌─────────────┐
 │ companion   │──http, direct──┐         │ companion   │──https──┐
 │ app         │                │         │ app or page │         │
 └─────────────┘                ▼         └─────────────┘         ▼
                    ┌───────────────────────┐            ┌──────────────────┐
                    │ QuickSettings (car)   │◄──outbound──│ relay            │
                    │  PhoneServer :8080    │  WebSocket  │ Cloudflare Worker│
                    │  page in assets/web/  │             │ 1 Durable Object │
                    │  paired phones list   │             │ per car          │
                    └───────────────────────┘             └──────────────────┘
```

| Piece | What it is |
|---|---|
| **Page** | Plain HTML/CSS/JS drawer in `app/src/main/assets/web/`, English and pt-BR. Served by the car on the LAN and by the relay over https, same files. |
| **PhoneServer** | Small HTTP/1.1 server on `java.net.ServerSocket` inside `OverlayService`, port 8080, Wi-Fi interface only. No new dependency. |
| **Relay** | Cloudflare Worker + one Durable Object per car (`relay/` in this repo). Forwards state and commands by car id. Stores nothing but the car's last state and when it was last seen. |
| **Companion app** | An Android WebView wrapper around the page (iOS dropped for now; an iPhone uses the page in its browser). It adds what a browser can't: finding the car on the LAN, plain-http access to it, and switching between LAN and relay. |

## 2. Reaching the car, and showing whether it can be reached

The app tries, in order, and re-checks every 10 s and whenever the phone's network changes:

1. **Direct:** the car's last LAN address, then an mDNS lookup of `_qscar._tcp` (Android
   `NsdManager`). `GET http://<car>:8080/api/ping` with a 1.5 s timeout.
2. **Relay:** `GET https://<relay>/c/<carId>/api/ping`, which answers for the car from the
   relay's side (below).

Status shown at the top of the page, always visible:

| Status | When | Controls |
|---|---|---|
| **Connected · Wi-Fi** | direct ping answered | all the phone is allowed |
| **Connected · Internet** | relay answered and says the car is online | all allowed, minus driver assist unless the car allows it (section 4) |
| **Car offline** · "last seen 14 min ago" | relay answered, car not connected to it | greyed out; the last state is shown with its time |
| **No connection** | neither answered (phone offline, wrong network) | greyed out; last state shown with its time |

How the relay knows the car is online: the car keeps one WebSocket to its Durable Object and
pings it every 30 s. Pings use the hibernation auto-response, so they cost nothing and don't
wake the object; the object reads the last ping time (`getWebSocketAutoResponseTimestamp`) and
counts the car offline after 75 s without one, or at once when the socket closes.

The car reconnects to the relay with backoff (2 s doubling to 5 min) and immediately when
Android reports the network back.

Only the LAN works without internet; the companion app keeps working on a trip with no signal,
a browser on the relay page does not.

## 3. Pairing: the car accepts and removes phones

0. **Settings → Phones → Phone control** turns the server on (off by default: it opens port
   8080 on the car's network). Only local addresses (private ranges, link-local, loopback) are
   served.
1. **Car → Settings → Phones → Add phone** shows a QR code:
   `https://<relay>/pair#car=<carId>&code=<one-time code>&lan=<ip>:8080` (code valid 5 min,
   one use). Without a relay configured the QR holds the LAN address only:
   `http://<ip>:8080/#pair=<code>`. The Allow prompt shows on that same settings screen, so keep
   it open until the phone is added.
2. **Phone scans it.** The companion app opens the pairing screen; a phone without the app
   opens the page in its browser. The phone sends `{code, name: "Ana's iPhone"}` over the LAN if
   it can, otherwise through the relay.
3. **The head unit asks "Allow Ana's iPhone?"**. Only someone in the car can say yes.
4. **The car issues that phone a random 32-byte token**, stores its hash with the name and date,
   and returns it. The app keeps it in the Android Keystore, the page in `localStorage`.
5. Every request carries `Authorization: Bearer <token>`, on both paths. **The car checks it**;
   the relay only forwards. Unknown or removed token: HTTP 401, the page shows "This phone was
   removed from the car" and offers to pair again.
6. **Settings → Phones** lists each phone (name, added, last used, Wi-Fi or Internet) with
   **Remove**, effective at once on both paths.

TLS ends at Cloudflare, so the relay could read state and commands. Acceptable for now;
end-to-end encryption with a key carried in the QR code can be added later without changing
the pairing flow.

## 4. Driver assist over the internet: off unless the car allows it

Over the relay the car cannot know whether the person is in it. So:

- Settings → Phones → **Allow driver-assist changes over the internet**, **off by default**.
- While off, `assist.toggle` and `assist.cycleCollisionWarning` arriving through the relay are
  rejected `REMOTE_DISABLED`; the page shows those rows read-only with "Only on the car's Wi-Fi".
  On the LAN they work as in the drawer.
- Turning it on shows, on the head unit:

  > **Allow driver assist from anywhere?**
  > Paired phones will be able to switch emergency braking, lane keeping, auto hold and
  > collision warning from outside the car, over the internet, while someone else is driving.
  > The car still refuses emergency braking above 10 km/h and still asks before a safety
  > function goes off, but the person changing it may not see the road or know the car is
  > moving. Anyone holding a paired phone can do this.
  > [Cancel] [Allow]

  The default button is Cancel. Turning it off needs no confirmation.
- Every other action (climate, energy, media, navigation) works over the relay for any paired
  phone.

The car's own gates apply on both paths, against a fresh read: ignition on, emergency braking
below 10 km/h, `confirm: true` before AEB or lane keeping goes off.

## 5. API

Same on the LAN (`http://<car>:8080/api/...`) and through the relay
(`https://<relay>/c/<carId>/api/...`). JSON throughout.

| Route | Auth | Purpose |
|---|---|---|
| `GET /api/ping` | none | `{carId, online, lastSeenMs, path: "lan"\|"relay"}`; the relay adds `kept` (section 9) |
| `POST /api/pair` | pairing code | `{code, name}` → waits for Allow on the car → `{token}` or 403 |
| `GET /api/state` | token | the state below |
| `POST /api/cmd` | token | `{action, args}` → `{ok}` or `{ok:false, blocked}` |
| `GET /api/trips`, `GET /api/trips.csv` | token | the recorded trips, below |
| `GET /img/<key>` | token, or `?t=<token>` (an `<img>` can't send a header) | cover, app icon or turn arrow, cached a day |

The page polls `/api/state` every 2 s while visible and stops when hidden. Through the relay it
gets the Durable Object's copy, which the car refreshes **only while a phone is watching**
(the object tells the car the viewer count) and **only when something changed**; the page
moves the progress bar itself from `positionAtMs`.

### State

```jsonc
{
  "connected": true,                     // car service bound; false = every car value is null
  "path": "relay", "asOfMs": 1732190000000,
  "permissions": {"assist": false},      // what this phone may change on this path
  "layout": {"open": ["MEDIA", "CLIMATE", "CAR_MODE", "ASSIST"], "side": "LEFT"},
  "car": {
    "speedKmh": 0,
    "climate": {
      "on": true, "ac": true, "auto": false, "recirculation": false,
      "sync": false, "driverTempC": 22, "passengerTempC": 20, "fanLevel": 3, "outsideTempC": 14,
      "applying": {"driverTempC": null, "passengerTempC": null, "fanLevel": null}
    },
    "energy": {
      "batterySoc": 72, "fuelPercent": 45, "electricRangeKm": 58, "fuelRangeKm": 554,
      "chargeLimit": 90, "regen": "MEDIUM", "batteryMode": "SMART", "holdTarget": 50
    },
    "assist": {"aeb": true, "autoHold": true, "laneKeep": false, "collisionWarning": "STANDARD"}
  },
  "media": {
    "source": "app", "appLabel": "Spotify", "appIcon": "/img/a1b2", "title": "…", "artist": "…",
    "art": "/img/c3d4", "playing": true, "positionMs": 61000, "positionAtMs": 1732190000000,
    "durationMs": 215000,
    "volume": {"media": {"value": 12, "max": 39}, "navigation": {"value": 20, "max": 39}},
    "recent": [{"packageName": "…", "label": "…", "icon": "/img/e5f6"}]
  },
  "nav": {"appLabel": "Waze", "title": "350 m", "text": "Turn right onto …", "subText": "12:41", "maneuver": "/img/…"},
  "cluster": {"navOnCluster": false},
  "weather": {"tempC": 18, "kind": "CLOUDY", "isDay": true, "place": "…", "daily": [{"date": "2026-11-21", "minC": 12, "maxC": 21, "kind": "RAIN"}]},
  "trip": {"startMs": 1732190000000, "distanceKm": 12.4, "parked": false},  // the trip being recorded, or null
  "tripsVersion": "12:1732100000000:11"  // changes whenever the list of trips does
}
```

### Trips

`GET /api/trips` (paired phone, both paths, read-only): the 50 newest recorded trips, newest first,
with routes thinned to about 60 points. The page fetches it again when the state's `tripsVersion`
changes. Shares of the battery and tank are the trip's kWh and litres over the capacities set on
the car (18.3 kWh and 60 L by default), else the drop in the car's gauges; negative battery means it
ended with more charge than it started with. Electric energy comes from the battery's charge times
its capacity: `energyKwh` is the drops less the rises that are the trip's (a plug's rise is not
counted). `regenKwh` is what braking put back and `engineChargeKwh` what the engine did, by the power going into
the battery (or, without it, by the speed lost and the rises in charge), and `batteryOutKwh` the three added up. With no charge readings `energyKwh` is the car's
average consumption times the distance, and `energyEstimated` is true. `checks` (experimental, null when nothing was read) holds the same
figures worked out from items the car sends but shows nowhere, beside the usual ones: `wholeKwh`
and `fineKwh` for the energy with `energyBy` saying which `energyKwh` is, `speedRegenKwh` and
`carRegenKwh` for braking with `regenBy`, and `fine` / `recovery` saying how the items behaved. The
10 newest trips also carry `rows` (those items about once a minute: seconds, charge, speed, flow
mode, then each item's values) and `changed` (every item that differed between the first reading of
them all in the trip and the latest).

With the trip setting "Use car Trip B" on, each trip also keeps what the car's Trip B read over it:
`tripBKm` and `tripBKwhPer100`, with `tripBNote` saying `used`, or why not (`charge is surer`: it agrees, but the
charge is off by less, as on a short trip or one with long stops, which the car's average leaves out; `distance differs`: Trip B
did not count this trip alone; `charge differs`: further from the charge than both may be off; `no average`; `too short`;
`not cleared for this trip`; `waiting for the clear`; `reset during the trip`). When used, `energyByTripB` is true and `energyKwh`
is Trip B's average over the trip's distance plus what standing still took; `appKwh` is always the app's own figure from the battery's
charge. Trips on the battery alone that stood still little also correct the capacity that figure uses, each time they add up to 30 % of charge.
`kwhPer100` is over the whole distance when the note is `used` or `charge is surer`; otherwise it is what 100 km on the battery took, with what
the engine charged counted as used.
What the car's items were shown to hold is in [the findings](trip-research/FINDINGS.md).

`energyErrorKwh` is how far off `energyKwh` may be (about one standard deviation) and `energyBy` where it comes from (`tripB`, `battery`,
`estimate`). `kmPerL` is `fuelKm`, the km the fuel answers for, over the litres; `fuelKmBy` says how those km were had: `engine` (the
engine's km and those its charge is good for) or `net` (the whole distance less what the battery gave), whichever is off by less.
`kmPerLError` is its error, `kmPerLErrorPct` the same in % when it is 10 or more; `kmPerL` is null when it is over 50 %.
`engineNetKwh` is what the battery gained while the engine ran, by its charge, and `tripBEngineNetKwh` the same by Trip B.
`standingKwh` was used standing still with the engine off, and `plugged` says a plug charged the battery during the trip (left out).

`GET /api/trips.csv` (same access) is the whole history for a spreadsheet or a script: up to 1000
trips, newest first, one line each, times in UTC, no route or address, made-up trips left out.
`appKwh`/`appKwhPer100` and `tripBKwh`/`tripBKwhPer100` stand side by side, both per 100 km of the whole
distance; `energyBy` says which one the trip shows (`tripB`, `battery`, or `estimate`). The two differ by
what standing still took (`standingKwh`, not in Trip B) and by the battery capacity not being exact, which is what the app corrects. The relay keeps a copy, so it
also answers with the car off. A script pairs like a phone, once, with the six-digit code from
**Add phone** and a tap on Allow in the car, and keeps the token:

```bash
CAR=https://<relay>/c/<carId>     # or http://<car>:8080 on its Wi-Fi
curl -X POST $CAR/api/pair -H 'Content-Type: application/json' -d '{"code":"123456","name":"History"}'
curl $CAR/api/trips.csv -H "Authorization: Bearer <token>" -o trips.csv
```

The token is a phone's: it can also send commands, so keep it private; **Remove** on the car ends it.

```jsonc
{
  "currency": "BRL", "settings": {"tankL": 60, "batteryKwh": 18.3},
  "trips": [{
    "id": 1732100000000, "startMs": 1732100000000, "endMs": 1732103600000,
    "distanceKm": 42.1, "drivingMs": 3000000, "avgSpeedKmh": 50, "maxSpeedKmh": 110,
    "energyKwh": 5.9, "energyEstimated": false, "kwhPer100": 14.0, "fuelL": 1.2, "kmPerL": 11.6,
    "energyBy": "tripB", "energyErrorKwh": 0.16, "standingKwh": 0.1, "plugged": false,
    "kmPerLError": 0.6, "kmPerLErrorPct": null, "fuelKm": 13.9, "fuelKmBy": "engine",
    "energyByTripB": true, "appKwh": 6.1, "tripBKm": 42.0, "tripBKwhPer100": 14.0, "tripBNote": "used",
    "batteryOutKwh": 7.3, "regenKwh": 1.1, "engineChargeKwh": 0.3,  // null on estimated trips
    "batteryUsedPct": 32, "tankUsedPct": 2, "socStart": 80, "socEnd": 48, "electricKm": 30.0, "engineKm": 12.1,
    "cost": 12.5, "from": "Home Avenue, 12", "to": "Office Road, 300", "sample": false,
    "checks": {"energyBy": "whole", "wholeKwh": 5.9, "fineKwh": null, "fine": "no two-value reading",
               "regenBy": "speed", "speedRegenKwh": 1.1, "carRegenKwh": null, "recovery": "always 0",
               "rows": ["0;80;0;2;0|0|0.0|0|0|255.255.0.0|255"], "changed": "R71:0.0.48.57>0.0.48.99"},
    "path": [[-23.55, -46.63], [-23.56, -46.64]]
  }]
}
```

### Commands

Each maps to one call the drawer already makes; the server adds nothing between them.

| `action` | `args` | Calls | Gates (on the car) |
|---|---|---|---|
| `climate.setDriverTemp` | `c` 16..30 | `CarRepository.setCabinTemp` | none (stepped, debounced) |
| `climate.setPassengerTemp` | `c` 16..30 | `setPassengerTemp` | `NOT_SPLIT` while synced |
| `climate.setFan` | `level` 1..10 | `setFan` | none |
| `climate.toggle` | `switch`: `POWER` `AC` `AUTO` `RECIRCULATION` `SYNC` | `toggleClimate` | none |
| `energy.setRegen` | `level`: `LOW` `MEDIUM` `HIGH` | `setRegen` | none |
| `energy.setBatteryMode` | `mode`: `INITIAL` `SMART` `FORCED` | `setBatteryMode` | none |
| `energy.setHoldTarget` | `percent` 30..80 | `setHoldTarget` | none |
| `assist.toggle` | `assist`: `AEB` `AUTO_HOLD` `LANE`, `confirm` | `toggleAssist` | relay: section 4; ignition; AEB < 10 km/h; `confirm` to switch AEB/LANE off |
| `assist.cycleCollisionWarning` | | `cycleCollisionWarning` | relay: section 4; ignition; to/from Off < 10 km/h |
| `media.playPause` / `next` / `previous` | | `MediaRepository` | none |
| `media.playRecent` | `packageName` from `recent` | `playApp` | must be in `recent` |
| `media.search` | `query` | `playFromSearch` | none (phone dictation) |
| `media.setVolume` | `channel`: `MEDIA` `NAVIGATION`, `value` | `moveLevel` | clamped |
| `media.toggleMute` | | `toggleMute` | none |
| `nav.search` | `query` | `NavStore.searchDestination` | none |
| `nav.toggleCluster` | | `DrawerActions.toggleNavOnCluster` | none |
| `app.bringToFront` | `which`: `MEDIA` `NAV` | `openMediaApp` / `openNavApp` | none |

Not offered: opening or closing the drawer, Settings, the EngMode automation.

`blocked`: `IGNITION_OFF`, `TOO_FAST`, `UNAVAILABLE` (the car's `AssistBlock`, or the app refused
the search / open), `NEEDS_CONFIRM`, `NOT_SPLIT`, `NOT_CONNECTED`, `REMOTE_DISABLED`, `BAD_ARGS`,
`UNKNOWN_ACTION`, `RATE_LIMIT` (HTTP 429), `CAR_OFFLINE` (relay, car not connected).
`ok: true` means sent, not done; the next state is the truth. 10 commands/s per phone, then 429.
Commands from several phones go through the same steppers: two people dragging the temperature
move one target.

## 6. Relay, cost and several cars

- One Worker, one Durable Object per car id (random, made on the car's first start). Cars
  never see each other's traffic; each car keeps its own phone list.
- The car opens its relay connection with a **relay key** (a Worker secret) entered in
  Settings with the relay URL. An APK without them, anyone else's install of this public repo,
  stays LAN-only and never touches your quota. Later, a "Deploy to Cloudflare" button can let
  other owners run their own relay.
- Free plan (per account, per day): 100,000 Worker requests, 100,000 Durable Object requests,
  13,000 GB-s. Incoming WebSocket messages count 20:1, outgoing and pings are free, idle
  hibernating objects cost no compute. Estimate: about 200 requests and 2 GB-s per car per two
  hours of viewing, so roughly 2% of the free tier for ten cars. Limits fail hard until
  00:00 UTC; the paid plan ($5/month) is the way out if that ever matters.
- The relay must stay hibernatable: Hibernation API WebSockets, no timers, no pending fetches.

## 7. Testing

- **Car side:** JVM tests start `PhoneServer` on a free port over `MockCarBus`: state JSON,
  commands reaching the mock, pairing (allow, deny, expired code), 401 after removal,
  `REMOTE_DISABLED` for relay assist commands.
- **Emulator:** `adb forward tcp:8080 tcp:8080`, then `http://localhost:8080` in a desktop
  browser or `curl`.
- **Relay:** `wrangler dev` locally with the emulator connecting to it; unit tests with
  Vitest and the Workers pool.
- **Apps:** the page is the same, so only discovery and LAN/relay switching need testing on
  devices.

## 8. Order of work

1. `PhoneServer`, state mapper, command table, pairing, Settings → Phones (LAN only). Usable
   from a desktop browser against the emulator.
2. The page in `assets/web/`, including the status bar of section 2.
3. The relay (`relay/`), the car's relay connection, the assist toggle and its confirmation.
4. The Android WebView wrapper with LAN discovery. (iOS: not planned for now.)

## 9. As built (differences from the draft)

- **The relay forwards every request to the car** instead of keeping a copy of the state: the
  Durable Object sends each phone request (`{id, method, path, query, authorization, body}`)
  down the car's WebSocket and returns the car's answer (`{id, status, type, cache, body}`,
  body base64). The page, `/img` and the API all come from the car, so there is one copy of the
  page. A request waits at most 15 s; with no car connected the relay answers
  `503 {blocked: "CAR_OFFLINE", lastSeenMs}` at once. `api/ping` is answered by the relay.
- **No shared relay key.** The relay address comes from the build (`qs.relayUrl` in
  `local.properties`, `-P`, or CI's `RELAY_URL` repository variable, passed as `QS_RELAY_URL`);
  nothing is set on the car. Each car opens its WebSocket with its own random secret (`x-car-secret`,
  kept with the car id); the car's Durable Object stores the SHA-256 of the first secret a car id
  connects with and refuses any other after that. A build without an address starts LAN-only.
- **The car's WebSocket client** is a small RFC 6455 client on `SSLSocket` (`RelayClient`), with
  the host name checked explicitly. It pings with the text `ping` every 30 s (the object's
  auto-response answers `pong` without waking up) and treats 75 s of silence as a dead link.
- **Pairing works on both paths.** The QR code holds the LAN form `http://<ip>:8080/#pair=<code>`
  by default; with the relay connected, Add phone offers an **Internet** form,
  `https://<relay>/c/<carId>/#pair=<code>`, for a browser that should keep working away from the
  car (its token belongs to the address it paired on). Under the QR the car shows a **six-digit
  PIN** for the same pairing, which the app or the page types instead of scanning. A code takes
  one attempt, right or wrong, so the PIN can't be guessed by trying, and someone in the car still
  taps Allow. The relay waits 70 s for a pairing answer (15 s for anything else).
- **Installable page.** The page carries a web app manifest and icons: Add to Home Screen on iOS
  opens it as an app. iOS gives that app its own storage, so pair inside it with the PIN.
  Settings → Phones shows the page's internet address with a QR code. The drawer's phone button
  shows that QR code only while the car is connected to the relay (the relay has no page of its
  own), and the car's Wi-Fi address otherwise.
- **Discovery** is the last address, then a scan of the phone's Wi-Fi and hotspot /24 networks
  (`GET /api/ping`, 64 at a time), then the relay, only while its ping says the car is online. A
  page that fails to load is dropped and loaded again at the next check (10 s). No mDNS.
- **Releases built by CI carry the relay address** (repository variable `RELAY_URL`) in both apps
  from v0.1.25; no key. A phone app built without it never tries the relay, so a phone that
  installed QS Companion before v0.1.25 works only on the Wi-Fi until it is updated (its pairing
  and car id stay). The phone app ships with every release and on the Pages site
  (`latest/QSCompanion.apk`).
- **The relay takes the newest car socket.** One the car replaced can stay listed until its close
  completes, which takes long when the car dropped off the network without closing it.
- **The relay keeps a copy for the car's phones.** While it is connected, a car with at least one
  paired phone sends the relay, besides the answers, messages of its own: `{keep: <path>, type,
  open, body}` (body base64) for the page's files (`open`: served without a token, like on the car),
  `/api/state`, `/api/trips` and `/api/trips.csv`, then `{phones: [<SHA-256 of each token>]}` (`RelayCopy`). It sends
  them on connecting, when a phone is added or removed, when a trip parks or is saved, and every
  minute, and only what changed; a new connection sends everything again. With the car away (or
  not answering in time) the relay answers a GET it holds a copy of with that copy and
  `x-qs-kept: <lastSeenMs>`, after checking the token against the hashes, since the car isn't there
  to check it; anything else is `CAR_OFFLINE` as before. `api/ping` says `kept: true` while there is
  a copy, and the app then opens the relay page with the car away. The page shows the copy greyed
  out with "Car offline · last seen", media not playing, no pictures (the relay keeps none), and the
  trips card as readable as ever. In the copy, `trip` is the trip in progress in full (the fields of
  a trip in `/api/trips`, plus `parked`), because it is only saved as a trip once the car has stayed
  parked for the chosen time, often after the head unit went off; the page shows it as the newest
  trip. An empty phone list makes the relay delete the copy, so a car with no phone keeps nothing
  there. A phone removed while the car is away can read the copy until the car next connects. At
  most 24 files of 512 KiB (base64) and 32 phones per car. Unlike the forwarded traffic, this copy
  (last state, routes, addresses) stays stored at Cloudflare.
- **Page language** follows the phone; `?lang=en`, `?lang=pt`, `?lang=es` or `?lang=fr` overrides it.
- **The app keeps the token** (`window.QsApp.getToken/setToken`) since the page's origin changes
  between the LAN address and the relay; a browser keeps it in `localStorage`.
