#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
kotlinc -jvm-target 17 app/src/main/java/com/example/voice/PcmVadWindow.kt app/src/main/java/com/example/voice/AudioCapturePolicy.kt app/src/main/java/com/example/voice/MicLease.kt app/src/main/java/com/example/voice/VoiceLockContinuity.kt app/src/main/java/com/example/voice/VoiceSessionPolicy.kt app/src/main/java/com/example/ai/LiveRetryPolicy.kt app/src/main/java/com/example/autonomous/ReleaseVersionPolicy.kt app/src/main/java/com/example/omega/DailySchedulePolicy.kt ci/check-pcm-vad.kt -include-runtime -d "$T/check.jar"
java -jar "$T/check.jar"
