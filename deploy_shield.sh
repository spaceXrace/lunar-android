#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SHIELD_ADDR="${SHIELD_ADDR:-192.168.3.45:5555}"

export JAVA_HOME="${JAVA_HOME:-$HOME/.local/jdks/jdk-21}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"

cd "$SCRIPT_DIR"
./gradlew :app:assembleRelease

adb connect "$SHIELD_ADDR" >/dev/null
adb -s "$SHIELD_ADDR" install -r "$SCRIPT_DIR/app/build/outputs/apk/release/app-release.apk"
adb -s "$SHIELD_ADDR" shell pm grant dev.lunar.launcher android.permission.READ_TV_LISTINGS
adb -s "$SHIELD_ADDR" shell am start -n dev.lunar.launcher/.MainActivity

echo "Lunar Launcher deployed and launched on $SHIELD_ADDR"
