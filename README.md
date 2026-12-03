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

You need a server that's always on (anything that runs Rust and Node: a Mac mini, a Linux box, a VPS),
a domain or hostname with HTTPS pointing at it, an arm64 Android phone on Android 13 or newer, and a Mac
to build the app's native library (`build-core.sh` uses macOS `sed` and a `.dylib`).

### 1. Backend (on the server)

Prerequisites: [Rust](https://rustup.rs), Node 22.13 or newer (the upload server uses the built-in
`node:sqlite`), and pm2 (`npm install -g pm2`).

```sh
# open_health fork: ring decoding, scores and the dashboard
git clone -b mazzella https://github.com/danmazzella/open_health.git /opt/code/open_health
cd /opt/code/open_health && cargo build --release -p oura-cli

# this repo: the upload server
git clone https://github.com/danmazzella/oura-sync.git /opt/code/oura-sync

# shared secret the phone sends with each upload (keep it, you'll paste it into the app)
openssl rand -hex 32 > ~/.oura-upload-token && chmod 600 ~/.oura-upload-token && cat ~/.oura-upload-token

# start the upload server (:8091) and the dashboard (127.0.0.1:8090)
OPEN_HEALTH_DIR=/opt/code/open_health pm2 start /opt/code/oura-sync/server/ecosystem.config.cjs
pm2 save && pm2 startup   # restart both after a reboot
```

The upload server creates `data/oura.db` inside the open_health checkout on first start.

**Reverse proxy.** Serve both over HTTPS on one hostname: the dashboard at `/` behind a basic-auth login,
and the upload server at `/upload/` (the prefix is stripped; it has its own token). An nginx example:

```nginx
server {
    listen 443 ssl;
    server_name oura.example.com;
    # ssl_certificate ... (e.g. from certbot)

    location /upload/ {
        proxy_pass http://127.0.0.1:8091/;
        client_max_body_size 32m;
    }
    location / {
        auth_basic "oura";
        auth_basic_user_file /etc/nginx/oura.htpasswd;   # htpasswd -c /etc/nginx/oura.htpasswd <user>
        proxy_pass http://127.0.0.1:8090;
        proxy_read_timeout 120s;   # the first summary after new data can take a while
    }
}
```

**Check it.** `https://oura.example.com/` should ask for the login and then show the dashboard (empty
until the first upload). `curl -X POST https://oura.example.com/upload/events` should return
`{"error":"unauthorized"}`. To run the upload server's tests: `OURA_BIN=/opt/code/open_health/target/release/oura node --test server/test.mjs`.

**Optional.** For Oura's own sleep and activity models in the dashboard, see open_health's
[dashboard guide](https://github.com/danmazzella/open_health/blob/mazzella/dashboard/README.md).

**Updates.** From your own machine: `DEPLOY_HOST=user@host ./server/deploy-open-health.sh`
pulls, rebuilds and restarts open_health (`OPEN_HEALTH_DIR` defaults to `/opt/code/open_health`).

### 2. Android app (on a Mac)

Prerequisites: Android Studio (or the Android SDK) with NDK `27.1.12297006`, Rust, the Android target and `cargo-ndk`:

```sh
rustup target add aarch64-linux-android
cargo install cargo-ndk
export ANDROID_HOME=~/Library/Android/sdk
```

Build the native library and its Kotlin bindings from an open_health checkout (the fork, or upstream
plus `patches/`, which the script applies and then reverts):

```sh
git clone -b mazzella https://github.com/danmazzella/open_health.git ../open_oura_src/open_health
./build-core.sh   # or: ./build-core.sh /path/to/open_health
```

Optionally make your server the app's default by adding this to `android/local.properties` (git-ignored):

```properties
ourasync.server=https://oura.example.com
```

Connect the phone with USB debugging on, then `cd android && ./gradlew installDebug`.

### 3. First run

1. **Factory-reset the ring** (this removes it from the Oura app) and keep it near the phone.
2. Open the app, tap the gear for **Settings**, and fill in **Server** (your HTTPS URL), **Upload token**
   (the contents of `~/.oura-upload-token`) and **Dashboard login** (your htpasswd user and password).
3. Tap **Pair a ring** and allow the Bluetooth permission. Pairing also turns on the ring's sensors
   (if that step fails, tap **Turn on all measurements**). Then use **Copy ring key** and save the key in a
   password manager: it's the only copy, and without it you'd have to factory-reset the ring again after reinstalling the app.
4. Tap **Sync now**. Tap **Background sync** and accept the one-time prompt to sync and upload about every hour.
5. The Today, Sleep, Activity, Heart and Trends tabs fill in from the server. Scores need a few nights
   before they settle, and Readiness says "learning" for its first two weeks.
