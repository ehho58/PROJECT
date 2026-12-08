#!/usr/bin/env bash
# Installs the APK on a running emulator, starts a run, paddles for a while and captures screenshots + logcat.
set -x
APK=$1
OUT=${2:-smoke}
mkdir -p "$OUT"
adb install -r "$APK"
adb logcat -c
adb shell am start -n com.upstream.paddlers/.MainActivity
sleep 25
adb exec-out screencap -p > "$OUT/1_title.png"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null
adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null
B=$(grep -o 'text="スタート"[^>]*bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' "$OUT/ui.xml" | grep -o '\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]')
echo "start bounds: $B"

X1=$(echo "$B" | sed -E 's/\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]/\1/'); Y1=$(echo "$B" | sed -E 's/\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]/\2/')
X2=$(echo "$B" | sed -E 's/\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]/\3/'); Y2=$(echo "$B" | sed -E 's/\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]/\4/')
adb shell input tap $(( (X1 + X2) / 2 )) $(( (Y1 + Y2) / 2 ))
sleep 3
SIZE=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1)
W=${SIZE%x*}; H=${SIZE#*x}
if [ "$W" -lt "$H" ]; then T=$W; W=$H; H=$T; fi
for i in $(seq 1 18); do
  adb shell input tap $(( W / 4 )) $(( H / 2 ))
  adb shell input tap $(( W * 3 / 4 )) $(( H / 2 ))
done
adb exec-out screencap -p > "$OUT/2_play.png"
for i in $(seq 1 25); do
  adb shell input tap $(( W / 4 )) $(( H / 2 ))
  adb shell input tap $(( W * 3 / 4 )) $(( H / 2 ))
done
adb exec-out screencap -p > "$OUT/3_play_later.png"
adb logcat -d > "$OUT/logcat.txt"
grep -E "FATAL EXCEPTION|AndroidRuntime: |com.upstream.paddlers.*(Exception|Error)" "$OUT/logcat.txt" | head -40 > "$OUT/crashes.txt" || true
pidof_out=$(adb shell pidof com.upstream.paddlers)
echo "pid after test: '$pidof_out'" | tee "$OUT/alive.txt"
cat "$OUT/crashes.txt"
# Print downscaled screenshots as base64 so they can be read from the job log.
for f in "$OUT"/*.png; do
  python3 - "$f" <<'PY'
import sys, base64, subprocess
from pathlib import Path
p = Path(sys.argv[1])
try:
    from PIL import Image
    im = Image.open(p).convert('RGB')
    if im.width < im.height: im = im.rotate(90, expand=True)
    im.thumbnail((960, 960))
    out = p.with_suffix('.jpg'); im.save(out, quality=70)
    data = out.read_bytes()
except Exception as e:
    data = p.read_bytes()
print(f"==SHOT {p.name} BEGIN==")
b = base64.b64encode(data).decode()
for i in range(0, len(b), 4000): print(b[i:i+4000])
print(f"==SHOT {p.name} END==")
PY
done
