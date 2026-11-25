#!/usr/bin/env bash
# Builds open_health's oura-core (Rust) for Android, generates its Kotlin bindings, and
# bundles the web dashboard as app assets.
# Usage: ./build-core.sh [path to open_health checkout]
set -euo pipefail
cd "$(dirname "$0")"
HERE="$PWD"
OH="$(cd "${1:-../open_oura_src/open_health}" && pwd)"
APP="$HERE/android/app/src/main"
. ~/.cargo/env
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/27.1.12297006}"

cd "$OH"
echo "open_health @ $(git rev-parse --short HEAD)"
# Our small additions to oura-core; reverted afterwards so the checkout stays clean.
git apply "$HERE"/patches/*.patch
trap 'git -C "$OH" apply -R "$HERE"/patches/*.patch' EXIT

cargo ndk -t arm64-v8a -P 33 -o "$APP/jniLibs" build --release -p oura-core
# Bindings are platform-independent; generate them from a host build (library mode
# can't read the Android .so's metadata from macOS).
cargo build --release -p oura-core
rm -rf "$APP/java/uniffi"
cargo run -q --bin uniffi-bindgen -p oura-core -- generate \
  --library target/release/liboura_core.dylib --language kotlin --out-dir "$APP/java"
# SyncError::Storage has a field named `message`, which clashes with Throwable.message in
# Kotlin. Fields cross the FFI by position, so renaming it on this side is safe.
sed -i '' 's/`message`/`detail`/g' "$APP/java/uniffi/oura_core/oura_core.kt"

rm -rf "$APP/assets/dashboard"
mkdir -p "$APP/assets/dashboard"
cp -R dashboard/web/index.html dashboard/web/app.js dashboard/web/styles.css dashboard/web/icons "$APP/assets/dashboard/"
ls -la "$APP/jniLibs/arm64-v8a/liboura_core.so" "$APP/java/uniffi/oura_core/oura_core.kt"
