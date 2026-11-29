#!/usr/bin/env bash
set -euo pipefail
mkdir -p runtime-report
PKG=com.aistudio.pandubabu.omega.v19ultra
ACT="$PKG/com.example.MainActivity"
APK=out/JARVIS-INFINITY-V111-ULTRA-VOICE-LIQUID-SAPPHIRE.apk
DEBUG=app/build/outputs/apk/debug/app-debug.apk
TEST=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
collect() {
  adb shell run-as "$PKG" rm -f cache/ci-gemini-key >/dev/null 2>&1 || true
  adb logcat -d -v threadtime > runtime-report/logcat.txt 2>&1 || true
  adb shell dumpsys meminfo "$PKG" > runtime-report/memory.txt 2>&1 || true
  adb shell dumpsys cpuinfo > runtime-report/cpu.txt 2>&1 || true
  adb shell getprop > runtime-report/device.txt 2>&1 || true
}
trap collect EXIT
 : > runtime-report/test-results.txt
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
echo "PASS install-launch-settings-resume" >> runtime-report/test-results.txt
# Actual tab selections are checked in UI hierarchy and captured for review.
for tab in Home Dashboard "AI Brain" Voice Control Settings; do
  slug=$(echo "$tab" | tr '[:upper:] ' '[:lower:]-')
  tap_label "$tab" "runtime-report/before-$slug.xml"
  adb shell uiautomator dump /sdcard/runtime-ui.xml >/dev/null
  adb pull /sdcard/runtime-ui.xml "runtime-report/tab-$slug.xml" >/dev/null
  python3 - "runtime-report/tab-$slug.xml" "$tab" <<'PY'
import sys,xml.etree.ElementTree as E
root=E.parse(sys.argv[1])
assert any(n.get("selected")=="true" and any(c.get("content-desc")==sys.argv[2] for c in n.iter("node")) for n in root.iter("node")), "Tab not selected: "+sys.argv[2]
PY
  adb exec-out screencap -p > "runtime-report/tab-$slug.png"
  echo "PASS tab-$slug" >> runtime-report/test-results.txt
done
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
run_test settings-persistence 'com.example.MasterFeatureRuntimeTest#settingsPersistence'
run_test slot-policy 'com.example.MasterFeatureRuntimeTest#apiSlotRecoveryPolicy'
run_test ack-chime 'com.example.MasterFeatureRuntimeTest#ackChimeReaction'
run_test cached-spoken-ack 'com.example.MasterFeatureRuntimeTest#cachedSpokenAckPlayback'
run_test explicit-local-command 'com.example.MasterFeatureRuntimeTest#explicitLocalCommandExecution'
run_test waveform-pipeline 'com.example.MasterFeatureRuntimeTest#waveformSignalPipeline'
run_test volume-battery 'com.example.MasterFeatureRuntimeTest#mediaVolumeAndBattery'
run_test brain-routing 'com.example.MasterFeatureRuntimeTest#masterBrainRouting'
run_test scheduled-lifecycle 'com.example.MasterFeatureRuntimeTest#scheduledAutomationLifecycle'
run_test scheduled-worker 'com.example.MasterFeatureRuntimeTest#scheduledWorkerExecution'
run_test smart-notifications 'com.example.MasterFeatureRuntimeTest#smartNotificationCapture'
run_test accessibility-navigation 'com.example.ExtendedFeatureRuntimeTest#accessibilityNavigation'
# Only the disposable debug emulator receives the already authorized CI credential.
# Never pass secrets as command arguments, print them, include them in APKs or retain them in artifacts.
if [ -n "${JARVIS_CI_GEMINI_KEY:-}" ]; then
  set +x
  printf '%s' "$JARVIS_CI_GEMINI_KEY" | adb shell -T "run-as $PKG sh -c 'umask 077; mkdir -p cache; cat > cache/ci-gemini-key'"
  run_test live-model-discovery 'com.example.ExtendedFeatureRuntimeTest#liveModelDiscovery'
  run_test grounded-search 'com.example.ExtendedFeatureRuntimeTest#groundedSearch'
  run_test deep-reasoning 'com.example.ExtendedFeatureRuntimeTest#deepReasoning'
  run_test image-understanding 'com.example.ExtendedFeatureRuntimeTest#imageUnderstanding'
  run_test multi-turn-text 'com.example.ExtendedFeatureRuntimeTest#multiTurnTextContext'
  adb shell run-as "$PKG" rm -f cache/ci-gemini-key
  unset JARVIS_CI_GEMINI_KEY
fi
if [ "${JARVIS_ULTIMATE:-false}" = "true" ]; then
  run_test stress-1000 'com.example.UltimateQaRuntimeTest#seededCommandPolicyStress'
  run_test safety-policy 'com.example.UltimateQaRuntimeTest#privacyAndExecutionBounds'
  # No destructive actions, no real personal calls/messages, no external request spam.
  adb shell am start -W -n "$ACT" > runtime-report/network-launch.txt
  network_pid=$(adb shell pidof "$PKG" | tr -d '\r')
  adb shell svc wifi disable
  adb shell svc data disable
  sleep 5
  adb shell input keyevent KEYCODE_HOME
  adb shell am start -W -n "$ACT" >> runtime-report/network-launch.txt
  offline_pid=$(adb shell pidof "$PKG" | tr -d '\r')
  adb shell svc wifi enable
  adb shell svc data enable
  sleep 8
  adb shell am start -W -n "$ACT" >> runtime-report/network-launch.txt
  online_pid=$(adb shell pidof "$PKG" | tr -d '\r')
  if [ -n "$network_pid" ] && [ "$network_pid" = "$offline_pid" ] && [ "$network_pid" = "$online_pid" ]; then
    echo "PASS network-toggle-survival" >> runtime-report/test-results.txt
  else
    echo "FAIL network-toggle-survival" >> runtime-report/test-results.txt; failures=$((failures+1))
  fi
fi
# Ultimate default: 10-minute endurance; explicit manual extended run: 60 minutes.
if [ "${JARVIS_LONG_SOAK:-false}" = "true" ]; then soak=3600; elif [ "${JARVIS_ULTIMATE:-false}" = "true" ]; then soak=600; else soak=60; fi
adb shell am start -W -n "$ACT" > runtime-report/soak-launch.txt
pid=$(adb shell pidof "$PKG" | tr -d '\r')
if [ -z "$pid" ]; then
  echo "FAIL stability-${soak}s" >> runtime-report/test-results.txt; failures=$((failures+1))
else
  start=$SECONDS
  end=$((start+soak))
  checkpoint60=false
  checkpoint600=false
  stable=true
  while [ "$SECONDS" -lt "$end" ]; do
    adb shell input keyevent KEYCODE_HOME
    sleep 5
    adb shell am start -W -n "$ACT" >/dev/null
    if [ "$(adb shell pidof "$PKG" | tr -d '\r')" != "$pid" ]; then stable=false; break; fi
    adb shell dumpsys meminfo "$PKG" >> runtime-report/soak-memory.txt
    sleep 5
    if [ "$(adb shell pidof "$PKG" | tr -d '\r')" != "$pid" ]; then stable=false; break; fi
    elapsed=$((SECONDS-start))
    if [ "$elapsed" -ge 60 ] && [ "$checkpoint60" = false ]; then
      echo "PASS stability-60s" >> runtime-report/test-results.txt
      checkpoint60=true
    fi
    if [ "$elapsed" -ge 600 ] && [ "$checkpoint600" = false ]; then
      echo "PASS stability-600s" >> runtime-report/test-results.txt
      checkpoint600=true
    fi
  done
  if [ "$stable" = true ]; then
    if [ "$soak" -gt 600 ]; then echo "PASS stability-${soak}s" >> runtime-report/test-results.txt; fi
  else echo "FAIL stability-${soak}s" >> runtime-report/test-results.txt; failures=$((failures+1)); fi
fi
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
echo "PASS: all mandatory Android 16 runtime checks" | tee runtime-report/summary.txt
