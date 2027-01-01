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
open "https://lichess.org/${GAME:-4dH72B3d}"; sleep 4; shot 03-summary-loading
sleep 60; shot 04-summary; adb shell input swipe 540 1900 540 700 400; sleep 2; shot 05-summary-more; adb shell dumpsys meminfo $P | grep "TOTAL PSS" > shots/mem.txt
tap "Review guide"; sleep 1; shot 06-running; sleep 5; shot 07-your-move; tap "Hint"; sleep 1; shot 08-hint
tap "Show me"; sleep 2; shot 09-why; tap "It "; sleep 2; shot 10-answer
adb shell input swipe 540 2000 540 1500 300; sleep 1; shot 11-answer-more; tap "Play the right line"; sleep 4; shot 12-line
tap "Next moment"; sleep 6
# play the game's own move, which is the mistake: read it from the list in the app's log
G=$(adb logcat -d | grep -o "guide-move [0-9 ]*" | tail -1 | cut -d" " -f2-); set -- $G; adb shell input tap $1 $2; sleep 1; adb shell input tap $3 $4; sleep 4; shot 13-missed
tap "Try again"; sleep 1; for i in $(seq 1 9); do tap "Show me"; sleep 2; tap "It "; sleep 2; tap "See how you did" ; tap "Next moment"; sleep 5; done; shot 14-done
tap "Back to summary"; sleep 1; tap "Explore"; sleep 8; shot 15-explore
for i in 1 2 3 4; do tap "›"; done; sleep 6; shot 16-explore-move; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 2
open "https://lichess.org/${GAME:-4dH72B3d}"; sleep 5; shot 17-reopened
adb logcat -d | grep -iE "AndroidRuntime|FATAL|chesslab|onnx" | tail -400 > shots/log.txt
exit 0
