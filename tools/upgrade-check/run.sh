#!/usr/bin/env bash
# The released app updated to this build on an emulator with the real AndroidKeyStore (the lead, 2026-12-25).
# run.sh <released.apk> <next.apk> <check.apk>, all three signed with the same throwaway key.
set -euo pipefail
old=$1 new=$2 check=$3 out=upgrade-out
mkdir -p $out
step() {
  adb shell am instrument -w -e step "$1" sh.belfry.upgradecheck/.Check | tee "$out/$1-$2.txt"
  grep -q "PASSED $1" "$out/$1-$2.txt" || { echo "::error::step $1 ($2) failed"; adb logcat -d -t 400 > $out/logcat.txt; exit 1; }
}
start() { # a start by hand: the app's own screen
  adb shell am force-stop sh.belfry.app
  adb shell am start -W -n sh.belfry.app/.MainActivity
  sleep "${2:-20}"
  adb exec-out screencap -p > "$out/$1.png"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb exec-out cat /sdcard/ui.xml > "$out/$1.xml" || true
}
version() { adb shell dumpsys package sh.belfry.app | grep -m1 versionName; }
adb shell getprop ro.build.version.release; adb shell getprop ro.product.cpu.abi
adb install "$old"; adb install "$check"; version
step seed old
start 1-released
adb shell am force-stop sh.belfry.app
step second old
adb shell am force-stop sh.belfry.app
step first old
adb shell am force-stop sh.belfry.app
step unsent old
start 2-released-unsent
adb shell am force-stop sh.belfry.app
adb install -r "$new"; version
start 3-updated-first-start
step kept first
start 4-updated-second-start
step kept second
step live third
step kept fourth
adb shell am force-stop sh.belfry.app
step second updated
step kept fifth
adb shell am force-stop sh.belfry.app
# the belfry ends the sessions (16.6): one closed and then removed by its owner, the open one closed
step first ended
adb shell am force-stop sh.belfry.app
step ended ended
start 6-closed
grep -q "You were signed out on this phone" $out/6-closed.xml || { echo "::error::the closed account's screen doesn't show"; exit 1; }
grep -q "1 message hasn&apos;t been sent yet\|1 message hasn.*t been sent yet" $out/6-closed.xml || { echo "::error::it doesn't say what waits"; exit 1; }
grep -q "Ana\|Written before the update" $out/6-closed.xml && { echo "::error::a name or a message on the closed screen"; exit 1; }
step closed ended
adb shell am force-stop sh.belfry.app
step forget lost
start 5-key-gone 30
grep -q "lost the key" $out/5-key-gone.xml || { echo "::error::the first screen doesn't say why"; exit 1; }
step replaced lost
echo "ALL STEPS PASSED" | tee $out/result.txt
