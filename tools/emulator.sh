#!/usr/bin/env bash
# Opens a real Lichess game in the real app and photographs each step.
set -x
sudo sysctl -w kernel.yama.ptrace_scope=0 >/dev/null 2>&1
mkdir -p shots; P=app.chesslab.debug
shot() { adb exec-out screencap -p > "shots/$1.png"; }
# Taps the first thing on screen whose text or description contains $1
tap() {
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml shots/u.xml >/dev/null 2>&1
  python3 - "$1" > /tmp/xy <<'PY'
import re,sys
x=open('shots/u.xml',encoding='utf8').read()
for n in re.findall(r'<node [^>]*>',x):
    if any(sys.argv[1].lower() in v.lower() for v in re.findall(r'(?:text|content-desc)="([^"]*)"',n)):
        a=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n)[1])));print((a[0]+a[2])//2,(a[1]+a[3])//2);break
PY
  [ -s /tmp/xy ] && adb shell input tap $(cat /tmp/xy) || echo "not found: $1"
}
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n $P/app.chesslab.MainActivity; sleep 6; shot 01-home
adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "https://lichess.org/${GAME:-4dH72B3d}" -n $P/app.chesslab.MainActivity; sleep 25; shot 02-start
for i in 1 2 3 4 5 6 7 8 9; do tap "›"; sleep 1; done; sleep 12; shot 03-move9
adb shell input swipe 540 2000 540 900 400; sleep 20; shot 04-scrolled
adb shell input swipe 540 2000 540 900 400; sleep 2; shot 05-scrolled2
adb shell input swipe 540 1700 540 2350 200; adb shell input swipe 540 1700 540 2350 200; sleep 1
tap "Play it out"; sleep 9; shot 06-playing; sleep 6; tap "Stop"; sleep 6; shot 07-line
tap "Back to game"; sleep 3; adb shell input swipe 540 2000 540 1500 300; sleep 1; tap "Two grandmasters"; sleep 15; adb shell input swipe 540 1700 540 2350 200; sleep 2; shot 08-masters
adb shell input keyevent 4; sleep 3; shot 09-home-after
adb logcat -d | grep -iE "AndroidRuntime|FATAL|chesslab|onnx" | tail -80 > shots/log.txt
adb shell dumpsys meminfo $P | head -40 > shots/mem.txt; rm -f shots/u.xml
exit 0
