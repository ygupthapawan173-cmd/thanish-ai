#!/usr/bin/env bash
set -euo pipefail
# This mode runs only on public, already-signed APKs. No signing keys required.
if [[ "${1:-}" == "--delta" ]]; then
  python3 - "${2:?base APK}" "${3:?target APK}" "${4:?output patch}" <<'PY'
import gzip, hashlib, mmap, os, pathlib, struct, sys, zipfile
base, target, patch = map(pathlib.Path, sys.argv[1:])
limit = 512 * 1024 * 1024
assert 0 < base.stat().st_size <= limit and 0 < target.stat().st_size <= limit
def ranges(path, data):
    with zipfile.ZipFile(path) as z:
        result = {}
        for entry in z.infolist():
            at = entry.header_offset
            assert data[at:at+4] == b"PK\x03\x04"
            name_len, extra_len = struct.unpack_from("<HH", data, at + 26)
            start = at + 30 + name_len + extra_len
            end = start + entry.compress_size
            assert 0 <= start <= end <= len(data)
            assert entry.filename not in result
            result[entry.filename] = (start, end)
        return result
def chunks(a, start, end):
    while start < end:
        next_at = min(end, start + 65536)
        yield a[start:next_at]
        start = next_at
with base.open("rb") as bf, target.open("rb") as tf:
    with mmap.mmap(bf.fileno(), 0, access=mmap.ACCESS_READ) as old, mmap.mmap(tf.fileno(), 0, access=mmap.ACCESS_READ) as new:
        old_entries, new_entries = ranges(base, old), ranges(target, new)
        copies = []
        for name, (start, end) in new_entries.items():
            if name not in old_entries or start == end:
                continue
            a, b = old_entries[name]
            if end-start == b-a and all(x == y for x,y in zip(chunks(old,a,b),chunks(new,start,end))):
                copies.append((start, end, a))
        with gzip.open(patch, "wb", compresslevel=6) as out:
            out.write(b"JARDLT01" + struct.pack(">Q", len(new)))
            cursor = 0
            def literal(start, end):
                if start < end:
                    out.write(b"\x02" + struct.pack(">Q", end-start))
                    for block in chunks(new,start,end):
                        out.write(block)
            for start, end, offset in sorted(copies):
                assert cursor <= start < end
                literal(cursor,start)
                out.write(b"\x01" + struct.pack(">QQ", offset,end-start))
                cursor = end
            literal(cursor,len(new))
            out.write(b"\x00")
        # Independently decode the generated patch and compare every reconstructed byte.
        def exact(stream,n):
            value = stream.read(n)
            assert len(value) == n
            return value
        with gzip.open(patch,"rb") as delta:
            assert exact(delta,8) == b"JARDLT01"
            assert struct.unpack(">Q",exact(delta,8))[0] == len(new)
            cursor = 0
            while True:
                op = exact(delta,1)
                if op == b"\x00":
                    assert cursor == len(new) and not delta.read(1)
                    break
                assert op in (b"\x01",b"\x02")
                offset = struct.unpack(">Q",exact(delta,8))[0] if op == b"\x01" else 0
                count = struct.unpack(">Q",exact(delta,8))[0]
                assert 0 < count <= len(new)-cursor
                if op == b"\x01":
                    assert offset+count <= len(old)
                while count:
                    n = min(count,65536)
                    data = old[offset:offset+n] if op == b"\x01" else exact(delta,n)
                    assert data == new[cursor:cursor+n]
                    offset += n
                    cursor += n
                    count -= n
if patch.stat().st_size >= target.stat().st_size:
    patch.unlink()
    print("Delta omitted: no download saving")
else:
    print("Verified exact delta:", patch.stat().st_size, "of", target.stat().st_size, "bytes")
PY
  exit 0
fi
# Owner-controlled signing, never print or store secrets in source/artifacts.
: "${RELEASE_KEYSTORE_BASE64:?Missing owner keystore}"
: "${RELEASE_KEYSTORE_PASSWORD:?Missing keystore password}"
: "${RELEASE_KEY_ALIAS:?Missing key alias}"
: "${RELEASE_KEY_PASSWORD:?Missing key password}"
: "${RELEASE_CERT_SHA256:?Missing pinned owner certificate SHA256}"
: "${ANDROID_HOME:?Missing Android SDK}"
[[ "$RELEASE_CERT_SHA256" =~ ^[a-fA-F0-9]{64}$ ]]
T=$(mktemp -d); chmod 700 "$T"; trap 'rm -rf "$T"' EXIT
umask 077
printf '%s' "$RELEASE_KEYSTORE_BASE64" | base64 -d > "$T/owner.jks"
unset RELEASE_KEYSTORE_BASE64
BT="$ANDROID_HOME/build-tools/35.0.0"
# The caller has already assembled the unsigned release after mandatory tests.
test -s app/build/outputs/apk/release/app-release-unsigned.apk
"$BT/zipalign" -P 16 -f 4 app/build/outputs/apk/release/app-release-unsigned.apk "$T/aligned.apk"
"$BT/apksigner" sign --ks "$T/owner.jks" --ks-key-alias "$RELEASE_KEY_ALIAS" --ks-pass env:RELEASE_KEYSTORE_PASSWORD --key-pass env:RELEASE_KEY_PASSWORD --out "$T/signed.apk" "$T/aligned.apk"
"$BT/zipalign" -c -P 16 4 "$T/signed.apk"
"$BT/apksigner" verify --verbose --print-certs "$T/signed.apk" > "$T/cert.txt"
actual=$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' "$T/cert.txt" | tr '[:upper:]' '[:lower:]')
[[ "$actual" == "${RELEASE_CERT_SHA256,,}" ]]
[[ $(grep -c '^Signer #[0-9]* certificate SHA-256 digest:' "$T/cert.txt") == 1 ]]
"$BT/aapt" dump badging "$T/signed.apk" | grep -F "name='com.aistudio.pandubabu.omega.v19ultra'"
"$BT/aapt" dump badging "$T/signed.apk" | grep -F "versionName='V113 PREMIUM VOICE INTELLIGENCE'"
if [[ -n "${JARVIS_FINAL_RUN_NUMBER:-}" ]]; then
  [[ "$JARVIS_FINAL_RUN_NUMBER" =~ ^[1-9][0-9]{0,9}$ ]]
  "$BT/aapt" dump badging "$T/signed.apk" | grep -F "versionCode='$((121+JARVIS_FINAL_RUN_NUMBER))'"
fi
mkdir -p "${1:?Specify output directory}"
cp "$T/signed.apk" "$1/JARVIS-INFINITY-V113-PREMIUM-VOICE-INTELLIGENCE.apk"
(cd "$1"; sha256sum JARVIS-INFINITY-V113-PREMIUM-VOICE-INTELLIGENCE.apk > SHA256SUMS.txt)
