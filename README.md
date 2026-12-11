# Cubase Live Mini

Studio thu âm và hát live trên Android, giao diện tối OLED, engine âm thanh C++ (Oboe) độ trễ thấp.
Mở app, cắm tai nghe, bật engine là hát được ngay với Gate + Compressor, pad hiệu ứng và ghi âm.

## Trạng thái

| Hạng mục | Trạng thái |
|---|---|
| Engine Oboe duplex 48 kHz, tự chỉnh buffer theo xrun | Xong |
| Quét và chọn mic / loa / tai nghe (dây, USB, Bluetooth SCO/BLE) | Xong |
| Đo độ trễ vòng bằng chirp + tự bù khi ghi âm | Xong |
| Noise Gate, Compressor, Limiter (mỗi khối bật/tắt độc lập) | Xong |
| Mixer, pad SFX (8 âm tổng hợp sẵn), ghi WAV 16/24/32f và AAC 320 | Xong |
| Chế độ máy yếu, log ẩn và nút Xuất log lỗi | Xong |
| EQ 3–5 băng, Reverb | Chưa làm |
| Auto-Tune, dò key, Harmony | Chưa làm |
| Trình phát YouTube, thu âm thanh YouTube, PiP / mini mode | Chưa làm |
| Preset JSON | Chưa làm |

Xem lộ trình chi tiết trong [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Đã kiểm chứng gì

- Test C++ chạy trên máy host (156 kiểm tra): DSP, mixer, recorder, probe độ trễ, logger.
  Đã chạy sạch với ASan + UBSan và ThreadSanitizer.
- `AudioEngine.cpp` và `jni_bridge.cpp` qua kiểm tra cú pháp với bản stub của Oboe.

Chưa kiểm chứng: code Kotlin/Compose và bản build Gradle chỉ được biên dịch thật khi GitHub Actions chạy,
và âm thanh thật chưa được thử trên thiết bị. Nếu build lỗi, mở tab Actions, tải artifact
`build-failure-logs` và gửi lại để sửa.

## Build

GitHub Actions (`.github/workflows/android.yml`) tự chạy khi push:

1. `Native engine tests`: build và chạy test C++ trên máy chủ.
2. `Build APK`: `assembleDebug` + `assembleRelease`, tải APK ở mục Artifacts của lần chạy.

APK release tạm ký bằng debug key để cài được. Cần keystore riêng trước khi đưa lên Google Play.

Build local (Android Studio hoặc dòng lệnh, cần JDK 17, Android SDK 35, NDK 27.0.12077973, CMake 3.22.1):

```bash
./gradlew assembleDebug
```

Test engine trên máy tính:

```bash
cmake -S native-tests -B build-native -DCMAKE_BUILD_TYPE=Release
cmake --build build-native -j
ctest --test-dir build-native --output-on-failure
```

## Cách dùng nhanh

1. Cấp quyền micro khi app hỏi.
2. Chọn micro và đầu ra. Nên dùng tai nghe có dây; loa ngoài + mic máy sẽ bị hú.
3. Bấm **BẬT ENGINE**, nói thử và chỉnh Gate / Compressor / Mixer.
4. Bấm **Đo độ trễ** (đặt mic gần loa) để app tự bù độ trễ khi ghi âm.
5. Máy giật hoặc vỡ tiếng: bật **Chế độ máy yếu** trong Cài đặt (app cũng tự gợi ý sau vài lần xrun).
6. Gặp lỗi: Cài đặt → **Xuất log lỗi**, gửi file log cho nhà phát triển.

## Cấu trúc

```
app/src/main/
  cpp/            Engine C++ (Oboe, DSP, mixer, recorder, probe, JNI)
  java/.../mini/
    audio/        Cầu nối JNI, controller, quét thiết bị, foreground service
    data/         Log file, cài đặt
    ui/           Compose: theme, components, studio, settings
native-tests/     Test C++ chạy trên máy host
docs/             Kiến trúc và lộ trình
```
