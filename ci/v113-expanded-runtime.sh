#!/usr/bin/env bash
set -euo pipefail
mkdir -p expanded-runtime
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
runner=$(adb shell pm list instrumentation | tr -d '\r' | sed -n 's/^instrumentation:\([^ ]*\) (target=com.aistudio.pandubabu.omega.v19ultra)$/\1/p' | head -1)
test -n "$runner"
failed=0
for method in newSettingsPersistAndToggleBothWays wakeTimestampSurvivesHandoff independentSpeakerOwnersDoNotReleaseEachOther; do
  log="expanded-runtime/$method.txt"
  if adb shell am instrument -w -r -e class "com.example.V113ExpandedRuntimeTest#$method" "$runner" | tee "$log" && grep -Eq 'OK \(1 test\)' "$log" && ! grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed' "$log"; then
    echo "PASS $method" | tee -a expanded-runtime/results.txt
  else
    echo "FAIL $method" | tee -a expanded-runtime/results.txt
    failed=1
  fi
done
adb logcat -d -b crash > expanded-runtime/crashes.txt
exit "$failed"
