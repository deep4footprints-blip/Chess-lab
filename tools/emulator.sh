#!/usr/bin/env bash
# Opens a real Lichess game in the real app and photographs each step.
set -x
adb shell settings put global hide_error_dialogs 1
mkdir -p shots; P=app.chesslab.debug
shot() { adb exec-out screencap -p > "shots/$1.png"; }
# Taps the first thing on screen whose text or description contains $1, looking a few times
tap() {
  for _ in 1 2 3; do
    adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml /tmp/u.xml >/dev/null 2>&1
    python3 - "$1" > /tmp/xy <<'PY'
import re,sys
x=open('/tmp/u.xml',encoding='utf8').read()
for n in re.findall(r'<node [^>]*>',x):
    if any(sys.argv[1].lower() in v.lower() for v in re.findall(r'(?:text|content-desc)="([^"]*)"',n)):
        a=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n)[1])));print((a[0]+a[2])//2,(a[1]+a[3])//2);break
PY
    [ -s /tmp/xy ] && { adb shell input tap $(cat /tmp/xy); return; }
  done; echo "not found: $1"
}
open() { adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "$1" -n $P/app.chesslab.MainActivity; }
top() { for _ in 1 2 3; do adb shell input swipe 540 1650 540 2300 150; done; sleep 1; }
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n $P/app.chesslab.MainActivity; sleep 6; shot 01-home
open thibault; sleep 15; shot 02-username
open "https://lichess.org/${GAME:-4dH72B3d}"; sleep 20; shot 03-start; adb shell dumpsys meminfo $P | grep TOTAL > shots/mem.txt
for i in $(seq 1 20); do tap "›"; done; sleep 12; shot 04-move20
adb shell input swipe 540 2100 540 1300 400; sleep 2; shot 05-scrolled
adb shell input swipe 540 2100 540 1300 400; sleep 2; shot 06-scrolled2; top
tap "Play it out"; sleep 7; shot 07-playing; tap "Stop"; sleep 6; shot 08-line
tap "Back to game"; sleep 4; adb shell input tap 202 1207; sleep 1; shot 09-picked
adb shell input swipe 540 2000 540 1650 300; sleep 1; tap "Two grandmasters"; sleep 18; top; sleep 1; for _ in 1 2 3; do tap "›"; done; sleep 8; shot 10-masters; adb shell dumpsys meminfo $P | grep TOTAL >> shots/mem.txt
tap "»"; sleep 5; shot 11-end
adb shell input keyevent 4; sleep 3; shot 12-home
adb logcat -d | grep -iE "AndroidRuntime|FATAL|chesslab|onnx" | tail -400 > shots/log.txt
exit 0
