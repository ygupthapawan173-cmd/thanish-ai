#!/usr/bin/env bash
set -euo pipefail
mkdir -p runtime-report
PKG=com.aistudio.pandubabu.omega.v19ultra
ACT="$PKG/com.example.MainActivity"
APK="${1:-out/JARVIS-INFINITY-V113-PREMIUM-VOICE-INTELLIGENCE.apk}"
DEBUG=app/build/outputs/apk/debug/app-debug.apk
TEST=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
collect() {
  adb logcat -d -v threadtime > runtime-report/logcat.txt 2>&1 || true
  adb shell dumpsys meminfo "$PKG" > runtime-report/memory.txt 2>&1 || true
  adb shell dumpsys cpuinfo > runtime-report/cpu.txt 2>&1 || true
  adb shell getprop > runtime-report/device.txt 2>&1 || true
}
trap collect EXIT
# UiAutomator can return a null root during Compose transitions, sometimes with
# exit code zero. Never pull the previous hierarchy after such a failure.
dump_ui() {
  local dest="$1" attempt
  rm -f "$dest" "$dest.tmp"
  for attempt in 1 2 3 4 5 6; do
    adb shell rm -f /sdcard/runtime-ui.xml || return 1
    if adb shell uiautomator dump /sdcard/runtime-ui.xml >runtime-report/ui-dump-last.txt 2>&1 &&
       adb pull /sdcard/runtime-ui.xml "$dest.tmp" >/dev/null 2>&1 &&
       python3 - "$dest.tmp" <<'PY'
import sys,xml.etree.ElementTree as E
root=E.parse(sys.argv[1]).getroot()
assert root.tag=="hierarchy" and any(n.tag=="node" for n in root.iter())
PY
    then
      mv "$dest.tmp" "$dest"
      return 0
    fi
    rm -f "$dest.tmp"
    sleep 1
  done
  cat runtime-report/ui-dump-last.txt >&2
  echo "Unable to obtain a fresh UI hierarchy: $dest" >&2
  return 1
}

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
dump_ui runtime-report/home.xml
# Navigate via actual accessibility-visible coordinates, not hardcoded screen size.
tap_label() {
  local label="$1" file="$2" mode="${3:-label}"
  dump_ui "$file"
  local xy
  xy=$(python3 - "$file" "$label" "$mode" <<'PY'
import re,sys,xml.etree.ElementTree as E
for n in E.parse(sys.argv[1]).iter("node"):
    if (n.get("content-desc")==sys.argv[2] if sys.argv[3]=="nav" else (n.get("text")==sys.argv[2] or n.get("content-desc")==sys.argv[2])):
        b=list(map(int,re.findall(r'\d+',n.get("bounds",""))))
        if len(b)==4 and b[2]>b[0] and b[3]>b[1]:
            print((b[0]+b[2])//2,(b[1]+b[3])//2); break
else: raise SystemExit("Missing visible UI: "+sys.argv[2])
PY
)
  adb shell input tap $xy
  sleep 2
}
# This install used -g: verify only the pre-granted path, not permission denial.
if [ "${JARVIS_REQUIRE_ONBOARDING:-false}" = "true" ]; then
  python3 - runtime-report/home.xml <<'PY'
import sys,xml.etree.ElementTree as E
nodes=list(E.parse(sys.argv[1]).iter("node"))
assert not any(n.get("text")=="Activate JARVIS" for n in nodes), "Pre-granted permission setup unexpectedly blocked navigation"
assert any(n.get("content-desc")=="Settings" for n in nodes), "Navigation unavailable after launch"
PY
  echo "PASS onboarding-pregranted-navigation (native permission dialogs not tested)" >> runtime-report/test-results.txt
fi
# Current five-position dock: centre mic is an action, not a tab.
for tab in Home Chat Dashboard Settings; do
  slug=$(echo "$tab" | tr '[:upper:] ' '[:lower:]-')
  tap_label "$tab" "runtime-report/before-$slug.xml" nav
  dump_ui "runtime-report/tab-$slug.xml"
  python3 - "runtime-report/tab-$slug.xml" "$tab" <<'PY'
import sys,xml.etree.ElementTree as E
nodes=list(E.parse(sys.argv[1]).iter("node"))
assert any(n.get("selected")=="true" and any(c.get("content-desc")==sys.argv[2] for c in n.iter("node")) for n in nodes), "Tab not selected: "+sys.argv[2]
if sys.argv[2]=="Settings":
    assert any(n.get("text")=="Smart AI Intelligence" for n in nodes), "Settings master group unavailable"
if sys.argv[2]=="Dashboard":
    assert any(n.get("text")=="AI Bug Detector" for n in nodes), "Dashboard diagnostics unavailable"
PY
  adb exec-out screencap -p > "runtime-report/tab-$slug.png"
  echo "PASS tab-$slug" >> runtime-report/test-results.txt
done
adb shell input keyevent KEYCODE_HOME
sleep 3
adb shell am start -W -n "$ACT" | tee runtime-report/resume.txt
adb shell pidof "$PKG"
echo "PASS install-launch-settings-resume" >> runtime-report/test-results.txt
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
run_test retired-packs 'com.example.OfflineVoiceRuntimeTest#externalPacksAreDisabled'
run_test retired-wake 'com.example.WakeDeviceRuntimeTest#retiredNativeWakeEngineIsAbsent'
# Natural Telugu/English synthesis needs an owner-provisioned offline male voice;
# absent installed voice is not acoustic success. Test those on the target phone.
run_test wake-lifecycle 'com.example.WakeDeviceRuntimeTest#foregroundServiceSurvivesBackgroundAndScreenOff'
run_test english-model-load 'com.example.WakeDeviceRuntimeTest#packagedEnglishModelLoadsWithoutRetiredTeluguAssets'
run_test settings-persistence 'com.example.MasterFeatureRuntimeTest#settingsPersistence'
run_test slot-policy 'com.example.MasterFeatureRuntimeTest#apiSlotRecoveryPolicy'
run_test ack-chime 'com.example.MasterFeatureRuntimeTest#ackChimeReaction'
run_test cached-spoken-ack 'com.example.MasterFeatureRuntimeTest#cachedSpokenAckPlayback'
run_test explicit-local-command 'com.example.MasterFeatureRuntimeTest#explicitLocalCommandExecution'
run_test waveform-pipeline 'com.example.MasterFeatureRuntimeTest#waveformSignalPipeline'
run_test volume-battery 'com.example.MasterFeatureRuntimeTest#mediaVolumeAndBattery'
run_test expanded-settings 'com.example.V113ExpandedRuntimeTest#newSettingsPersistAndToggleBothWays'
run_test expanded-wake-handoff 'com.example.V113ExpandedRuntimeTest#wakeTimestampSurvivesHandoff'
run_test expanded-speaker-ownership 'com.example.V113ExpandedRuntimeTest#independentSpeakerOwnersDoNotReleaseEachOther'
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
# Bounded endurance: maximum 10 minutes. No 60-minute soak.
if [ "${JARVIS_ULTIMATE:-false}" = "true" ] || [ "${JARVIS_LONG_SOAK:-false}" = "true" ]; then soak=600; else soak=60; fi
adb shell am start -W -n "$ACT" > runtime-report/soak-launch.txt
pid=$(adb shell pidof "$PKG" | tr -d '\r')
if [ -z "$pid" ]; then
  echo "FAIL stability-${soak}s" >> runtime-report/test-results.txt; failures=$((failures+1))
else
  end=$((SECONDS+soak))
  stable=true
  while [ "$SECONDS" -lt "$end" ]; do
    adb shell input keyevent KEYCODE_HOME
    sleep 5
    adb shell am start -W -n "$ACT" >/dev/null
    if [ "$(adb shell pidof "$PKG" | tr -d '\r')" != "$pid" ]; then stable=false; break; fi
    adb shell dumpsys meminfo "$PKG" >> runtime-report/soak-memory.txt
    sleep 5
  done
  if [ "$stable" = true ]; then
    echo "PASS stability-${soak}s" >> runtime-report/test-results.txt
  else echo "FAIL stability" >> runtime-report/test-results.txt; failures=$((failures+1)); fi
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
