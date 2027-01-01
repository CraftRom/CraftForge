#!/usr/bin/env bash
# Checks the app on a running emulator: instrumented tests on the debug build, then the
# release build after R8 — start, tile, the class for app_process and a real reboot.
# Usage: emulator_checks.sh <folder with the APKs> <folder for logs>
set -euo pipefail

APKS=$1
LOGS=$2
DEBUG=com.craftforge.app.debug
RELEASE=com.craftforge.app.release
CODE=com.craftforge.app
TESTS=ok
mkdir -p "$LOGS"

fail() { echo "::error::$*"; exit 1; }

# The artifact holds the screenshot, but the log alone should already say what was on the screen.
describe_screen() {
  echo "== What was on the screen"
  adb shell dumpsys window | grep -E "mCurrentFocus|mFocusedApp" || true
  adb shell uiautomator dump /sdcard/window.xml || true
  adb shell cat /sdcard/window.xml | grep -oE '(package|text|content-desc)="[^"]+"' | uniq | head -60 || true
  echo "model: $(adb shell getprop ro.product.model)"
  adb logcat -b crash -d | tail -40 || true
}

collect() {
  local status=$?
  if (( status != 0 )); then
    adb logcat -d > "$LOGS/logcat.txt" 2>&1 || true
    adb exec-out screencap -p > "$LOGS/screen.png" 2>/dev/null || true
    describe_screen || true
  fi
  exit "$status"
}
trap collect EXIT

# Repeats a check until it passes. $1 — seconds, the rest — the command.
eventually() {
  local end=$(( SECONDS + $1 )); shift
  until "$@"; do
    (( SECONDS < end )) || return 1
    sleep 2
  done
}

prop() { adb shell "$@" 2>/dev/null | tr -d '\r'; }
is_booted() { [[ "$(prop getprop sys.boot_completed)" == 1 ]]; }
is_root() { [[ "$(prop id -u)" == 0 ]]; }
# adbd restarts to become root and may drop the very connection that asked for it, so the answer proves nothing.
become_root() { is_root || { adb root || true; adb wait-for-device; is_root; }; }
pid() { prop pidof "$RELEASE"; }
is_alive() { [[ -n "$(pid)" ]]; }

# A crashed service restarts by itself, so a live process alone proves nothing.
no_crashes() {
  local crashes
  crashes=$(adb logcat -b crash -d | tr -d '\r')
  if grep -qE "Process: $RELEASE|Cmdline: $RELEASE" <<< "$crashes"; then
    echo "$crashes"
    fail "The release build crashed: $1"
  fi
}

shows_home() {
  adb shell uiautomator dump /sdcard/window.xml > /dev/null 2>&1 || return 1
  local window model
  window=$(prop cat /sdcard/window.xml)
  model=$(prop getprop ro.product.model)
  # The model is the title of the home screen; the rest may be below the fold.
  [[ "$window" == *"package=\"$RELEASE\""* && "$window" == *"$model"* ]]
}

is_foreground() {
  prop dumpsys activity services "$RELEASE" | awk -v name="$1" '
    /ServiceRecord\{/ { inside = index($0, name) > 0 }
    inside && /isForeground=true/ { found = 1 }
    END { exit !found }'
}

echo "::group::Instrumented tests"
adb install -r "$APKS/app-debug.apk"
adb install -r -t "$APKS/app-debug-androidTest.apk"
# am instrument ends with 0 even after failures: only its text tells the result.
adb shell am instrument -w "$DEBUG.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' | tee "$LOGS/instrumentation.txt"
echo "::endgroup::"
grep -qE '^OK \([1-9][0-9]* tests?\)' "$LOGS/instrumentation.txt" || TESTS=failed
# The release build is checked anyway: one run shows everything that is wrong.
[[ $TESTS == ok ]] || echo "::error::Instrumented tests failed"

echo "::group::Release build starts"
adb logcat -b crash -c
adb install -r "$APKS/app-release.apk"
if (( $(prop getprop ro.build.version.sdk) >= 33 )); then adb shell pm grant "$RELEASE" android.permission.POST_NOTIFICATIONS; fi
adb shell am start -W -n "$RELEASE/$CODE.MainActivity" | tee "$LOGS/start.txt"
grep -q 'Status: ok' "$LOGS/start.txt" || fail "The release build did not start"
eventually 90 shows_home || fail "The release build does not show the home screen"

TILE=$RELEASE/$CODE.service.ProfileTileService
adb shell cmd statusbar add-tile "$TILE"
adb shell cmd statusbar expand-settings
sleep 3
adb shell cmd statusbar click-tile "$TILE"
sleep 3
adb shell cmd statusbar collapse
is_alive || fail "The release build is gone"
no_crashes "start"
echo "::endgroup::"

echo "::group::Class for app_process survives R8"
eventually 60 become_root || fail "No root on this system image"
APK=$(prop pm path "$RELEASE" | head -1 | sed 's/^package://')
# Control: if a missing class went unnoticed, the check below would prove nothing.
if adb shell "CLASSPATH=$APK app_process /system/bin $CODE.util.Missing" > /dev/null 2>&1; then fail "app_process hides a missing class"; fi
adb shell "CLASSPATH=$APK app_process /system/bin $CODE.util.SwapReader 4096" || fail "SwapReader does not start from the release APK"
echo "::endgroup::"

echo "::group::Services return after a reboot"
# Not force-stop: a stopped app does not receive BOOT_COMPLETED.
adb shell input keyevent KEYCODE_HOME
sleep 2
adb shell kill -9 "$(pid)" || true
DATA=/data/data/$RELEASE/shared_prefs
adb shell mkdir -p "$DATA"
adb shell "echo '<map><boolean name=\"enabled\" value=\"true\" /></map>' > $DATA/BatteryHistory.xml"
adb shell "echo '<map><boolean name=\"run_on_boot\" value=\"true\" /></map>' > $DATA/TweaksPrefs.xml"
adb shell "chown -R \$(stat -c %u:%g /data/data/$RELEASE) $DATA && restorecon -R $DATA && sync"

BEFORE=$(prop settings get global boot_count)
adb reboot
adb wait-for-device
eventually 300 is_booted || fail "The emulator did not boot again"
[[ "$(prop settings get global boot_count)" != "$BEFORE" ]] || fail "The emulator did not reboot"
for service in BatteryHistoryService TweaksService; do
  eventually 180 is_foreground "$service" || { adb shell dumpsys activity services "$RELEASE"; fail "$service did not return after the reboot"; }
  echo "$service is running"
done
no_crashes "reboot"
echo "::endgroup::"

[[ $TESTS == ok ]] || exit 1
