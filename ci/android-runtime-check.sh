#!/usr/bin/env bash
set -euo pipefail
mkdir -p runtime-report
PKG=com.aistudio.pandubabu.omega.v19ultra
ACT="$PKG/com.example.MainActivity"
APK=out/JARVIS-INFINITY-V111-ULTRA-VOICE-LIQUID-SAPPHIRE.apk
DEBUG=app/build/outputs/apk/debug/app-debug.apk
TEST=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
collect() {
  adb logcat -d -v threadtime > runtime-report/logcat.txt 2>&1 || true
  adb shell dumpsys meminfo "$PKG" > runtime-report/memory.txt 2>&1 || true
  adb shell dumpsys cpuinfo > runtime-report/cpu.txt 2>&1 || true
  adb shell getprop > runtime-report/device.txt 2>&1 || true
}
trap collect EXIT
adb wait-for-device
adb logcat -c
adb shell input keyevent 82
# Gate exact distributed APK installation and real launch.
adb install -r -g "$APK"
adb shell am start -W -n "$ACT" | tee runtime-report/launch.txt
grep -q 'Status: ok' runtime-report/launch.txt
sleep 6
adb shell pidof "$PKG"
adb shell dumpsys activity activities > runtime-report/activities.txt
grep -E "mResumedActivity|topResumedActivity" runtime-report/activities.txt | grep -F "$PKG"
adb exec-out screencap -p > runtime-report/home.png
adb shell uiautomator dump /sdcard/runtime-ui.xml >/dev/null
adb pull /sdcard/runtime-ui.xml runtime-report/home.xml >/dev/null
# Navigate via actual accessibility-visible coordinates, not hardcoded screen size.
tap_label() {
  local label="$1" file="$2"
  adb shell uiautomator dump /sdcard/runtime-ui.xml >/dev/null
  adb pull /sdcard/runtime-ui.xml "$file" >/dev/null
  local xy
  xy=$(python3 - "$file" "$label" <<'PY'
import re,sys,xml.etree.ElementTree as E
for n in E.parse(sys.argv[1]).iter("node"):
    if n.get("text")==sys.argv[2] or n.get("content-desc")==sys.argv[2]:
        b=list(map(int,re.findall(r'\d+',n.get("bounds",""))))
        if len(b)==4 and b[2]>b[0] and b[3]>b[1]:
            print((b[0]+b[2])//2,(b[1]+b[3])//2); break
else: raise SystemExit("Missing visible UI: "+sys.argv[2])
PY
)
  adb shell input tap $xy
  sleep 2
}
tap_label Settings runtime-report/before-settings.xml
tap_label "Voice Engine Preferences" runtime-report/settings.xml
adb shell uiautomator dump /sdcard/runtime-ui.xml >/dev/null
adb pull /sdcard/runtime-ui.xml runtime-report/voice.xml >/dev/null
grep -F "Offline HD Voice Packs" runtime-report/voice.xml
adb exec-out screencap -p > runtime-report/voice.png
adb shell input keyevent KEYCODE_HOME
sleep 3
adb shell am start -W -n "$ACT" | tee runtime-report/resume.txt
adb shell pidof "$PKG"
adb logcat -d -b crash > runtime-report/crashes-before-tests.txt
if grep -F "$PKG" runtime-report/crashes-before-tests.txt; then echo "App crashed"; exit 1; fi
# Owner release is smoke-tested above; instrumentation uses matching debug signature.
if ! cmp -s "$APK" "$DEBUG"; then
  adb uninstall "$PKG"
  adb install -r -g "$DEBUG"
fi
adb install -r -g "$TEST"
# Each test has a fresh instrumentation process. A native crash cannot suppress
# results for the other engines; failures are still mandatory release blockers.
failures=0
run_test() {
  local label="$1" class="$2" log="runtime-report/$1-instrumentation.txt"
  adb shell am force-stop "$PKG" || true
  if timeout 12m adb shell am instrument -w -r -e class "$class" "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee "$log" &&
     grep -Eq 'OK \(1 test\)' "$log" &&
     ! grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed' "$log"; then
    echo "PASS $label" | tee -a runtime-report/test-results.txt
  else
    echo "FAIL $label" | tee -a runtime-report/test-results.txt
    failures=$((failures+1))
    adb logcat -d -b crash > "runtime-report/$label-crash.txt" || true
    tail -n 100 "runtime-report/$label-crash.txt" || true
  fi
}
run_test telugu 'com.example.OfflineVoiceRuntimeTest#teluguNeural'
run_test kitten 'com.example.OfflineVoiceRuntimeTest#kittenEnglish'
run_test kokoro 'com.example.OfflineVoiceRuntimeTest#kokoroEnglish'
run_test synthetic-wake 'com.example.OfflineVoiceRuntimeTest#syntheticWake'
run_test mic 'com.example.WakeDeviceRuntimeTest#nativeMicStartsAndReleases'
run_test wake-lifecycle 'com.example.WakeDeviceRuntimeTest#foregroundServiceSurvivesBackgroundAndScreenOff'
for p in kitten kokoro telugu; do
  if ! adb exec-out run-as "$PKG" cat "files/runtime-$p.wav" > "runtime-report/$p.wav" || ! test -s "runtime-report/$p.wav"; then
    echo "FAIL $p missing WAV" | tee -a runtime-report/test-results.txt
    failures=$((failures+1))
  fi
done
if [ "$failures" -ne 0 ]; then
  echo "FAIL: $failures runtime checks failed; APK upload blocked" | tee runtime-report/summary.txt
  exit 1
fi
adb logcat -d -b crash > runtime-report/crashes-after-tests.txt
if grep -F "$PKG" runtime-report/crashes-after-tests.txt; then exit 1; fi
echo "PASS: Android 16 install, launch, Settings navigation, resume and all 3 neural inference/playback tests, synthetic wake and 2 native wake/mic lifecycle tests" | tee runtime-report/summary.txt
