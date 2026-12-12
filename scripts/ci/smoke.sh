#!/usr/bin/env bash
# Runs on the CI host while an emulator is booted. Installs the debug APK, launches it, taps through
# the main flow and leaves screenshots / logs in $OUT for the workflow to upload.
set -u
APK="${1:?apk path}"
OUT="${2:-smoke-out}"
PKG="${3:-com.cubaselive.mini.debug}"
mkdir -p "$OUT"

adb wait-for-device
adb install -r "$APK" || { echo "INSTALL FAILED" | tee "$OUT/result.txt"; exit 1; }
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
adb logcat -c

SIZE=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
W=${SIZE%x*}
H=${SIZE#*x}

adb shell am start -n "$PKG/com.cubaselive.mini.MainActivity"
sleep 12
adb exec-out screencap -p > "$OUT/01-launch.png"

# Taps the first on-screen UI node whose text or content-description matches $1.
# Substring match by default, exact match when $2 is "exact".
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1
  python3 - "$1" "$OUT/ui.xml" "${2:-sub}" "$W" "$H" <<'PY' > "$OUT/tap.txt"
import re, sys, xml.etree.ElementTree as ET
needle, path, mode, w, h = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
try:
    tree = ET.parse(path)
except Exception:
    sys.exit(1)
needle = needle.lower()
for node in tree.iter("node"):
    parts = [(node.get("text") or "").lower(), (node.get("content-desc") or "").lower()]
    hit = any(p == needle for p in parts) if mode == "exact" else any(needle in p for p in parts)
    if not hit:
        continue
    x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", node.get("bounds")))
    cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
    if 0 < cx < w and 0 < cy < h - 24:
        print(cx, cy)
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

# Like tap_text but scrolls the panel list until the node is on screen.
tap_scroll() {
  local i
  for i in 1 2 3 4 5 6 7 8; do
    tap_text "$1" "${2:-sub}" && return 0
    adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 3)) 350
    sleep 1
  done
  return 1
}

scroll_top() {
  local i
  for i in 1 2 3 4 5 6 7 8 9 10; do
    adb shell input swipe $((W / 2)) $((H / 4)) $((W / 2)) $((H * 4 / 5)) 250
  done
  sleep 1
}

adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/ui-launch.xml" >/dev/null 2>&1

sleep 6
adb exec-out screencap -p > "$OUT/01b-youtube.png"

tap_text "Thu nhỏ" exact
sleep 4
adb exec-out screencap -p > "$OUT/01c-mini.png"

tap_scroll "BẬT ENGINE"
sleep 6
adb exec-out screencap -p > "$OUT/02-engine-started.png"

scroll_top
tap_scroll "BẬT THU NHẠC NỀN"
sleep 4
adb exec-out screencap -p > "$OUT/05-capture-dialog.png"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/ui-capture-dialog.xml" >/dev/null 2>&1
for label in "Start now" "Start" "Share screen" "Next"; do
  tap_text "$label" exact && break
done
sleep 5
adb exec-out screencap -p > "$OUT/06-capture-after.png"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/ui-capture-after.xml" >/dev/null 2>&1

scroll_top
tap_scroll "Đo độ trễ"
sleep 7
adb exec-out screencap -p > "$OUT/03-probe.png"

scroll_top
for i in 1 2 3 4; do
  adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 4)) 400
  sleep 1
  adb exec-out screencap -p > "$OUT/04-scroll-$i.png"
done

# Custom sound pads.
if tap_scroll "Chỉnh pad" exact; then
  sleep 2
  adb exec-out screencap -p > "$OUT/04b-sfx-edit.png"
fi

# Picture-in-picture: expand the player again, then leave the app with the engine running.
scroll_top
tap_text "Mở rộng" exact
sleep 3
adb shell input keyevent KEYCODE_HOME
sleep 4
adb exec-out screencap -p > "$OUT/07-pip.png"
adb shell dumpsys activity activities 2>/dev/null | grep -iE "pip|PictureInPicture" | head -20 > "$OUT/pip-dump.txt"

adb logcat -d > "$OUT/logcat.txt"
adb shell am force-stop "$PKG"
adb shell run-as "$PKG" cat files/logs/engine.log > "$OUT/engine.log" 2>/dev/null || true

if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then
  echo "CRASH" | tee "$OUT/result.txt"
  grep -A25 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -60
  exit 1
fi
echo "OK" | tee "$OUT/result.txt"
