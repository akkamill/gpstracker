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
To run it, see [Getting started](#getting-started).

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
├── compose.yaml            Starts PostgreSQL, Keycloak and the server in Docker on this computer
├── proxy/                  One address for the server and sign-in (Caddy), for the public tunnel
├── scripts/                start-server (.ps1 Windows, .sh macOS/Linux): runs the server at the public address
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

## Getting started

There are three ways to run Drivo:

| Way | Server | App | Sign in with Google |
| --- | --- | --- | --- |
| [Demo only](#demo-only) | None | Emulator or phone | No (demo mode) |
| [Locally](#run-locally) | Docker on this computer, `http://localhost` | Emulator, or a phone on a USB cable | Only with a `localhost` redirect URI |
| [On a phone, anywhere](#run-on-a-phone-anywhere) | Docker on this computer, reached through a public `https` address | Release APK on any Android phone with internet | Yes |

In every case the server runs on a computer with Docker; nothing is deployed elsewhere.

### Requirements

| For | What |
| --- | --- |
| The server | [Docker Desktop](https://www.docker.com/products/docker-desktop/) (Windows, macOS or Linux), running. The server is built from the source inside Docker (`server/Dockerfile`), so no JDK is needed for it; the first build takes a few minutes |
| Building the app | Android Studio, or JDK 17 and the Android SDK |
| Running the app | An emulator, or an Android phone (Android 7 or newer) |
| A public address | A free [ngrok](https://ngrok.com) account (only for [On a phone, anywhere](#run-on-a-phone-anywhere)) |

**Settings.** The server reads its settings from `.env` in the project folder. Copy
`.env.example` to `.env`; empty values use the local defaults in `compose.yaml`. `.env` holds
secrets and is not committed.

### Demo only

Run the app (step 3 of [Run locally](#run-locally)) and choose **Try the demo**. Demo mode works
without the server: eight weeks of demo trips, the car simulator, the map and reports on the phone.

### Run locally

**1. Start the server**

```bash
docker compose up --build -d       # build the server, start PostgreSQL, Keycloak and the server (Keycloak takes ~30 s)
curl http://localhost:8080/health  # {"status":"ok","database":"up"}
docker compose logs -f server      # follow the server's log
docker compose down                # stop; the data stays in the "db-data" volume
```

**2. Connect the device to it.** The app talks to the server at `http://localhost:8080` and to
Keycloak at `http://localhost:8180`. Once per emulator start (or after plugging in a phone),
connect the device's `localhost` to the computer:

```bash
adb reverse tcp:8080 tcp:8080 && adb reverse tcp:8180 tcp:8180
```

This works the same for the emulator and a USB phone. (The emulator's usual address for the
computer, `10.0.2.2`, is a local network address, and Android 17 blocks apps from those without
an extra permission.)

**3. Run the app**

*Emulator*

1. Open the project in Android Studio and let Gradle sync.
2. Create a device in **Tools → Device Manager** and start it.
3. Choose it in the device dropdown and press **Run**.

*Phone on a USB cable*

1. On the phone: **Settings → About phone**, tap **Build number** 7 times, then turn on
   **USB debugging** in **Developer options**.
2. Connect it with a USB cable and accept the debugging prompt on the phone.
3. Check that `adb devices` lists it, then choose it in Android Studio and press **Run**.

*From a terminal* (with a device connected or an emulator running):

```bash
./gradlew installDebug
```

**4. Sign in.** Open **Drivo** and sign in with the demo account `demo@drivemetrics.app` /
`demo1234` (the server gives it eight weeks of demo trips on its first sign-in), create an
account, or choose **Try the demo**. A full demo loop takes about three minutes: the car parks,
a trip starts by itself, the car drives and the trip ends by itself.

The support team's page is <http://localhost:8080/support> (key `local-support-key`, or
`SUPPORT_AGENT_KEY` in `.env`).

### Run on a phone, anywhere

The server still runs in Docker on this computer, and an ngrok tunnel (also in Docker) gives it
one fixed public address, `https://<name>.ngrok-free.dev`. The release APK is built for that
address, so it works on any Android phone with internet, including **Sign in with Google**.

```mermaid
flowchart LR
    phone["Phone<br/>(release APK)"] -- "https" --> ngrok["ngrok<br/>(public address)"]
    ngrok -- "tunnel" --> proxy
    subgraph computer["This computer (Docker)"]
        proxy["Proxy<br/>(proxy/Caddyfile)"] -- "/realms/..." --> kc["Keycloak"]
        proxy -- "everything else" --> server["Server"] --> pg[("PostgreSQL")]
    end
    phone -- "Sign in with Google" --> google["Google"]
```

The proxy puts the server and Keycloak on one address; Keycloak's admin console is not
reachable through it. The public address is needed for Google too: Google returns users only
to `https` addresses with a real domain, never to a plain `http` address.

**1. ngrok.** Sign up for free at <https://ngrok.com>. In the dashboard, **Domains** shows the
account's free domain (`<name>.ngrok-free.dev`) and **Your Authtoken** the token. Put both in `.env`:

```
PUBLIC_URL=https://<name>.ngrok-free.dev
NGROK_AUTHTOKEN=<token>
```

**2. Google** (optional; in the Google Cloud console, **Google Auth Platform**):

- **Clients**: create an OAuth client of type *Web application* (or open the existing one), add
  the authorized redirect URI `https://<name>.ngrok-free.dev/realms/drivemetrics/broker/google/endpoint`,
  and put its ID and secret in `.env` as `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`.
- **Audience**: **Publish app**, so any Google account may sign in. In testing mode only the
  accounts under **Test users** can. Only the basic scopes (name, email) are used, so publishing
  needs no review.

**3. Start the server**

```powershell
.\scripts\start-server.ps1        # Windows (PowerShell)
```
```bash
./scripts/start-server.sh         # macOS, Linux
```

The script sets `KEYCLOAK_URL` in `.env` to the public address (Keycloak puts it in every
sign-in token, and the server accepts only tokens that carry it), creates a support team key if
there is none, builds and starts everything, and checks the server and Keycloak through the
public address. It prints the support page's address and key. Stop everything with
`docker compose --profile public down`.

**4. Build the APK** for the public address:

```bash
./gradlew assembleRelease -PpublicUrl=https://<name>.ngrok-free.dev
```

or put `publicUrl=https://<name>.ngrok-free.dev` in `local.properties` (not committed) and build
in Android Studio. The phone APK is `app/build/outputs/apk/release/app-arm64-v8a-release.apk`
(see [Release build](#release-build)). To share it, attach it to a GitHub release
(**Releases → Draft a new release**), so it can be downloaded straight on a phone.

**5. Install and sign in on the phone**

1. Download the APK on the phone and open it. Android asks once to allow installing from the
   browser or the Files app: allow it. If an older Drivo is installed, uninstall it first.
2. Open **Drivo** and sign in: **Continue with Google**, the demo account
   `demo@drivemetrics.app` / `demo1234`, or **Create account**.
3. The first time a page of the server opens in the browser (Google sign-in), ngrok shows
   *"You are about to visit ..."*: tap **Visit Site**. It does not come back for 7 days. This
   page belongs to ngrok's free plan; the app's own requests never see it.

The support team's page is `https://<name>.ngrok-free.dev/support`, with the key the script printed.

**Running the server on another computer.** The address belongs to the ngrok account, not to the
computer, so the same APK reaches any computer that runs the script with the same `.env`:

1. Install Docker Desktop and start it.
2. Get the project (`git clone`, or on GitHub **Code → Download ZIP** and unpack it).
3. Copy the `.env` file into the project folder (next to `compose.yaml`). It holds the ngrok and
   Google keys, so copy it privately, never through git.
4. Stop the server on the first computer (`docker compose --profile public down`): one public
   address leads to one computer at a time.
5. Run `.\scripts\start-server.ps1` (Windows) or `./scripts/start-server.sh` (macOS, Linux).

Each computer has its own database, so accounts created on one are not on the other; the demo
account is on both.

**Limits.** The computer must be on, awake and online while the app is used. ngrok's free plan
allows a limited amount of traffic a month. The passwords in `compose.yaml` are local defaults,
and Keycloak's admin console stays reachable only on the computer itself
(<http://localhost:8180/admin>).

### Release build

The release build is what you give to other people: it is smaller and faster, has no debug
logs, and is signed with the project's release key.

```bash
./gradlew assembleRelease                                          # for the local server
./gradlew assembleRelease -PpublicUrl=https://<name>.ngrok-free.dev  # for the public address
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

**Other servers.** To point the app at any other server, build with
`-PserverUrl=https://... -PsignInUrl=https://.../realms/drivemetrics`.

### Troubleshooting

| What you see | What to do |
| --- | --- |
| `docker compose` or the start script fails | Is Docker Desktop running? `docker compose --profile public logs tunnel` shows ngrok's reason, for example a wrong token, or the address already in use on another computer |
| The app cannot reach the local server | Run `adb reverse` again (needed after every emulator start or reconnect) and check `curl http://localhost:8080/health` |
| The app cannot reach the public address | Open `https://<name>.ngrok-free.dev/health` in the phone's browser; it should say `"status":"ok"`. If not, the computer is off, asleep, or the script was not run |
| Google says `redirect_uri_mismatch` | The redirect URI in the Google client is missing or has a typo |
| Google says the app is in testing, or access is blocked | Publish the app under **Audience**, or add that Google account as a test user |
| The app keeps asking to sign in again | The APK was built for another address than `PUBLIC_URL` in `.env` (or than `localhost`) |
| The APK does not install | Uninstall the older Drivo first; it was signed with another key |

## Server

PostgreSQL, Keycloak (sign-in) and the server run in Docker (`compose.yaml`). Tables are created
and updated by the numbered scripts in `server/src/main/resources/db/migration` when the server
starts.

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

**Sign in with Google** (optional). Keycloak signs in with Google for the app, using an OAuth
client of type *Web application* from the Google Cloud console. Its redirect URI is
`<KEYCLOAK_URL>/realms/drivemetrics/broker/google/endpoint`: the public address on a phone
(see [Run on a phone, anywhere](#run-on-a-phone-anywhere)), or
`http://localhost:8180/realms/drivemetrics/broker/google/endpoint` for the local setup. With
`GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET` in `.env`, the setup step turns Google sign-in on
after every start; with the two values empty it turns it off again. The name Google shows on its
page ("to continue to ...") is the app name on the OAuth consent screen. The secret stays in
`.env`, never in git.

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
