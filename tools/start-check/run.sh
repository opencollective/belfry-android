#!/usr/bin/env bash
# The test app beside the released one, on an emulator: both install, both start, neither stops the other.
# run.sh <released.apk> <panes.apk>
set -euo pipefail
out=start-out; mkdir -p $out
trap 'adb logcat -d -t 1500 > $out/logcat.txt || true' EXIT
adb install "$1"; adb install "$2"
adb shell pm list packages | grep belfry | tee $out/packages.txt
for p in sh.belfry.app sh.belfry.app.panes; do
  grep -qx "package:$p" $out/packages.txt || { echo "::error::$p is not installed"; exit 1; }
  adb logcat -c
  adb shell am start -W -n $p/sh.belfry.app.MainActivity
  sleep 25
  adb exec-out screencap -p > $out/$p.png
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb exec-out cat /sdcard/ui.xml > $out/$p.xml || true
  adb shell pidof $p || { echo "::error::$p is not running"; exit 1; }
  if adb logcat -d | grep -q "FATAL EXCEPTION"; then echo "::error::$p crashed"; exit 1; fi
done
echo "BOTH START" | tee $out/result.txt
