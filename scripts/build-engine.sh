#!/usr/bin/env bash
# Builds Prism's engine for one kind of Android device, and the Kotlin code that calls it.
# Usage: scripts/build-engine.sh arm64-v8a|x86_64
set -euo pipefail

abi=$1
case $abi in
  arm64-v8a) target=aarch64-linux-android ;;
  x86_64) target=x86_64-linux-android ;;
  *) echo "Unknown device type: $abi" >&2; exit 1 ;;
esac

cd "$(dirname "$0")/../rust"
libraries=../app/src/main/jniLibs
bindings=../app/src/main/kotlin
rm -rf "$libraries" "$bindings/io/github/greyangangco/enginetest/engine"

cargo ndk --target "$abi" --platform 34 --output-dir "$libraries" build --release --locked -p engine-test
cargo run --release --locked -p uniffi-bindgen -- generate --language kotlin --no-format \
  --out-dir "$bindings" "target/$target/release/libengine_test.so"
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" "$libraries/$abi/libengine_test.so"
