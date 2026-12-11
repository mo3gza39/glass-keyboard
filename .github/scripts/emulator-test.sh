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

echo "== enable IME (retry until package scan settles) =="
for i in $(seq 1 15); do
  adb shell ime enable "$IME" && adb shell ime set "$IME"
  if adb shell ime list -s | grep -q GlassIME; then echo "IME enabled on try $i"; break; fi
  sleep 2
done
adb shell ime list -s | tee shots/ime-list.txt
adb shell settings get secure default_input_method | tee shots/default-ime.txt

echo "== launch app =="
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1
pause 4
shot 01-app-launch

# Tap through a possible welcome flow (bottom-area button), a few times.
for i in 1 2 3; do
  adb shell input tap 540 2100
  pause 1
  shot "02-welcome-$i"
done

echo "== open system Settings search to raise the keyboard =="
# Pixel Launcher ANRs on the google_apis image and covers the screen; disable it
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher || true
adb shell am start -a android.settings.SETTINGS
pause 5
# Dismiss a possible "Pixel Launcher isn't responding" ANR dialog (Wait button)
adb shell input tap 300 1360
pause 2
shot 03-settings
adb shell input tap 540 660
pause 2
adb shell input tap 300 1360
pause 1
pause 3
shot 04-keyboard-up

echo "== type English =="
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
