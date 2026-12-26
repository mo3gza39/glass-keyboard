#!/usr/bin/env bash
# Drives Glass Keyboard on a booted emulator and captures screenshots.
# Fails the job when the app does not install, the keyboard cannot be enabled or never shows, or the app crashes.
set -euo pipefail
fail() { echo "::error::$*"; exit 1; }
mkdir -p shots
PKG=com.glass.keyboard.build
IME="$PKG/com.glass.keyboard.GlassIME"

shot() { adb exec-out screencap -p > "shots/$1.png" && echo "shot $1"; }
pause() { sleep "${1:-2}"; }

echo "== device =="
adb shell getprop ro.build.version.release
adb shell wm size

echo "== install =="
APK=$(ls apk/*.apk 2>/dev/null | head -1) || true
[ -n "$APK" ] || fail "no APK in apk/"
adb install -r "$APK" | tee shots/install.txt
grep -q Success shots/install.txt || fail "install failed"
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true

echo "== enable IME (retry until package scan settles) =="
for i in $(seq 1 15); do
  adb shell ime enable "$IME" >/dev/null 2>&1 && adb shell ime set "$IME" >/dev/null 2>&1 || true
  if adb shell ime list -s | grep -q GlassIME; then echo "IME enabled on try $i"; break; fi
  sleep 2
done
adb shell ime list -s | tee shots/ime-list.txt
adb shell settings get secure default_input_method | tee shots/default-ime.txt
grep -q GlassIME shots/default-ime.txt || fail "Glass Keyboard is not the selected keyboard"

adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher || true
echo "== launch app =="
adb shell am start -n "$PKG/com.glass.keyboard.SettingsActivity"
pause 4
shot 01-app-launch

# Dismiss Pixel Launcher ANR if present (Close app), then Skip welcome.
adb shell uiautomator dump /sdcard/ui0.xml >/dev/null 2>&1; adb pull /sdcard/ui0.xml shots/ui0.xml >/dev/null 2>&1 || true
if grep -q "isn.t responding" shots/ui0.xml 2>/dev/null; then adb shell input tap 373 1235; pause 3; fi
adb shell input tap 960 200
pause 3
shot 02-app-home
adb shell uiautomator dump /sdcard/ui-home.xml >/dev/null 2>&1
adb pull /sdcard/ui-home.xml shots/ui-home.xml >/dev/null 2>&1 || true
echo "== raise keyboard in the app's own Try-typing field =="
adb shell pm disable-user --user 0 com.google.android.apps.nexuslauncher || true
shown=false
for i in $(seq 1 8); do
  adb shell input touchscreen tap 540 1162; pause 3
  adb shell dumpsys input_method > shots/dumpsys-ime-$i.txt || true
  if grep -q "mInputShown=true" shots/dumpsys-ime-$i.txt; then shown=true; echo "keyboard shown try $i"; break; fi
  echo "keyboard not shown try $i"
done
shot 04-keyboard-up
$shown || fail "the keyboard never showed"
# Switch to English: swipe the spacebar sideways
adb shell input swipe 565 2200 765 2200 300
pause 2
shot 04b-lang-picker
adb shell input touchscreen tap 960 200

echo "== switch English -> Arabic (4 swipes) =="
for i in 1 2 3 4; do adb shell input swipe 565 2200 765 2200 300; pause 2; shot 09-lang-swipe-$i; done
adb shell input touchscreen tap 540 1162; pause 2
echo "== Arabic cases (tap typing, 1080x2400) =="
tap() { adb shell input touchscreen tap "$1" "$2"; sleep 0.6; }
clear_field() { for i in $(seq 1 40); do adb shell input keyevent 67; done; sleep 1; }
# row y: r1=1825 r2=1958 r3=2090 bottom=2223 ; x step 99 from 49
# case1: الت  (ا 544,1958 ; ل 445,1958 ; ت 643,1958)
tap 544 1958; tap 445 1958; tap 643 1958; pause 2; shot 10-case1-alt; clear_field
# case2: شكرا (ش49,1958 ك940,1958 ر346,2090 ا544,1958)
tap 49 1958; tap 940 1958; tap 346 2090; tap 544 1958; pause 2; shot 11-case2-shukran; clear_field
# case3: إن شاء اللخ + space tap (إ long-press ا approx: tap ا; ن742,1958 ; space; ش49,1958 ا544,1958 ء148,2090 ; space; ا544 ل445 ل445 خ841,1825 ; spacebar)
tap 544 1958; tap 742 1958; tap 565 2223; tap 49 1958; tap 544 1958; tap 148 2090; tap 565 2223; tap 544 1958; tap 445 1958; tap 445 1958; tap 841 1825; pause 2; shot 12-case3-before-space; tap 565 2223; pause 2; shot 12b-case3-after-space; clear_field
# case4a: هراجع، (ه742,1825 ر346,2090 ا544,1958 ج1039,1825 ع643,1825 ، bottom comma 148,2223)
tap 742 1825; tap 346 2090; tap 544 1958; tap 1039 1825; tap 643 1825; tap 148 2223; pause 2; shot 13-case4a-haraj3; clear_field
# case4b: بيروق (ب346,1958 ي247,1958 ر346,2090 و643,2090 ق346,1825)
tap 346 1958; tap 247 1958; tap 346 2090; tap 643 2090; tap 346 1825; pause 2; shot 13b-case4b-bayruq; clear_field
# case5a: معبش، (م841,1958 ع643,1825 ب346,1958 ش49,1958 ،148,2223)
tap 841 1958; tap 643 1825; tap 346 1958; tap 49 1958; tap 148 2223; pause 2; shot 14-case5a-ma3bsh; clear_field
# case5b: مغلش (م841,1958 غ544,1825 ل445,1958 ش49,1958)
tap 841 1958; tap 544 1825; tap 445 1958; tap 49 1958; pause 2; shot 14b-case5b-mghlsh; clear_field

echo "== English case =="
adb shell input swipe 565 2200 765 2200 300; pause 2; shot 15-lang-after-swipe1
adb shell input touchscreen tap 540 1162; pause 2
adb shell input text "going"; pause 1; tap 565 2223; pause 1; adb shell input text "to"; pause 2; shot 16-case6-before-space
tap 565 2223; pause 2; shot 16b-case6-after-space; clear_field

echo "== French/German cases =="
adb shell input swipe 565 2200 765 2200 300; pause 2; shot 17-lang-francais
adb shell input touchscreen tap 540 1162; pause 2
adb shell input text "merci"; pause 1; tap 565 2223; pause 2; shot 17b-merci-fr; clear_field
adb shell input swipe 565 2200 765 2200 300; pause 2
adb shell input swipe 565 2200 765 2200 300; pause 2; shot 17-lang-deutsch
adb shell input touchscreen tap 540 1162; pause 2
adb shell input text "danke"; pause 1; tap 565 2223; pause 2; shot 17c-danke-de; clear_field

echo "== logcat (app + IME) =="
adb logcat -d > shots/logcat.txt
grep -iE "glass|AndroidRuntime|FATAL" shots/logcat.txt | tail -50 > shots/logcat-filtered.txt || true
ls -la shots
if grep -E "FATAL EXCEPTION" -A3 shots/logcat.txt | grep -q "com.glass.keyboard"; then
  fail "the app crashed (see shots/logcat-filtered.txt)"
fi
echo "done"
