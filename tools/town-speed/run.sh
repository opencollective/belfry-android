#!/usr/bin/env bash
# How long until Town can be read, and how it scrolls, with a belfry's real amount (UI-108). run.sh <measure.apk>
set -uo pipefail
apk=$1 out=speed-out p=sh.belfry.app.panes; mkdir -p $out
line() { echo "$*" | tee -a $out/result.txt; }
size=$(adb shell wm size | tail -1 | grep -oE '[0-9]+x[0-9]+'); W=${size%x*} H=${size#*x}
line "emulator $(adb shell getprop ro.build.version.release), $size, $(adb shell nproc) cores"
start() { # place label: a cold start until "Fully drawn"
  adb shell am force-stop $p; sleep 2; adb logcat -c
  adb shell am start -W -n $p/sh.belfry.app.MainActivity --es place "$1" >/dev/null
  for i in $(seq 1 60); do adb logcat -d | grep -q "Fully drawn $p" && break; sleep 0.5; done
  sleep "${3:-3}"
  adb logcat -d | grep -E "Displayed $p|Fully drawn $p|I measure" | sed -E 's/^.*(Displayed|Fully drawn|measure *:)/\1/' | tr -d '\r' | sed "s/^/  $2: /" | tee -a $out/result.txt
}
scroll() { # label: the app's own work per frame (input to handing over), since this emulator draws without a graphics chip
  adb shell dumpsys gfxinfo $p reset >/dev/null; : > $out/frames.txt
  for i in $(seq 1 12); do
    adb shell input swipe $((W/2)) $((H*30/100)) $((W/2)) $((H*70/100)) 180
    [ $((i % 3)) = 0 ] && { adb shell dumpsys gfxinfo $p framestats >> $out/frames.txt; adb shell dumpsys gfxinfo $p reset >/dev/null; }
  done
  line "  $1 scroll: $(python3 tools/town-speed/frames.py $out/frames.txt)"
}
tap() { adb logcat -c; adb shell input tap $((W*$2/100)) $((H*94/100)); sleep 3; line "  $(adb logcat -d | grep -o 'TAP .*' | tr -d '\r' | head -1)"; }
for sizes in 0 4700 4700,2700,1600; do
  line "== events per community: $sizes"
  adb uninstall $p >/dev/null 2>&1; adb install "$apk" >/dev/null
  adb logcat -c; adb shell am start -n $p/sh.belfry.app.MainActivity --es seed "$sizes" >/dev/null
  for i in $(seq 1 240); do adb logcat -d | grep -q "SEEDED" && break; sleep 1; done
  adb logcat -d | grep -q SEEDED || { line "never seeded"; adb logcat -d > $out/logcat.txt; exit 1; }
  start TOWN "first start" 5
  for i in 1 2 3; do start TOWN "as installed $i" 4; done
  adb shell cmd package compile -m speed -f $p >/dev/null
  for i in 1 2 3; do start TOWN "compiled $i" 4; done
  adb exec-out screencap -p > "$out/town-$sizes.png"
  scroll town
  adb exec-out screencap -p > "$out/town-$sizes-scrolled.png"
  start MESSAGES "messages" 6; scroll messages
  for r in 1 2 3; do tap CONTACTS 51; tap TOWN 90; tap TODAY 9; tap CALENDAR 30; done
  line "  memory: $(adb shell dumpsys meminfo $p | grep -m1 'TOTAL PSS' | tr -s ' ' | tr -d '\r')"
done
adb logcat -d | grep -E "FATAL|ANR in" | tee $out/crash.txt
[ ! -s $out/crash.txt ]
