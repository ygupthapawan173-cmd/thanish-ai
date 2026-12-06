#!/usr/bin/env bash
set -euo pipefail
mkdir -p compatibility-report
PKG=com.aistudio.pandubabu.omega.v19ultra
ACT="$PKG/com.example.MainActivity"
collect() {
  adb logcat -d -b crash > compatibility-report/crashes.txt 2>&1 || true
  adb shell dumpsys meminfo "$PKG" > compatibility-report/memory.txt 2>&1 || true
  adb shell getprop ro.build.version.sdk > compatibility-report/api.txt 2>&1 || true
}
trap collect EXIT
adb wait-for-device
adb logcat -c
adb shell input keyevent 82
adb install -r -g "${1:-candidate/JARVIS-INFINITY-V111-ULTRA-VOICE-LIQUID-SAPPHIRE.apk}"
adb shell am force-stop "$PKG"
adb shell am start -W -n "$ACT" | tee compatibility-report/cold-launch.txt
grep -q 'Status: ok' compatibility-report/cold-launch.txt
sleep 5
pid=$(adb shell pidof "$PKG" | tr -d '\r')
test -n "$pid"
adb shell input keyevent KEYCODE_HOME
sleep 3
adb shell am start -W -n "$ACT" | tee compatibility-report/resume.txt
grep -q 'Status: ok' compatibility-report/resume.txt
test "$(adb shell pidof "$PKG" | tr -d '\r')" = "$pid"
adb exec-out screencap -p > compatibility-report/home.png
adb logcat -d -b crash > compatibility-report/crashes.txt
if grep -F "$PKG" compatibility-report/crashes.txt; then exit 1; fi
echo "PASS install, cold launch, background/resume; not full voice qualification" | tee compatibility-report/status.txt
