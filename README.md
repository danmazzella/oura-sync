# oura-sync

An Android app that syncs an Oura ring over Bluetooth (no Oura cloud) and uploads the data to your own
server, plus a small upload server. Built on [open_health](https://github.com/Th0rgal/open_health)'s
`oura-core`; the dashboard/scoring side runs from a fork of it ([danmazzella/open_health](https://github.com/danmazzella/open_health), branch `mazzella`).

## Layout

- `android/` – the app (Kotlin, Compose). Needs `oura-core` built first.
- `build-core.sh` – builds `oura-core` for Android and generates its Kotlin bindings, applying `patches/`.
- `server/upload.mjs` – receives uploads from the phone at `POST /events` and imports them into the open_health DB.
- `server/ecosystem.config.cjs` – pm2 config running the upload server and the open_health dashboard.
- `server/deploy-open-health.sh` – pulls, builds and restarts open_health on the server over ssh.

## Setup

1. **Server.** Check out open_health and build it (`cargo build --release -p oura-cli`). Create an upload token:
   `openssl rand -hex 32 > ~/.oura-upload-token && chmod 600 ~/.oura-upload-token`. Then
   `OPEN_HEALTH_DIR=/path/to/open_health pm2 start server/ecosystem.config.cjs`
   (upload server on :8091, dashboard on 127.0.0.1:8090). Put both behind an HTTPS reverse proxy:
   dashboard at `/`, upload server at `/upload/`.
2. **Core library.** `./build-core.sh /path/to/open_health` (needs Rust, `cargo-ndk` and the Android NDK).
3. **App.** Optionally set your server as the default in `android/local.properties`:
   `ourasync.server=https://oura.example.com`. Build with `cd android && ./gradlew installDebug`.
   In the app's Settings, set the server URL, the upload token, and the dashboard login if your proxy uses one.

To deploy open_health updates: `DEPLOY_HOST=user@host ./server/deploy-open-health.sh`
(`OPEN_HEALTH_DIR` defaults to `/opt/code/open_health`).
