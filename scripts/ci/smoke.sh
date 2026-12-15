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

# Like tap_text but scrolls the open page (lower part of the screen) until the node is on screen.
tap_scroll() {
  local i
  for i in $(seq 1 12); do
    tap_text "$1" "${2:-sub}" && return 0
    adb shell input swipe $((W / 2)) $((H * 92 / 100)) $((W / 2)) $((H * 70 / 100)) 350
    sleep 1
  done
  return 1
}

scroll_top() {
  local i
  for i in 1 2 3 4 5 6; do
    adb shell input swipe $((W / 2)) $((H * 72 / 100)) $((W / 2)) $((H * 95 / 100)) 200
  done
  sleep 1
}

shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/$1.xml" >/dev/null 2>&1; }

# Opens a feature from the home grid, takes a screenshot, and returns to the grid with the Back key.
open_feature() {
  if tap_scroll "$1" exact; then
    sleep 2
    shot "$2"
    return 0
  fi
  return 1
}

close_feature() {
  adb shell input keyevent KEYCODE_BACK
  sleep 1
}

adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/ui-launch.xml" >/dev/null 2>&1

sleep 6
adb exec-out screencap -p > "$OUT/01b-youtube.png"

tap_text "Thu nhỏ" exact
sleep 4
shot 01c-mini
tap_text "Mở rộng" exact
sleep 3
shot 01d-grid

# Mic power button on the karaoke strip.
tap_text "Bật mic" exact
sleep 6
shot 02-engine-started
dump ui-engine-started

# The first time the mic goes live the app asks, by itself, to hear the player (Auto-Tune follows the music's key).
adb shell dumpsys window 2>/dev/null | grep -iE "mCurrentFocus" | head -2 > "$OUT/focus-after-start.txt"
dump ui-capture-dialog
for label in "Start now" "Start" "Share screen" "Next"; do
  tap_text "$label" exact && break
done
sleep 4
shot 02a-capture-accepted

# Live-stream pad row under the karaoke strip: laugh, applause, then stop everything.
tap_text "Cười" exact && { sleep 1; shot 02b-pad-laugh; }
tap_text "Pháo tay" exact
sleep 1
tap_text "Dừng" exact
sleep 1

# A video link shared to the app must open and start by itself in the small player (no full screen needed).
adb shell am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "https://youtu.be/dQw4w9WgXcQ" -n "$PKG/com.cubaselive.mini.MainActivity" >/dev/null 2>&1
sleep 20
shot 02b2-youtube-small-20s
sleep 25
shot 02c-youtube-small-45s
dump ui-youtube-small
python3 - "$OUT/ui-youtube-small.xml" <<'PY' > "$OUT/key-chip.txt"
import sys, xml.etree.ElementTree as ET
try:
    tree = ET.parse(sys.argv[1])
except Exception:
    print("no ui dump"); sys.exit(0)
for node in tree.iter("node"):
    for field in ("text", "content-desc"):
        t = node.get(field) or ""
        if "theo nhạc" in t or "chờ nhạc" in t or "nghe nhạc" in t.lower() or "dò tông" in t:
            print(field + ": " + t)
PY
echo "--- key chip / listen row after 45 s of the video:"; cat "$OUT/key-chip.txt"

# Shrink the player so each feature page has room in the screenshots.
tap_text "Thu nhỏ" exact
sleep 3

# Auto page: start the voice assistant (the emulator mic is silent, so it must end in a clear message).
if open_feature "Auto giọng" 03-auto-page; then
  tap_scroll "BẮT ĐẦU NGHE GIỌNG" || true
  sleep 3
  shot 03b-auto-listening
  sleep 10
  shot 03c-auto-result
  dump ui-auto-result
  close_feature
fi

# Device page: engine controls and the latency probe.
if open_feature "Thiết bị" 04-device-page; then
  tap_scroll "Đo độ trễ" && { sleep 7; shot 04b-probe; }
  close_feature
fi

# Backing page: playback capture (already on after the automatic prompt; turn it on here if the prompt was missed).
if open_feature "Nhạc nền" 05-backing-page; then
  tap_scroll "BẬT NGHE NHẠC YOUTUBE" && {
    sleep 4
    shot 05b-capture-dialog
    for label in "Start now" "Start" "Share screen" "Next"; do
      tap_text "$label" exact && break
    done
    sleep 5
  }
  shot 05c-capture-state
  dump ui-capture-after
  close_feature
fi

# One page per remaining feature, to make sure each opens and draws.
for pair in "Auto-Tune:06-autotune" "Hòa âm:06-harmony" "EQ:06-eq" "Vang:06-reverb" "Khử ồn:06-gate" "Nén giọng:06-compressor" "Âm lượng:06-mixer" "Preset:06-presets" "Thu âm:06-record"; do
  label=${pair%%:*}
  name=${pair##*:}
  if open_feature "$label" "$name"; then close_feature; else echo "TILE NOT FOUND: $label"; fi
done

# Custom sound pads.
if open_feature "Hiệu ứng" 07-sfx-page; then
  tap_scroll "Dun dun" exact && { sleep 2; shot 07c-sfx-fun; }
  tap_scroll "Chỉnh pad" exact && { sleep 2; shot 07b-sfx-edit; }
  close_feature
fi

tap_text "Mở rộng" exact
sleep 3

# Full screen without an open video must fail politely, not crash.
tap_text "Toàn màn hình" exact
sleep 3
shot 08-fullscreen-try

# Landscape: player on the left, strip and grid on the right.
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 4
shot 09-landscape
adb shell settings put system user_rotation 0
adb shell settings put system accelerometer_rotation 1
sleep 3

# Picture-in-picture: leave the app with the engine running.
adb shell input keyevent KEYCODE_HOME
sleep 4
shot 10-pip
adb shell dumpsys activity activities 2>/dev/null | grep -iE "pip|PictureInPicture" | head -20 > "$OUT/pip-dump.txt"

adb logcat -d > "$OUT/logcat.txt"
adb shell am force-stop "$PKG"
adb shell run-as "$PKG" cat files/logs/engine.log > "$OUT/engine.log" 2>/dev/null || true
grep -E "\[YouTube\]|\[Capture\]|\[Key\]" "$OUT/engine.log" | tail -40 > "$OUT/youtube-probe.txt" || true
echo "--- YouTube / capture lines of the app log:"; cat "$OUT/youtube-probe.txt"

if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then
  echo "CRASH" | tee "$OUT/result.txt"
  grep -A25 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -60
  exit 1
fi
echo "OK" | tee "$OUT/result.txt"
