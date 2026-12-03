# oura-sync

Use an Oura ring without the Oura app or Oura's cloud. An Android app reads the ring over Bluetooth,
sends the raw data to a server you run, and shows sleep, activity, heart and trend screens computed by that server.

Built on [open_health](https://github.com/Th0rgal/open_health) (ring protocol, decoding and health algorithms).
The server runs a fork of it, [danmazzella/open_health](https://github.com/danmazzella/open_health) (branch `mazzella`),
which adds Readiness and Activity scores, daytime stress, detected activity sessions and Ring 4 SpO2.

<p align="center">
  <img src="docs/screenshots/today.png" width="19%" alt="Today: Readiness, Sleep and Activity scores" />
  <img src="docs/screenshots/sleep.png" width="19%" alt="Sleep: stages through the night" />
  <img src="docs/screenshots/activity.png" width="19%" alt="Activity: steps, calories and movement through the day" />
  <img src="docs/screenshots/heart.png" width="19%" alt="Heart: resting heart rate and HRV against baseline" />
  <img src="docs/screenshots/settings.png" width="19%" alt="Settings: sync, pairing, server URL, upload token and dashboard login" />
</p>

## How it fits together

```
 Oura ring ──BLE──▶ Android app ──HTTPS POST /upload/events──▶ upload server ──▶ oura.db
                     (oura-core, Rust)      (bearer token)       (server/upload.mjs)     │
                                                                                       ▼
            Android app ◀──HTTPS GET /api/summary, /api/hourly-hr── open_health dashboard
             (native screens)          (basic auth)                  (oura dashboard, Rust)
```

### 1. Ring → phone (Bluetooth)

- **Pairing.** The app adopts a factory-reset ring: it scans for the ring, bonds, and writes a new
  32-hex-character auth key (or reuses one you enter). The ring never gives the key back, so the
  app saves it before doing anything else. A self-paired ring records nothing until its sensors are
  switched on, so the app then enables daytime HR, SpO2, resting HR, steps, exercise HR, the PPG
  sampler and ambient light. That last step is the one addition this repo makes to `oura-core`
  (`patches/oura-core.patch`).
- **Sync.** `RingLink.kt` only moves bytes: it holds the GATT connection, passes request frames from
  Rust to the ring, and passes every notification back. Authentication, fetching the ring's event
  log and decoding all happen in open_health's `oura-core` (Rust), compiled for Android and called
  through generated Kotlin bindings (UniFFI). Events land in a SQLite database on the phone, the same
  schema open_health uses everywhere.
- **When.** You can sync from the app at any time, and `SyncWorker` runs a sync plus upload every hour
  in the background. If the ring is out of range or the server can't be reached, it waits for the next run.

### 2. Phone → server (upload)

- After each sync, the app sends every event the server hasn't acknowledged yet (rows with an id
  above the last one uploaded), in gzipped JSON batches of 2,000, with the ring's device info, to
  `POST <server>/upload/events` with `Authorization: Bearer <token>`.
- `server/upload.mjs` (Node, no dependencies) checks the token, validates every field, and inserts
  into open_health's `oura.db` in one transaction with `INSERT OR IGNORE`. Resending a batch is
  harmless, so a lost response or a reinstalled app just resends and duplicates are dropped.

### 3. Server: the backend

The open_health `oura` binary runs as `oura dashboard` on `127.0.0.1:8090`, reading the same `oura.db`.
It turns raw ring events into nights of sleep (stages, HR, HRV, SpO2, temperature), daily activity
(steps, calories, sessions), Sleep/Readiness/Activity scores, daytime stress and long-term trends,
and serves them both as a web dashboard and as JSON (`/api/summary`, `/api/hourly-hr`). All the
computation happens here; the phone only collects and displays.

Both processes run under pm2 (`server/ecosystem.config.cjs`) behind your own HTTPS reverse proxy:
dashboard at `/` (protect it with basic auth), upload server at `/upload/`.

### 4. Server → phone: the front end

- **Android app.** Native Compose screens, Today, Sleep, Activity, Heart and Trends, drawn from the
  dashboard's JSON API with the basic-auth login set in Settings. Charts support touch-and-slide to
  read values, and a Data button shows the numbers as a table. The last summary is cached, so the app
  opens instantly and works offline.
- **Web dashboard.** open_health's own dashboard, at your server's URL in any browser.

## Repo layout

- `android/`: the app (Kotlin, Jetpack Compose, WorkManager). `Ring.kt` handles pairing, sync and upload;
  `RingLink.kt` is the Bluetooth bridge; `data/Api.kt` reads the dashboard API; `ui/` holds the screens.
- `build-core.sh`: builds `oura-core` for Android (arm64) and generates its Kotlin bindings, applying `patches/`.
- `server/upload.mjs`: the upload endpoint.
- `server/ecosystem.config.cjs`: pm2 config for the upload server and the dashboard.
- `server/deploy-open-health.sh`: pulls, builds and restarts open_health on the server over ssh.

## Setup

1. **Server.** Check out the open_health fork and build it (`cargo build --release -p oura-cli`). Create an upload token:
   `openssl rand -hex 32 > ~/.oura-upload-token && chmod 600 ~/.oura-upload-token`. Then
   `OPEN_HEALTH_DIR=/path/to/open_health pm2 start server/ecosystem.config.cjs`
   (upload server on :8091, dashboard on 127.0.0.1:8090). Put both behind an HTTPS reverse proxy as described above.
2. **Core library.** `./build-core.sh /path/to/open_health` (needs Rust, `cargo-ndk` and the Android NDK).
3. **App.** Optionally set your server as the default in `android/local.properties`:
   `ourasync.server=https://oura.example.com`. Build with `cd android && ./gradlew installDebug` (Android 13+).
   In the app's Settings, set the server URL, the upload token and the dashboard login, then pair the ring.
   The ring must be factory-reset before pairing, which removes it from the Oura app.

To deploy open_health updates: `DEPLOY_HOST=user@host ./server/deploy-open-health.sh`
(`OPEN_HEALTH_DIR` defaults to `/opt/code/open_health`).
