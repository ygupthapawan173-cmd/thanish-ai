#!/usr/bin/env bash
set -euo pipefail
# Non-commercial test only. Pinned upstream release and expected asset sizes.
p=app/src/main/assets/neural-wake
mkdir -p "$p"
base=https://github.com/dscripka/openWakeWord/releases/download/v0.5.1
for name in melspectrogram.onnx embedding_model.onnx hey_jarvis_v0.1.onnx; do
  curl --fail --location --proto '=https' --retry 2 --max-time 120 "$base/$name" -o "$p/$name"
  case "$name" in
    melspectrogram.onnx) expected=1087958 ;;
    embedding_model.onnx) expected=1326578 ;;
    hey_jarvis_v0.1.onnx) expected=1271370 ;;
  esac
  test "$(wc -c < "$p/$name")" -eq "$expected"
  (cd "$p"; sha256sum "$name" | cut -d' ' -f1 > "$name.sha256")
done
cat > "$p/MODEL-NOTICE.txt" <<'NOTICE'
openWakeWord upstream v0.5.1 model files, unmodified.
https://github.com/dscripka/openWakeWord
Pretrained classifier license: CC BY-NC-SA 4.0 (non-commercial).
https://creativecommons.org/licenses/by-nc-sa/4.0/
No production or commercial rights are asserted. Verify all model licenses before redistribution.
NOTICE

# Reuse the existing fixed local acknowledgement; no TTS or network audio.
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
python3 - "$tmp/yes_boss.mp3" <<'PY'
from pathlib import Path
import base64, re, sys
source = Path("app/src/main/java/com/example/voice/PreloadedAckPlayer.kt").read_text()
encoded = re.search(r'private const val YES_BOSS_MP3 = "([A-Za-z0-9+/=]+)"', source)
assert encoded is not None
audio = base64.b64decode(encoded.group(1), validate=True)
assert len(audio) == 1368
Path(sys.argv[1]).write_bytes(audio)
PY
mkdir -p app/src/main/res/raw
ffmpeg -nostdin -v error -y -i "$tmp/yes_boss.mp3" -ac 1 -c:a libvorbis app/src/main/res/raw/yes_boss.ogg
ffprobe -v error -show_entries format=duration -of default=noprint_wrappers=1:nokey=1 app/src/main/res/raw/yes_boss.ogg | awk '{ if ($1 <= 0 || $1 > 0.8) exit 1; ok=1 } END { if (!ok) exit 1 }'
