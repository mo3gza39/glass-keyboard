#!/usr/bin/env bash
# Drives Glass Keyboard on a booted emulator and captures screenshots.
set -u
mkdir -p shots
PKG=com.glass.keyboard.build
IME="$PKG/com.glass.keyboard.GlassIME"

shot() { adb exec-out screencap -p > "shots/$1.png" && echo "shot $1"; }
pause() { sleep "${1:-2}"; }

echo "== device =="
adb shell getprop ro.build.version.release
adb shell wm size

echo "== install =="
APK=$(ls apk/*.apk | head -1)
adb install -r "$APK" | tee shots/install.txt
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true

echo "== enable IME (retry until package scan settles) =="
for i in $(seq 1 15); do
  adb shell ime enable "$IME" && adb shell ime set "$IME"
  if adb shell ime list -s | grep -q GlassIME; then echo "IME enabled on try $i"; break; fi
  sleep 2
done
adb shell ime list -s | tee shots/ime-list.txt
adb shell settings get secure default_input_method | tee shots/default-ime.txt

echo "== launch app =="
adb shell am start -n "$PKG/com.glass.keyboard.SettingsActivity"
pause 4
shot 01-app-launch

# Skip the welcome flow (Skip button, top right), then explore app settings.
adb shell input tap 960 200
pause 3
shot 02-app-home
adb shell uiautomator dump /sdcard/ui-home.xml >/dev/null 2>&1
adb pull /sdcard/ui-home.xml shots/ui-home.xml >/dev/null 2>&1 || true
for i in 1 2 3; do
  adb shell input swipe 540 1800 540 700 400
  pause 1
  shot "02-app-scroll-$i"
done
adb shell uiautomator dump /sdcard/ui-scroll.xml >/dev/null 2>&1
adb pull /sdcard/ui-scroll.xml shots/ui-scroll.xml >/dev/null 2>&1 || true
# Open About (bottom-right tile after scrolling) for update-flow shots
adb shell input tap 795 1970
pause 3
shot 02-about
adb shell uiautomator dump /sdcard/ui-about.xml >/dev/null 2>&1
adb pull /sdcard/ui-about.xml shots/ui-about.xml >/dev/null 2>&1 || true
adb shell input swipe 540 1800 540 700 400
pause 1
shot 02-about-scroll
adb shell input swipe 540 700 540 1900 300
pause 1
adb shell input tap 100 230
pause 2

echo "== raise keyboard in the app's own Try-typing field =="
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher || true
for i in 1 2 3 4; do adb shell input swipe 540 700 540 1900 300; pause 1; done
shot 03-app-home-again
adb shell input tap 540 1165
pause 3
shot 04-keyboard-up
# Switch to English: long-press spacebar
adb shell input swipe 565 2200 565 2200 900
pause 2
shot 04b-lang-picker
adb shell input tap 540 1900
pause 2
shot 04c-after-lang-tap

echo "== corrector tests (Build 11 assets) =="
# typo: teh -> suggestion/correction should offer "the"
adb shell input text "teh"
pause 2
shot 05-typo-teh
adb shell input keyevent 62
pause 2
shot 05b-teh-after-space
# clear field
for i in $(seq 1 12); do adb shell input keyevent 67; done
pause 1
# next-word prediction: i -> love, how -> are
adb shell input text "i"
pause 2
shot 05c-predict-i
adb shell input keyevent 62
pause 2
shot 05d-predict-after-i-space
for i in $(seq 1 12); do adb shell input keyevent 67; done; pause 1
adb shell input text "how"
pause 2
shot 05e-predict-how
adb shell input keyevent 62
pause 2
shot 05f-predict-after-how-space
for i in $(seq 1 12); do adb shell input keyevent 67; done; pause 1
adb shell input text "hello%20glass%20keyboard"
pause 2
shot 05-typed-english

echo "== switch language / long-press space area =="
adb shell input swipe 540 2250 540 2250 600
pause 2
shot 06-longpress-space
adb shell input keyevent 4
pause 1

echo "== logcat (app + IME) =="
adb logcat -d > shots/logcat.txt
grep -iE "glass|AndroidRuntime|FATAL" shots/logcat.txt | tail -50 > shots/logcat-filtered.txt || true
echo "done"
ls -la shots
