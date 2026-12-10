#!/usr/bin/env bash
set -euo pipefail
# Official Vosk mobile English model; APK binaries are not copied from Elite CAM.
p=app/src/main/assets/vosk-wake
model_tmp="$(mktemp -d)"
trap 'rm -rf "$model_tmp"' EXIT
curl --fail --location --proto '=https' --retry 2 --max-time 180 \
  https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip -o "$model_tmp/model.zip"
unzip -tq "$model_tmp/model.zip"
unzip -q "$model_tmp/model.zip" -d "$model_tmp"
model="$model_tmp/vosk-model-small-en-us-0.15"
test -s "$model/am/final.mdl"
test -s "$model/graph/HCLr.fst"
test -s "$model/graph/Gr.fst"
rm -rf "$p"
mkdir -p "$p"
cp -a "$model/." "$p/"
printf '%s\n' 'Vosk mobile English model 0.15, Apache 2.0: https://alphacephei.com/vosk/models' > "$p/MODEL-NOTICE.txt"
# Optional local owner-speaker verification model (Apache 2.0, official versioned Vosk asset).
curl --fail --location --proto '=https' --retry 2 --max-time 180 \
  https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip -o "$model_tmp/speaker.zip"
unzip -tq "$model_tmp/speaker.zip"
unzip -q "$model_tmp/speaker.zip" -d "$model_tmp"
spk="$model_tmp/vosk-model-spk-0.4"
for file in mfcc.conf final.ext.raw mean.vec transform.mat; do test -s "$spk/$file"; done
rm -rf app/src/main/assets/vosk-speaker
mkdir -p app/src/main/assets/vosk-speaker
cp -a "$spk/." app/src/main/assets/vosk-speaker/
printf '%s\n' 'Vosk speaker model 0.4, Apache 2.0: https://alphacephei.com/vosk/models' > app/src/main/assets/vosk-speaker/MODEL-NOTICE.txt
# Remove stale generated assets from previous local builds.
rm -rf app/src/main/assets/vosk-wake-te
# Reuse the existing fixed local acknowledgement; no TTS or network audio.
tmp="$(mktemp -d)"
trap 'rm -rf "$model_tmp" "$tmp"' EXIT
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
ffmpeg -nostdin -v error -y -i "$tmp/yes_boss.mp3" -ac 1 -ar 24000 -c:a pcm_s16le app/src/main/res/raw/yes_boss.wav
ffprobe -v error -show_entries format=duration -of default=noprint_wrappers=1:nokey=1 app/src/main/res/raw/yes_boss.wav | awk '{ if ($1 <= 0 || $1 > 0.8) exit 1; ok=1 } END { if (!ok) exit 1 }'
