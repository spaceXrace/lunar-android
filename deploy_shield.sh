#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SHIELD_ADDR="${SHIELD_ADDR:-192.168.3.45:5555}"
MODE="${1:-deploy}"

export JAVA_HOME="${JAVA_HOME:-$HOME/.local/jdks/jdk-21}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"

# Use the release key by default so local deploys can update release-signed installs.
if [[ -z "${LUNAR_KEYSTORE_PATH:-}" && -f "$HOME/.config/lunar/keystore.env" ]]; then
  set -a
  # shellcheck disable=SC1090
  source "$HOME/.config/lunar/keystore.env"
  set +a
fi

ADB=(adb -s "$SHIELD_ADDR")
HOME_QUERY="cmd package query-activities --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME"
RESOLVE_HOME="cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME"
FALLBACK_CANDIDATES=(com.spocky.projengmenu com.google.android.tvlauncher com.google.android.apps.tv.launcherx)

usage() {
  cat <<EOF
Usage: $0 [deploy|uninstall|restore-home]

  deploy        Build, install and launch Lunar Launcher (default)
  uninstall     Switch Home to a backup launcher first, then uninstall Lunar Launcher
  restore-home  Enable and select a backup Home launcher (fixes a blank screen)
EOF
}

connect() {
  adb connect "$SHIELD_ADDR" >/dev/null
  "${ADB[@]}" wait-for-device
}

enabled_fallback_component() {
  local components pkg component
  components="$("${ADB[@]}" shell "$HOME_QUERY" 2>/dev/null | awk '
    {
      gsub(/\r/, ""); gsub(/^[ \t]+|[ \t]+$/, "");
      if ($0 ~ /\// && $0 !~ /[ \t]/ && $0 !~ /FallbackHome/ && $0 !~ /^dev\.lunar\.launcher\//) print $0
    }')"
  for pkg in "${FALLBACK_CANDIDATES[@]}"; do
    component="$(printf '%s\n' "$components" | awk -F/ -v pkg="$pkg" '$1 == pkg { print; exit }')"
    if [[ -n "$component" ]]; then
      printf '%s\n' "$component"
      return 0
    fi
  done
  component="$(printf '%s\n' "$components" | awk 'NF { print; exit }')"
  if [[ -n "$component" ]]; then
    printf '%s\n' "$component"
    return 0
  fi
  return 1
}

ensure_fallback_component() {
  local component pkg path
  if component="$(enabled_fallback_component)"; then
    printf '%s\n' "$component"
    return 0
  fi

  echo "No enabled backup Home launcher found; enabling one…" >&2
  for pkg in "${FALLBACK_CANDIDATES[@]}"; do
    path="$("${ADB[@]}" shell "pm path $pkg" 2>/dev/null || true)"
    [[ "$path" == *package:* ]] || continue
    "${ADB[@]}" shell "pm enable --user 0 $pkg" >/dev/null 2>&1 || true
    if component="$(enabled_fallback_component)"; then
      printf '%s\n' "$component"
      return 0
    fi
  done
  return 1
}

restore_home() {
  local component pkg launcher resolved
  if ! component="$(ensure_fallback_component)"; then
    echo "No backup Home launcher is available. On the Shield, open Settings > Apps and enable Android TV Home (or install Projectivy) first." >&2
    return 1
  fi
  pkg="${component%%/*}"

  "${ADB[@]}" shell "cmd role remove-role-holder --user 0 android.app.role.HOME dev.lunar.launcher" >/dev/null 2>&1 || true
  "${ADB[@]}" shell "cmd role add-role-holder --user 0 android.app.role.HOME $pkg" >/dev/null 2>&1 || true
  "${ADB[@]}" shell "cmd package set-home-activity --user 0 $component" >/dev/null 2>&1 || true

  launcher="$("${ADB[@]}" shell cmd shortcut get-default-launcher 2>/dev/null || true)"
  resolved="$("${ADB[@]}" shell "$RESOLVE_HOME" 2>/dev/null || true)"
  if [[ "$launcher" != *"$pkg"* && "$resolved" != *"$pkg"* ]]; then
    echo "Could not switch Home to $component. Enable it on the Shield and try again." >&2
    return 1
  fi
  echo "Home is now $component on $SHIELD_ADDR"
}

case "$MODE" in
  deploy)
    cd "$SCRIPT_DIR"
    connect
    installed_version_code="$("${ADB[@]}" shell dumpsys package dev.lunar.launcher 2>/dev/null \
      | awk -F= '/versionCode=/{print $2}' | awk '{print $1; exit}')"
    version_code=$(( ${installed_version_code:-0} + 1 ))
    echo "Building local main as versionCode $version_code (installed: ${installed_version_code:-none})"
    ./gradlew :app:assembleRelease -PversionCode="$version_code"
    "${ADB[@]}" install -r "$SCRIPT_DIR/app/build/outputs/apk/release/app-release.apk"
    "${ADB[@]}" shell pm grant dev.lunar.launcher android.permission.READ_TV_LISTINGS
    "${ADB[@]}" shell am start -n dev.lunar.launcher/.MainActivity
    echo "Lunar Launcher deployed and launched on $SHIELD_ADDR"
    ;;
  uninstall)
    connect
    restore_home
    output="$("${ADB[@]}" shell pm uninstall dev.lunar.launcher)"
    echo "$output"
    if [[ "$output" != *Success* ]]; then
      echo "Lunar Launcher could not be uninstalled. Home was restored so the Shield stays usable." >&2
      exit 1
    fi
    "${ADB[@]}" shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true
    echo "Lunar Launcher uninstalled from $SHIELD_ADDR (backup Home launcher is active)"
    ;;
  restore-home)
    connect
    restore_home
    "${ADB[@]}" shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true
    ;;
  -h|--help|help)
    usage
    ;;
  *)
    usage >&2
    exit 2
    ;;
esac
