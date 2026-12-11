#!/usr/bin/env bash
# Runs on the CI host while an emulator is booted. Installs the debug APK, launches it, taps through
# the main flow and leaves screenshots / logs in $OUT for the workflow to upload.
set -u
APK="${1:?apk path}"
OUT="${2:-smoke-out}"
PKG="com.cubaselive.mini.debug"
mkdir -p "$OUT"

adb wait-for-device
adb install -r "$APK" || { echo "INSTALL FAILED" | tee "$OUT/result.txt"; exit 1; }
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
adb logcat -c
adb shell am start -n "$PKG/com.cubaselive.mini.MainActivity"
sleep 8
adb exec-out screencap -p > "$OUT/01-launch.png"

# Taps the first UI node whose text or content-description matches $1 (substring).
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1
  python3 - "$1" "$OUT/ui.xml" <<'PY' > "$OUT/tap.txt"
import re, sys, xml.etree.ElementTree as ET
needle, path = sys.argv[1], sys.argv[2]
try:
    tree = ET.parse(path)
except Exception:
    sys.exit(1)
for node in tree.iter("node"):
    label = (node.get("text") or "") + "|" + (node.get("content-desc") or "")
    if needle.lower() in label.lower():
        m = re.findall(r"\d+", node.get("bounds"))
        x1, y1, x2, y2 = map(int, m)
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
sys.exit(1)
PY
  if [ $? -eq 0 ]; then
    read -r X Y < "$OUT/tap.txt"
    echo "tap '$1' at $X,$Y"
    adb shell input tap "$X" "$Y"
    return 0
  fi
  echo "NOT FOUND: $1"
  return 1
}

adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/ui-launch.xml" >/dev/null 2>&1

tap_text "BẬT ENGINE"
sleep 6
adb exec-out screencap -p > "$OUT/02-engine-started.png"

tap_text "Đo độ trễ"
sleep 7
adb exec-out screencap -p > "$OUT/03-probe.png"

W=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f1)
H=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f2)
for i in 1 2 3 4; do
  adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/4)) 400
  sleep 1
  adb exec-out screencap -p > "$OUT/04-scroll-$i.png"
done

adb logcat -d > "$OUT/logcat.txt"
adb shell run-as "$PKG" cat files/logs/engine.log > "$OUT/engine.log" 2>/dev/null || true

if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then
  echo "CRASH" | tee "$OUT/result.txt"
  grep -A25 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -60
  exit 1
fi
echo "OK" | tee "$OUT/result.txt"
