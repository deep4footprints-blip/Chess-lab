#!/usr/bin/env bash
# Opens a real Lichess game in the real app and photographs each step.
set -x
adb logcat -G 16M; adb shell settings put global hide_error_dialogs 1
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
    if any((v.startswith(sys.argv[1][1:]) and '?' not in v and len(v)<48) if sys.argv[1][0]=='^' else sys.argv[1].lower() in v.lower() for v in re.findall(r'(?:text|content-desc)="([^"]*)"',n)):
        a=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n)[1])));print((a[0]+a[2])//2,(a[1]+a[3])//2);break
PY
    [ -s /tmp/xy ] && { adb shell input tap $(cat /tmp/xy); return; }
  done; echo "not found: $1"; return 1
}
open() { adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "$1" -n $P/app.chesslab.MainActivity; }
top() { for _ in 1 2 3; do adb shell input swipe 540 1650 540 2300 150; done; sleep 1; }
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n $P/app.chesslab.MainActivity; sleep 6; shot 01-home
open thibault; sleep 15; shot 02-username
open "https://lichess.org/${GAME:-4dH72B3d}"; sleep 4; shot 03-summary-loading
sleep 60; shot 04-summary; adb shell input swipe 540 1900 540 700 400; sleep 2; shot 05-summary-more; adb shell dumpsys meminfo $P | grep "TOTAL PSS" > shots/mem.txt
tap "Moves ·"; sleep 1; shot 06-running; sleep 5; shot 07-your-move; tap "Hint"; sleep 1; shot 08-hint
tap "Show me"; sleep 2; shot 09-why; tap "^It "; sleep 2; shot 10-answer
adb shell input swipe 540 2000 540 1500 300; sleep 1; shot 11-answer-more; tap "Play the right line"; sleep 4; shot 12-line
tap "Next moment"; sleep 6
# Play the game's own move, which is the mistake. The app's log says which position this is.
PLY=$(adb logcat -d | grep -o "guide-ply [0-9]*" | tail -1 | cut -d" " -f2); adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull /sdcard/u.xml /tmp/u.xml >/dev/null
python3 - "$PLY" > /tmp/mv <<'PY'
import re,sys
U="d2d4 g8f6 c1f4 d7d5 g1f3 b8c6 e2e3 c8g4 h2h3 g4h5 c2c4 e7e6 d1a4 f6e4 c4c5 f8e7 f3e5 e8g8 g2g4 h5g6 h3h4 c6e5 d4e5 e4c5 a4d4 g6e4 h1h2 c7c6 b1d2 h7h6 b2b4 c5a4 a2a3 e7h4 f1d3 d8b6 d4b6 a7b6 d3e4 d5e4 h2h4 a4c3 g4g5 c6c5 g5h6 g7h6 f4h6 f8c8 d2c4 a8a6 c4d6 c8c7 d6e8 c7c8 e8f6 g8h8 h6f8".split()
x=open('/tmp/u.xml',encoding='utf8').read(); n=[n for n in re.findall(r'<node [^>]*>',x) if 'Chess board' in n][0]
a,t,c,d=map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n)[1])); q=(c-a)/8; m=U[int(sys.argv[1])]
for s in (m[:2],m[2:4]): print(int(a+(ord(s[0])-97+.5)*q),int(t+(8-int(s[1])+.5)*q))
PY
while read -r X Y; do adb shell input tap $X $Y </dev/null; sleep 1; done < /tmp/mv
sleep 4; shot 13-missed
tap "Try again"; sleep 1; shot 13b-again
for i in 2 3 4 5 6 7 8; do tap "Show me"; sleep 2; [ $i = 3 ] && shot 13c-why; tap "^It "; sleep 2; shot 13d-answer-$i; tap "Next moment" || { tap "See how you did"; break; }; sleep 4; done; sleep 2; shot 14-done
tap "Back to summary"; sleep 1; tap "Explore"; sleep 8; shot 15-explore
for i in 1 2 3 4; do tap "›"; done; sleep 6; shot 16-explore-move; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 2
open "https://lichess.org/${GAME:-4dH72B3d}"; sleep 5; shot 17-reopened
# The position exercise: answer the first one question by question, skip through the rest
square() { # taps a board square
  adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb pull /sdcard/u.xml /tmp/u.xml >/dev/null
  adb shell input tap $(python3 - "$1" <<'PY'
import re,sys
x=open('/tmp/u.xml',encoding='utf8').read(); n=[n for n in re.findall(r'<node [^>]*>',x) if 'Chess board' in n][0]
a,t,c,d=map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n)[1])); q=(c-a)/8; s=sys.argv[1]
print(int(a+(ord(s[0])-97+.5)*q),int(t+(8-int(s[1])+.5)*q))
PY
); }
down() { adb shell input swipe 540 2050 540 1450 400; sleep 1; }
tap "Positions ·"; sleep 1; shot 20-look; sleep 22; shot 21-verdict
tap "The position is level"; sleep 1; shot 22-verdict-answer; tap "Next question"; sleep 1
for sq in d5 d6 e5 d4; do square $sq; sleep 1; done; shot 23-weak; tap "Check"; sleep 1; shot 24-weak-answer; tap "Next question"; sleep 1; shot 25-piece
for sq in b1 c8 a8 a1 f1 b8 c3 f6 h8; do square $sq; done; sleep 1; shot 26-piece-answer
tap "Next question" || tap "The full picture"; sleep 1; shot 27-plan
adb shell input tap 540 1750; sleep 1; shot 28-plan-answer; down; tap "Show it on the board"; sleep 6; shot 29-plan-line; sleep 8
tap "Next question" || tap "The full picture"; sleep 1; shot 30-defence; tap "Skip to the full picture"; sleep 1; shot 31-full
for i in 2 3 4 5 6; do down; down; shot 31-full-$i; done
tap "Show it on the board"; sleep 6; shot 31g-play; sleep 9; tap "best"; sleep 1; shot 31h-focus
tap "Next position"; sleep 20; shot 32-next
for i in 1 2 3 4; do tap "Skip to the full picture"; sleep 1; shot 33-full-$i; tap "See how you did" && break; tap "Next position"; sleep 18; done; sleep 1; shot 34-score
tap "Back to summary"; sleep 1; tap "Explore"; sleep 6; down; tap "Explain this position"; sleep 20; shot 35-here; adb shell input keyevent 4; sleep 2; shot 36-back
adb logcat -d | grep -iE "AndroidRuntime|FATAL|chesslab|onnx" | tail -3000 > shots/log.txt
exit 0
