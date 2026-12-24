# Waypoint

A personal "better Google Maps" for **multi-stop trips**. It's built from the *Better Google Maps spec v0.7* on open-source components.
- You list the places you want to go, in your order.
- It plans one timeline through them by car, on foot, by bike (preferring bike paths) or by public transport (or **Fastest**, which picks per leg).
- It guides you stop to stop on the phone and in **Android Auto**, with a music shortcut in the navigation screen.

No Google account. The stack: MapLibre + OpenFreeMap tiles, Ferrostar turn-by-turn, Valhalla routing and search from Stadia Maps (the public FOSSGIS server and Photon without a key), TfL in London and Transitous elsewhere for transit.

## What's in this folder

| Module | What it is |
|---|---|
| `trip/` | Pure Kotlin, no Android (spec §3–4). It holds the data model and the planner (one router request per run of same-mode legs, stays, parking, Arrive-by, Fastest with runner-up). It also has the vehicle rule and the Congestion Charge and ULEZ checks. The rest of the module: the self-calibrating drive-time factor, the trip runtime (Auto/Manual stops, skip, re-planning triggers) and the "Open in…" links. |
| `providers/` | HTTP clients behind the `trip` interfaces: Valhalla (Stadia or the public FOSSGIS server), search (Stadia, with Photon as backup), TfL (journeys, live arrivals) and Transitous. |
| `app/` | The Android app: trip builder, search, timeline, navigation, arrival cards, transit companion, music chip, saved trips/places/presets, settings, and Android Auto. |
| `tools/ferrostar-check/` | A Rust check that runs the per-leg routes through Ferrostar's own parser and navigation controller. |

## Install on your phone

You need Android 10 or newer and a computer with [Android Studio](https://developer.android.com/studio).

1. Clone this repo and open the **`waypoint`** folder in Android Studio. Let it sync. It downloads Gradle and the Android SDK pieces it needs.
2. On the phone: Settings → About phone → tap *Build number* 7 times. Then Settings → System → Developer options → turn on *USB debugging*.
3. Plug the phone in, pick it in the device menu and press **Run**. The app is called *Waypoint*. The debug build installs as `app.waypoint.dev`.

From a terminal instead: `./gradlew :app:installPersonalDebug`.

Install from Android Studio or `adb`, not by opening an APK file. Android blocks notification access, which the music controls need, for apps sideloaded from a file. If that already happened: App info → ⋮ → **Allow restricted settings**.

### Your version and the Play Store version

The app builds in two versions from the same code:

| | **personal** (yours) | **play** (Google Play) |
|---|---|---|
| App ID | `app.waypoint` | `app.waypoint.maps` |
| Updates | From GitHub (below) | Through Google Play |
| WhatsApp call audio button and call reports | Yes | No: Play doesn't allow the accessibility service it needs |
| Settings → About → *Get the latest version* | Yes | No: Play doesn't allow apps to update themselves |

Android Studio builds *personal* unless you pick *play* under Build Variants. Every merge into `main` also builds the Play version as `Waypoint-play.aab` on the same GitHub release, ready to upload in the Play Console. It's signed with the same key, which Play uses as your upload key.

### Updates

Every change merged into `main` builds a new APK automatically (`.github/workflows/waypoint-apk.yml`). The newest one is always at:

**https://github.com/Egotauron/Profile/releases/latest/download/Waypoint.apk**

Open that link on your phone, then open the download to update. Settings → About → *Get the latest version* opens the same page.

New versions have to be signed with the same key as the app on your phone, or Android refuses the update. Add that key once, as two repository secrets:
1. On GitHub: **Settings → Secrets and variables → Actions → New repository secret**.
2. Name it `WAYPOINT_KEYSTORE_BASE64`. For the value, paste the contents of the `WAYPOINT_KEYSTORE_BASE64.txt` file you were given (your signing key, base64-encoded).
3. Add a second secret named `WAYPOINT_KEYSTORE_PASSWORD` with the contents of `WAYPOINT_KEYSTORE_PASSWORD.txt`.

Keep a copy of both values somewhere safe, such as a password manager: GitHub won't show a secret again, and if the key is lost, new versions can't update the app (you'd have to uninstall it and start over). Keep them private: anyone with both could sign an app that installs over yours.

Without the secrets, the workflow stops with a message saying it's missing. Pull requests still build and test, and attach the APK to the run.

### Keys

Nobody installing the app needs a key of their own. The keys are built into the app:

- **Stadia Maps** (routing and search). Without a key, routing falls back to the public FOSSGIS Valhalla server and search to Photon's public server, which are fine for testing but not for many users.
- **TfL** (London transit). Without a key, TfL allows 50 requests a minute.

For builds from GitHub, add them once as repository secrets named `STADIA_API_KEY` and `TFL_APP_KEY` (Settings → Secrets and variables → Actions). For builds on your computer, put them in `waypoint/local.properties` (never committed):

```properties
stadia.apiKey=your-stadia-key      # https://client.stadiamaps.com (a paid plan for a public app)
tfl.appKey=your-tfl-app-key        # https://api-portal.tfl.gov.uk
```

Anything published in an app can be pulled out of it, so watch the usage graph in the Stadia dashboard and rotate the key there if it's ever abused. Stadia's terms don't allow putting your own server in front of their API, so the app calls Stadia directly.

In your own build you can still type a different key in **Settings → Advanced**. The Play Store build hides those fields.

A Stadia key also lets the app actually drive around the Congestion Charge zone. The public server rejects polygons that large, so without a key the app shows the charge-zone warning instead.

### Fewer requests

- Search waits for a pause in typing (about a second).
- Recent route responses are remembered on the phone for 10 minutes, so re-planning after an edit, Arrive-by and Fastest don't ask again for legs that didn't change.
- A busy server (HTTP 429, 502–504) or a dropped connection is retried twice, after 0.5 s and 1.5 s (or the server's Retry-After, up to 5 s).
- `TRANSIT_OUTSIDE_LONDON` in `app/build.gradle.kts` turns Transitous off for a build, if ever needed.

### Android Auto

1. On the phone, open Android Auto settings and tap *Version* 10 times to unlock developer settings. Then turn on **Unknown sources**.
2. Connect to the car, or to the [Desktop Head Unit](https://developer.android.com/training/cars/testing/dhu) on a computer.
3. Waypoint appears in the launcher. It lists the trip you planned on the phone plus your saved trips. Pick one → route preview → **Start**.

If a trip is already running when the car connects, the car opens straight on it.

## Using it

- **Build a trip:** add up to 10 stops. Set *How (all legs)* to one mode or to **Fastest** with mode chips (Walk · Bus · Train · Tube · Tram · Cycling · Drive).
  - Each stop can override the mode used to get to it (*To here*).
  - Each stop is **Auto** (the next leg starts after the stay) or **Manual** (waits for *Start next leg*).
  - Drives can go to a car park (*Navigate to car park*). Mark *Park here* / *Lock bike here* to leave the vehicle behind.
- The plan refreshes about a second after you stop editing, with the old one on screen meanwhile. You get one ETA, warnings, and for Fastest legs the runner-up with a one-tap *Use* button. While it's on screen, a *Leave now* plan is kept up to date.
- **Shortest trip** (all legs by car, two or more stops): Waypoint orders the stops for the least driving, by real drive times, finishing where you choose or anywhere. Turning it off brings your own order back.
- Other trips with three or more stops in a roundabout order: Waypoint offers a shorter one (by straight-line distance, keeping the last stop last), with undo.
- **✕** or Back closes the trip; *Undo* brings it back.
- **Start:** turn-by-turn by voice. Music ducks while it speaks.
  - The top bar shows *Stop 2 of 5*, the music chip (tap to open your player; long-press to choose a default one) and ⋯ (*Open in Google Maps / Organic Maps / OsmAnd*, mute, *End trip*).
  - At each stop you get an Auto countdown (*Start now · Pause*) or a Manual card (*Start next leg · Skip next stop*).
- **Changing your mind on the way:** *Add a stop* (map button or ⋯) finds a place (petrol, charging, coffee, toilets and parking on the way are one tap; also in Android Auto, under ⋯) and asks when to go: next, or after any stop still ahead, with the time each adds. ⋯ → *Skip …* drops the stop you're heading to. Only what comes after the change is planned again, and a new way from here starts in the direction you're facing. On a bus or train, the next stop can't be changed until you're off.
- **Transit legs:** you walk to the stop with guidance. The app shows TfL live arrivals while you wait, alerts *Get off at the next stop*, and re-plans if you miss the connection.
- **Your look:** Settings → *Colours and theme* sets the accent (any colour, or your wallpaper's), plain grey, tinted or black backgrounds, and separate colours for the banner, route, position and stops. *Map and buttons* has the day and night maps, sizes, and which buttons the map shows. Text stays readable whatever you pick.
- **Music:** in Settings → *Music*, choose to resume what you last played or play a playlist from your default player. Players that don't let other apps browse them fall back to resuming.
- **ULEZ:** turn off *Meets the ULEZ standards* in Settings → *Routes and stops* if it doesn't; London drives then show a ULEZ warning.
- **Try it at home:** Settings → Advanced → *Simulate driving*. The app then follows each route without moving.

## When things go wrong

- **Android closes the app mid-trip:** the running trip is saved on the phone as it goes (`TripStore`, not backed up). Open Waypoint within 12 hours and it asks whether to carry on, with a new route from where you are. Android Auto lists it too.
- **No connection:** a plan that failed is tried again when you're back online. On the road, a part whose route can't be fetched is retried after 5, 15 and then every 30 seconds, or when you tap *Try now*.
- **No GPS for 12 seconds, or location switched off:** a notice over the map says so.
- **A missed bus or train** is re-planned from the stop you're standing at, at most every two minutes.
- **The timetable service is down:** the leg shows on foot with a warning that says that, not "no transit".

## How it fits together

- **Preview = guidance:**
  1. A run of consecutive drive/walk/cycle legs goes to Valhalla as one request, with each stop as a `break`.
  2. `OsrmSplitter` cuts the response into one route per leg (that leg's steps, annotations and line).
  3. At each leg, that exact route goes to Ferrostar via `Route.fromOsrm`.
  4. Ferrostar asks Valhalla again only when you go off route, using the same costing and options.
- **Live traffic:** none. Drive times are Valhalla × a factor per area (central London / rest of London / elsewhere) × time (weekday peaks / other).
  - Starting factors: ×1.4 / ×1.2 / ×1.0.
  - Every finished drive nudges its factor (exponentially weighted).
  - You can see the factors and reset them in Settings → Advanced.
- **The trip runtime (`TripRuntime`) is plain Kotlin.** `TripSession` (with the `TripSessionService` foreground service) carries out what it decides. Phone and car screens are both views of that one session, so the trip carries on when Android Auto connects or disconnects.

## Tests

```bash
./gradlew :trip:test :providers:test           # unit tests, using recorded real responses
./gradlew :providers:test -Pwaypoint.live=true # also call the real public services
./gradlew :app:testPersonalDebugUnitTest       # renders the screens to app/build/screenshots/
./gradlew :app:lintPersonalDebug :app:assemblePersonalDebug
```

**Simulating a whole trip.** `TripSimulationTest` plans "Saturday in London" with the real services:
- the stops: drive to the Natural History Museum and park, walk to the Royal Albert Hall, bus to the British Museum, bus or tube to the Tower, Fastest to Borough Market, back to the car, drive home
- it then plays the trip forward on a simulated clock through the same runtime the app uses: a Manual stop overstayed, an Auto countdown, running 8 minutes late on the bus, skipping Borough Market, and two drives that tune the drive-time factor

It writes a readable log to `providers/build/simulation/report.txt` and every guided route to `providers/build/simulation/routes/`. To run it:

```bash
./gradlew :providers:test --tests '*TripSimulationTest*' -Pwaypoint.live=true
```

**Ferrostar check (needs Rust).** It runs each guided route through Ferrostar's own parser and navigation controller with a simulated GPS track, using the app's settings:

```bash
cd tools/ferrostar-check
cargo run --release -- ../../providers/build/simulation/routes   # or ../../trip/build/split-legs
```

## Not built yet / known gaps

- **Automated checks don't cover a real phone or car.** They cover the trip logic on a simulated day, guidance in Ferrostar's engine, and the screens rendered on the JVM. The live map, GPS, voice, music, calls and Android Auto need trying on a device.
- **Phase 4 offline mode** (on-device Valhalla + PMTiles regions) isn't built, and nor are iOS/CarPlay.
- **The charge-zone and ULEZ boundaries are hand-drawn.** The charge zone runs just inside the Inner Ring Road (Mon–Fri 07–18; weekends and bank holidays 12–18); the ULEZ uses the rough Greater London outline. One-off bank holidays aren't included; check TfL before relying on it. Driving *around* the charge zone needs a routing server that accepts large polygons, which the public one doesn't.
- **Organic Maps only gets the next stop.** Its link format has no intermediate stops. Google Maps and OsmAnd get them all.
- **Shop and restaurant search is weaker than Google's** (Photon). Star the places you use.
- **One-tap places come from the map tiles** (OpenStreetMap), so opening hours and prices aren't known, and a place can be missing or closed for good.
- **TfL doesn't give positions for intermediate stops.** In London, *get off next stop* fires by distance to your stop rather than by stop count.
- **The APK is large (~80 MB per CPU type)** because code shrinking (R8) is off. It needs keep rules for Ferrostar's native bindings that haven't been tested on a device.

## Data and licences

Waypoint's own code is under the [MIT licence](LICENSE). Every library it uses, and its licence, is listed in the app under Settings → About → Open-source licences.

Map data © OpenStreetMap contributors. Tiles by OpenFreeMap. Routing by Valhalla via Stadia Maps or the FOSSGIS server. Search by Stadia Maps, with Photon (komoot) as backup. Powered by TfL Open Data. Transit outside London from Transitous. Navigation by Ferrostar (BSD-3).
