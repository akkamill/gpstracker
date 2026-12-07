# Drivo

[![CI](https://github.com/akkamill/gpstracker/actions/workflows/ci.yml/badge.svg)](https://github.com/akkamill/gpstracker/actions/workflows/ci.yml)

## About

Drivo is an Android app that turns a car's data into a live driving dashboard and a
driving score. It records trips automatically, shows where you lost points, estimates fuel and
money wasted by harsh driving, and compares you with a simulated benchmark driver.

- **Drive**: live speed, speed limit, score and trip status. Read-only.
- **Road reports**: one tap to report an accident, police, a hazard, a jam, a closed road or a
  speed camera; warnings about reports ahead, shared with other drivers through the server.
- **Map**: a street map of the current route with events and reports, or the last trip while parked.
- **Trips**: history with scores, and trip details with events, fuel estimate and tips;
  kept per account and synced with the server.
- **Insights**: your score against a simulated benchmark, and fuel and money estimates.
- **Account**: sign in or create an account with the app's own forms, or continue with
  Google, or try the demo without one; vehicle settings; crash alert demo.
- **Support**: a live chat with the support team, who answer from a web page.

Trips start and end by themselves from the car's data, so there is no start or end button.
The car's data comes from a built-in car simulator, so the app works without a car or GPS,
and demo mode works without the server too. In **Settings → Car data** the phone itself can
take the simulator's place: its GPS and motion sensors then record real drives (see
[Phone as a sensor](#phone-as-a-sensor)). Fuel, money and benchmark values are estimates
and are labelled as such.

<p>
  <img src="docs/screenshots/drive.png" width="23%" alt="Drive: live speed, limit and score">
  <img src="docs/screenshots/reports.png" width="23%" alt="A report on the road: still there?">
  <img src="docs/screenshots/map.png" width="23%" alt="Map with events and road reports">
  <img src="docs/screenshots/trips.png" width="23%" alt="Trip history">
</p>
<p>
  <img src="docs/screenshots/trip-detail.png" width="23%" alt="Trip detail with lost points">
  <img src="docs/screenshots/insights.png" width="23%" alt="Insights against the benchmark">
  <img src="docs/screenshots/support.png" width="23%" alt="Support chat">
  <img src="docs/screenshots/crash-alert.png" width="23%" alt="Crash alert">
</p>

A three-minute walk through the app for a presentation is in [docs/demo-script.md](docs/demo-script.md).

## Tech stack

- Kotlin
- Jetpack Compose and Material 3
- Navigation Compose (type-safe routes)
- ViewModel, StateFlow and coroutines
- Kotlin serialization (navigation routes and JSON models)
- Room (SQLite database) and DataStore (settings files) for saving data on the phone
- Koin for dependency injection
- MapLibre street maps with free vector tiles made from OpenStreetMap data (no key needed; the
  map data credit is behind the (i) button on the map)
- Android location and sensor APIs (GPS, gyroscope, accelerometer), the address lookup
  (geocoder) and a foreground service, for the phone as a sensor
- Server: Ktor, PostgreSQL, Flyway migrations, run with Docker Compose
- Sign-in: OAuth 2.0 and OpenID Connect with Keycloak, working in the background behind the
  app's own screens; AppAuth on the phone; Google through Keycloak; the server accepts only
  tokens signed by Keycloak
- Gradle with a version catalog
- JUnit, coroutine test helpers, Compose UI tests, Room tests on the device and
  PostgreSQL tests in Docker (Testcontainers)
- ktlint, detekt and Kover for code style, code checks and test coverage
- GitHub Actions for continuous integration

## Architecture

```mermaid
flowchart LR
    subgraph phone["Phone: Android app"]
        sim["Simulated car + tracker<br/>(:simulator)"] -- "AVL records" --> tel["Decoding<br/>(:telematics)"]
        sensors["Phone GPS, gyroscope,<br/>accelerometer"] -- "readings" --> tel
        tel -- "samples" --> dom["Driving rules: events, score,<br/>trips, report radar (:domain)"]
        dom --> repo["Repositories<br/>(:app data)"]
        repo --> vm["ViewModels"] --> ui["Compose screens"]
        repo <--> local[("Room + DataStore")]
    end
    subgraph docker["Docker on the computer"]
        server["Ktor server<br/>(:server)"] <--> pg[("PostgreSQL")]
        kc["Keycloak<br/>(sign-in)"] <--> pg
    end
    repo <-- "HTTP: accounts, trips, reports<br/>WebSocket: support chat" --> server
    repo <-- "email + password -> tokens" --> kc
    server -- "public keys,<br/>new users" --> kc
    ui -- "Google's page<br/>(browser tab)" --> google["Google<br/>(optional)"]
    google <-- "Sign in with Google" --> kc
    agent["Support team's<br/>web page"] <-- "WebSocket" --> server
```

The phone works on its own copy of everything, so the app keeps working without the server;
what was not sent yet goes out when the connection is back. The app and the server exchange
the same classes from `:model` as JSON, and the server uses the same rules from `:domain`
(scoring, report lifetimes), so both sides always agree.

**Signing in.** The driver only sees the app's own screens; Keycloak does the work in the
background. Each way in ends with the same two tokens: an access token that works for 15
minutes and is sent with every request to the server, and a refresh token that gets a new
access token without asking again. Neither the app nor the server keeps a password.

| Way in | What happens |
| --- | --- |
| Sign in | The app sends the email and password straight to Keycloak's token endpoint (OAuth 2.0 password grant) and gets the tokens back |
| Create account | The app sends the form to the server, which creates the user in Keycloak through its admin API (with its own client, allowed only to manage users); the app then signs in as above |
| Continue with Google | Google's page opens in a browser tab (Keycloak's own page is skipped with `kc_idp_hint=google`); Google returns the driver through Keycloak with a one-time code, which the app exchanges for tokens with PKCE |
 The server checks each
access token's signature with Keycloak's public key, and that it was issued for this server
and has not expired; a driver's first request creates their account on the server.

```mermaid
flowchart TD
    app[":app"] --> domain[":domain"] & telematics[":telematics"] & simulator[":simulator"]
    server[":server"] --> domain & simulator
    simulator --> telematics & domain
    telematics --> model[":model"] & domain
    domain --> model
```

## Project structure

```
gpstracker/
├── tracing/                Internal logs and traces that follow one sample through all modules
├── model/                  Plain data classes shared by all modules (JSON-ready)
├── telematics/             Vehicle tracker data format (AVL records), the phone's own readings, and their conversion
├── domain/                 Driving rules: events, score, trip detection
├── simulator/              A simulated car with a tracker, driving routes in Kaunas
├── keycloak/               The sign-in realm (app client, demo user) and the setup step (server client, Google)
├── server/                 The project's server (Ktor + PostgreSQL), packed as a Docker image
│   └── src/main/kotlin/.../server/
│       ├── auth/, accounts/ Checks sign-in tokens, links each driver to an account
│       ├── support/        Support chat over WebSockets
│       ├── reports/        Shared road reports
│       ├── trips/          Each driver's trip history
│       └── resources/      Database migrations, the support team's web page
├── app/                    The Android app
│   └── src/main/java/com/example/gpstracker/
│       ├── di/             Koin modules: which object is created where
│       ├── data/
│       │   ├── local/      Room database: tables, queries, saved trip history
│       │   ├── remote/     Calls to the server (Ktor client)
│       │   ├── trips/      Syncs each account's trips with the server
│       │   ├── support/    Support chat connection
│       │   ├── settings/   Settings saved with DataStore
│       │   ├── telematics/ Data sources (simulated car, phone GPS and sensors), map lookups, recording service
│       │   ├── tracing/    Sends traces to Logcat in debug builds
│       │   ├── drive/      Runs the driving rules and prepares data for the screens
│       │   ├── estimate/   Fuel estimate, benchmark, insights
│       │   ├── reports/    Road reports: warnings ahead, saving, sharing, votes
│       │   ├── auth/       Sign-in with Keycloak (AppAuth), token renewal, saved session
│       │   └── fake/       Preview data
│       └── ui/
│           ├── theme/      Colors, fonts, shapes
│           ├── model/      Models the screens display
│           ├── components/ Reusable pieces: gauge, charts, cards, banners
│           ├── navigation/ Routes and bottom bar
│           └── auth, drive, map, trips, tripdetail, insights, settings, support, crash
├── app/schemas/            Exported database schema of every version (for migrations)
├── compose.yaml            Starts PostgreSQL and the server in Docker on this computer
├── config/detekt/          Code check settings
└── docs/                   Screenshots, demo script and font license
```

Dependencies point one way (see the second diagram): `model` uses nothing of ours, and the
driving rules in `domain` never depend on Android, a device format, a screen or the server.
Every module may use `tracing`, which depends on nothing of ours either.

Tracing is for developers only. Each tracker record starts a trace, and every module logs
its step under the same trace ID. In a debug build, open Logcat in Android Studio and
filter on `DM/` (or `DM/domain` for one module). Release builds write no logs.

Each screen has a stateless `Screen` composable, a `Route` that connects it to its
`ViewModel`, and a `ViewModel` that exposes one immutable state. Koin creates the
ViewModels and hands each one what it needs, so tests can pass in fakes instead.

### Saving data on the phone

| What | Where | Notes |
| --- | --- | --- |
| Trip history (route and events) | Room table `trips` and `trip_events` | Kept per account (or demo mode); events are deleted with their trip |
| Road reports | Room table `road_reports` | Expired and voted-away reports are removed |
| Settings and vehicle profile | DataStore file `settings` | |
| Who is signed in | DataStore file `session` | Name, email and the sign-in tokens, never a password; left out of backups |

Demo mode starts with eight weeks of demo trips on the simulator's routes, so Trips and
Insights have something to show; a new account starts empty. A signed-in driver's trips are
also kept on the server, so they follow the account to another phone. The screens work with copies in
memory, and changes are written in the background, so saving never makes the app wait.
When a table changes, the database version goes up and a migration keeps the old data;
every version's schema is saved in `app/schemas`.

### Phone as a sensor

In **Settings → Car data → This phone**, the phone's own GPS and motion sensors replace the
simulated car. The app asks for precise location (and, on Android 13+, for its notification);
while "This phone" is chosen, a **Recording trips** notification shows, and trips keep
recording with the screen off or another app open.

The phone's readings become the same samples a vehicle tracker sends
(`PhoneSampleBuilder` in `:telematics`), so trips, events and the score work unchanged.
A phone can lie anywhere in the car, so nothing depends on how it is held:

| Value | Where it comes from |
| --- | --- |
| Position and speed | GPS, once a second (speed measured by the GPS itself; from the distance between positions if the phone has none) |
| Braking and speeding up | Change of speed between two positions; a change no car can make (a GPS glitch) is ignored |
| Cornering | Speed × turn rate; the turn rate is the gyroscope's rotation around "down" (known from gravity) |
| Possible crash | A knock above about 2 g on the accelerometer while moving above 15 km/h |
| Ignition | A phone cannot tell: a trip starts after 10 seconds of movement and ends after standing still |
| GPS lost | No position for 5 seconds (indoors, a tunnel) |
| Place names | The phone's address lookup, asked ahead along the way (needs the internet) |

Limits, said plainly:

- **No speed limits on real roads yet**, so speeding is not scored with the phone. They could
  come from open map data later.
- **Android only lets the app start recording while it is on screen.** After the phone restarts,
  open the app once; it then records in the background again.
- **Battery:** the GPS runs once a second while "This phone" is chosen. Switch back to
  "Demo car" to stop it.
- Switching between the demo car and the phone drops a trip in progress without saving it,
  because the two clocks and positions do not continue each other.

**Trying it on the emulator:** choose "This phone" and allow location, then send positions with
`adb emu geo fix <longitude> <latitude> <altitude> <satellites> <speed in knots>` once a second,
or play a GPX route in the emulator's **Extended controls → Location → Routes**.

## Run the tests

Unit tests (no device needed):

```bash
./gradlew :tracing:test :model:test :telematics:test :domain:test :simulator:test :server:test :app:testDebugUnitTest
```

The server's database tests start a throwaway PostgreSQL in Docker. Without Docker running
they are skipped; on CI they always run.

UI and database tests (an emulator or a phone must be connected):

```bash
./gradlew connectedDebugAndroidTest
```

## Code quality

The same checks run on GitHub for every push (see the CI badge above).

```bash
./gradlew ktlintCheck      # code style; ./gradlew ktlintFormat fixes most of it
./gradlew detekt           # code smells and complexity
./gradlew koverHtmlReport  # test coverage of the pure-Kotlin modules
./gradlew koverVerify      # fails if that coverage is below 80 %
```

Reports are written to `build/reports/`. Style rules live in `.editorconfig`, code check
rules in `config/detekt/detekt.yml`; both explain each change from the defaults.

## Run the server

The server runs in Docker on your computer: PostgreSQL, Keycloak (sign-in) and the server.
Requirements: Docker Desktop (running) and JDK 17.

```bash
./gradlew :server:installDist      # build the server
docker compose up --build -d       # start PostgreSQL, Keycloak and the server (Keycloak takes ~30 s)
curl http://localhost:8080/health  # {"status":"ok","database":"up"}
docker compose logs -f server      # follow the server's log
docker compose down                # stop; the data stays in the "db-data" volume
```

The app talks to the server at `http://localhost:8080` and to Keycloak at
`http://localhost:8180`. Once per emulator start (or after plugging in a phone), connect the
device's `localhost` to your computer:

```bash
adb reverse tcp:8080 tcp:8080 && adb reverse tcp:8180 tcp:8180
```

This works the same for the emulator and a USB phone. (The emulator's usual address for the
computer, `10.0.2.2`, is a local network address, and Android 17 blocks apps from those without
an extra permission.) To use another server, build with
`./gradlew installDebug -PserverUrl=https://... -PsignInUrl=https://.../realms/drivemetrics`.

Sign in with the demo account `demo@drivemetrics.app` / `demo1234` (it is in Keycloak; the
server gives it eight weeks of demo trips on its first sign-in), create an account in the
app, or choose **Try the demo**, which works without the server.
The passwords in `compose.yaml` are for local development only; to use your own, copy
`.env.example` to `.env` and fill it in (`.env` is not committed). Tables are created and
updated by the numbered scripts in `server/src/main/resources/db/migration` when the server starts.

**Keycloak.** The realm `drivemetrics` is created from `keycloak/drivemetrics-realm.json` on the
first start: the app's client (public, no secret; returns to `com.example.gpstracker:/oauth2redirect`),
the email as the user name, a password rule (8 characters with a digit, not the email) and the
demo user. After every start a setup step (`keycloak/configure.sh`) allows the app's sign-in
form, and creates the server's own client `drivemetrics-server`, which may create users; its
secret is `SIGN_IN_CLIENT_SECRET` in `.env` (a local default otherwise). The admin console is <http://localhost:8180/admin>
(user `admin`, password `local-admin` or `KEYCLOAK_ADMIN_PASSWORD`).

The app used to be called DriveMetrics. Names that only machines use keep the old name, so
existing setups and saved data keep working: the Keycloak realm `drivemetrics` and its clients,
the database names, the phone's database file, the release key's alias and the demo account
`demo@drivemetrics.app`.

**Sign in with Google** (optional). In the Google Cloud console, create an OAuth client of type
*Web application* with the redirect URI
`http://localhost:8180/realms/drivemetrics/broker/google/endpoint`, then put its ID and secret
in `.env` as `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` and run `docker compose up -d`.
The setup step then turns Google sign-in on; with the two values empty it turns it off again.
The name Google shows on its page ("to continue to ...") is the app name on the OAuth
consent screen in the Google Cloud console. The secret stays in `.env`, never in git.

| Endpoint | What it does |
| --- | --- |
| `GET /health` | Is the server up, and can it reach the database? |
| `POST /api/auth/register` | The Create account form: creates the user in Keycloak (409 if the email is taken, 400 if Keycloak refuses the password) |
| `GET /api/me` | The signed-in account; needs `Authorization: Bearer <token>` with a token from Keycloak |
| `WS /api/support/chat` | A driver's support chat (WebSocket); needs the token |
| `WS /api/support/agent?key=...` | The support team's side of every chat; needs the team's key |
| `GET /support` | The support team's web page |
| `GET /api/reports?lat=..&lon=..` | Active road reports within 30 km; also without an account |
| `POST /api/reports` | Shares a road report; needs the token |
| `POST /api/reports/{id}/vote` | Answers "still there?"; each driver counts once |
| `GET /api/trips` | The signed-in driver's trips |
| `PUT /api/trips/{id}` | Saves one trip; sending it again replaces it |

Errors always come back as `{"code": "...", "message": "..."}`, for example `email_taken`.

### Trips per account

Every trip belongs to an account, or to demo mode. When a trip ends while someone is signed in,
it is sent to the server right away; if that fails, it waits on the phone and is sent with the
next sync (every two minutes). Signing in on another phone fetches the account's trips, and the
Trips and Insights screens update by themselves. The demo account (`SEED_DEMO_ACCOUNT=true`)
comes with eight weeks of demo trips.

### Shared road reports

Reports made while signed in go to the server, and every 30 seconds the app fetches the reports
around the car. The server uses the same lifetimes and vote rules as the app (`ReportRules` in
`:domain`), and never tells other drivers who made a report. Warnings never wait for the network:
the app works on its own copy, and without a connection reports and answers wait on the phone
until the next try. In demo mode reports stay on the phone, but other drivers' reports still
arrive. With `SEED_DEMO_REPORTS=true` the server keeps four reports of "other drivers" along
the demo routes, so every demo drive meets some.

### Support chat

Drivers open **Settings → Chat with support** (an account is needed, so the team knows who
writes). The support team opens <http://localhost:8080/support> in a browser and enters the
support key (`local-support-key` locally, `SUPPORT_AGENT_KEY` in `compose.yaml`). They see every
conversation, the ones waiting for an answer marked, and answer in real time; the app shows
whether the team is online.

Both sides talk over a WebSocket with small JSON events such as
`{"type":"send","text":"...","clientId":"..."}` (see `model/.../api/SupportApi.kt`). Messages
are saved in PostgreSQL. A message written without a connection waits on the phone and is
sent when the connection is back; the server stores each message once, even if it arrives twice.

## Run the app

Requirements: Android Studio (or JDK 17 and the Android SDK) and an emulator or a phone.

**Emulator**

1. Open the project in Android Studio and let Gradle sync.
2. Create a device in **Tools → Device Manager** and start it.
3. Choose it in the device dropdown and press **Run**.

**Physical phone**

1. On the phone: **Settings → About phone**, tap **Build number** 7 times, then turn on
   **USB debugging** in **Developer options**.
2. Connect it with a USB cable and accept the debugging prompt on the phone.
3. Check that `adb devices` lists it, then choose it in Android Studio and press **Run**.

**From a terminal** (with a device connected or an emulator running):

```bash
./gradlew installDebug
```

Then open **Drivo**. Choose **Try the demo**, or tap **Sign in** and use
`demo@drivemetrics.app` / `demo1234` (this needs the server and Keycloak
running, see above). A full demo loop takes about three minutes: the car
parks, a trip starts by itself, the car drives and the trip ends by itself.

### Release build

The release build is what you give to other people: it is smaller and faster, has no debug
logs, and is signed with the project's release key.

```bash
./gradlew assembleRelease
```

The APKs are in `app/build/outputs/apk/release/`, one per processor type, because the street
map brings native code for each one:

| File | For |
| --- | --- |
| `app-arm64-v8a-release.apk` | Almost every phone from the last ten years |
| `app-armeabi-v7a-release.apk` | Older 32-bit phones |
| `app-x86_64-release.apk` | The emulator |

Install one with `adb install <file>`, or copy it to the phone and open it there.
A phone that has the debug version must uninstall it first, because the two are signed
with different keys.

**Signing.** The release key is never committed. Copy `keystore.properties.example` to
`keystore.properties` and fill in the path to the key file and its passwords; without it, the
release APKs come out unsigned (as on CI) and cannot be installed. Keep the key file and its
password backed up: an installed app only accepts updates signed with the same key.

**Shrinking.** R8 removes unused code and resources and shortens names, which is why the phone
APK is about 16 MB instead of 55 MB. The libraries bring their own rules for what must be kept;
extra rules for our own code would go in `app/src/main/keepRules/`.
