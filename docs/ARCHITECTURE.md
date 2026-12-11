# Kiến trúc Cubase Live Mini

## 1. Cấu trúc thư mục

```
.github/workflows/android.yml     CI: test C++ + build APK
app/
  build.gradle.kts                AGP 8.9.1, Kotlin 2.1.20, Compose BOM 2025.04.01, Oboe 1.9.3 (prefab)
  src/main/
    AndroidManifest.xml           Quyền, service microphone, FileProvider
    cpp/
      CMakeLists.txt, core_sources.cmake
      dsp/        Common, SpscRing, Biquad, NoiseGate, Compressor, Limiter, DspChain, SfxBank
      io/         WavFormat, Recorder
      engine/     EngineCore (không phụ thuộc Oboe), AudioEngine (vỏ Oboe),
                  LatencyProbe, EngineLogger
      jni/        jni_bridge.cpp
    java/com/cubaselive/mini/
      CubaseLiveApp.kt            Singleton toàn app: engine, devices, settings
      MainActivity.kt             Quyền, edge-to-edge, điều hướng Studio <-> Cài đặt
      audio/
        NativeBridge.kt           Khai báo external fun (JNI)
        AudioEngineController.kt  Chủ sở hữu handle native, StateFlow info/meters
        AudioDeviceRepository.kt  Quét thiết bị, hot-plug, định tuyến Bluetooth
        AudioForegroundService.kt Giữ engine sống khi app ở nền
        AacExporter.kt            WAV 16-bit -> m4a
        EngineModels.kt           Data class, hằng số khớp với C++
      data/                       AppLog (chung file log với C++), SettingsStore
      ui/
        theme/                    StudioTheme, UiText
        components/               Knob, LevelMeter, StudioPanel, SfxPad, Shimmer, ...
        studio/                   StudioViewModel, StudioScreen, StudioPanels
        settings/                 SettingsViewModel, SettingsScreen
native-tests/                     Test C++ trên máy host (cùng mã nguồn với app)
```

## 2. Luồng âm thanh

```
 Mic (điện thoại / dây / USB / Bluetooth)
        |
   Oboe input stream (không callback, đọc bằng read(timeout = 0))
        |
        v
 +--------------------- Oboe output callback (đồng hồ chủ) ---------------------+
 |  input gain -> Noise Gate -> Compressor -> [EQ] -> [Auto-Tune]  (insert rack)|
 |        |                                                                      |
 |        +--> voice gain --+                                                    |
 |  backing (ring) -> backing gain --+--> master gain -> Limiter -> loa/tai nghe |
 |  SFX pad -> sfx gain -------------+                                           |
 |                                                                               |
 |  Bus ghi âm (không phụ thuộc monitor/master):                                 |
 |     voice sau DSP + backing trễ recordOffset ----> ring ----> thread ghi WAV  |
 +-------------------------------------------------------------------------------+
```

Mục trong `[]` là khe đã dành trước trong `DspChain`, chưa có bộ xử lý.

Quy tắc của đường thời gian thực: không cấp phát, không khóa mutex, không I/O. Mọi dữ liệu ra khỏi
callback đi qua hàng đợi SPSC không khóa (log, ghi âm), mọi tham số vào callback là atomic
(làm mượt 15 ms để không bị tiếng "tách").

### Duplex
- Output là đồng hồ chủ. Input mở dạng không callback, `read` được gọi trong callback của output.
- 4 callback đầu xả input; nếu input tồn quá `frames + 3 * inBurst` thì bỏ phần cũ.
- Preset input thử lần lượt Unprocessed -> VoiceRecognition -> Generic
  (VoiceCommunication cho Bluetooth SCO/BLE).
- Khi thiết bị ngắt, stream tự mở lại (tối đa 4 lần / 10 giây), sau đó báo trạng thái Error.

### Buffer thích ứng
Bắt đầu 2 burst (4 burst ở Chế độ máy yếu). Mỗi 250 ms đọc `xrunCount`; có xrun mới thì tăng 1 burst
(2 ở máy yếu) đến dung lượng tối đa. Lần kiểm tra đầu chỉ lấy mốc.

### Chế độ máy yếu
Tăng buffer ban đầu, Compressor tính gain mỗi 4 mẫu thay vì mỗi mẫu, meter 10 Hz thay vì 30 Hz,
tắt animation vô hạn (shimmer, đèn nhấp nháy, giữ đỉnh meter), nền panel phẳng.

## 3. Bù độ trễ khi ghi âm

Giọng ca đến file trễ một khoảng bằng độ trễ vòng (round trip) so với nhạc nền. Engine trì hoãn
nhạc nền trong bus ghi âm đúng `recordOffsetFrames` để hai thứ khớp nhau trong file.

Nguồn giá trị, theo thứ tự ưu tiên:
1. **Đo thật**: phát 3 chirp Hann 20 ms (1 -> 6 kHz), thu lại qua mic, dò bằng matched filter
   chuẩn hóa. Hợp lệ khi >= 2 chirp rõ và lệch nhau <= 2 ms. Cần mic nghe được loa (loa ngoài hoặc
   mic sát tai nghe).
2. **Ước lượng** từ timestamp của stream (output + input) khi chưa đo.
3. Người dùng chỉnh tay (đặt `recordOffsetMs`), việc này tắt chế độ tự theo ước lượng.

## 4. Luồng trạng thái phía Kotlin

```
 AudioEngineController (singleton)
   info   : StateFlow<EngineInfo>   ~4 Hz   ──┐
   meters : StateFlow<Meters>       30 Hz  ───┤  chỉ các composable nhỏ thu thập
   recordingResults : SharedFlow             ─┤
                                              v
 StudioViewModel ── StateFlow<StudioUiState> (bất biến, chỉ chứa thứ ít đổi) ──> StudioScreen
   state.phase = Loading | FatalError | NeedPermission | NoInput | Ready (suy ra, không lưu)
```

- `StudioUiState` không chứa dữ liệu tần số cao, nên kéo núm vặn chỉ làm recompose panel liên quan.
- Màn hình có đủ bốn trạng thái: Loading (shimmer), Empty/NeedPermission (hình + nút), Error (thông
  báo + Thử lại), Ready.
- Giao diện không gọi JNI trực tiếp, chỉ đi qua `AudioEngineController`.
- Log: Kotlin và C++ ghi chung `files/logs/engine.log` (xoay vòng ở ~1.5 MB). Cài đặt -> Xuất log lỗi
  gộp thông tin thiết bị + log cũ + log hiện tại thành một file để chia sẻ.

## 5. Kế hoạch chưa làm

### 5.1 Trình phát YouTube + lấy tiếng làm nhạc nền
Dự kiến: WebView phát YouTube ở nửa trên màn hình. Lấy âm thanh của chính app bằng
`AudioPlaybackCapture` (cần MediaProjection) rồi đẩy vào `nPushBacking` (JNI đã có).

Lưu ý trước khi làm:
- Mặc định để `backingGain = 0` ở monitor để khỏi nghe hai lần (WebView vẫn tự phát ra loa); bản
  capture dùng cho dò key và ghi âm.
- Độ trễ của đường capture khác độ trễ phát gốc, cần nút chỉnh lệch thủ công cho bus ghi âm.
- Kiểm tra điều khoản của YouTube trước khi phát hành, vì việc trích âm thanh có thể bị hạn chế.
- `AudioPlaybackCapture` chỉ lấy được nguồn app khác cho phép, và cần Android 10+.

### 5.2 Auto-Tune, dò key, Harmony
- Dò cao độ YIN hoặc McLeod (MPM) chạy ngay trong callback, cửa sổ ~40 ms, hop 5–10 ms.
- Dò key: dồn histogram 12 nốt từ giọng và (sau này) nhạc nền, so với profile Krumhansl; hiển thị key
  trên màn chính, nút +1 / -1 nửa cung đổi thang.
- Sửa cao độ: kéo về nốt gần nhất trong thang với tốc độ retune chỉnh được; dịch cao độ bằng
  PSOLA hoặc phase vocoder. Khe `kSlotTuner` đã dành sẵn trong `DspChain`.
- Harmony 3/5: nhiều voice dịch cao độ theo thang, mỗi voice có âm lượng riêng.

### 5.3 EQ + Reverb
- EQ tham số 3–5 băng dùng lại `Biquad.h` (khe `kSlotEq`). Chế độ Cơ bản là vài slider, chế độ Pro
  hiển thị tần số / Q / gain từng băng.
- Reverb phòng thu (FDN hoặc Dattorro) đặt sau EQ, gửi/nhận mix.

### 5.4 PiP / mini mode, preset JSON
- PiP: `enterPictureInPictureMode` với giao diện thu gọn chỉ còn meter + nút Start/Stop; engine vẫn
  chạy nhờ foreground service.
- Preset: JSON gồm `gate`, `compressor`, `mixer`, (sau này) `eq`, `tuner`; có phiên bản schema và đọc
  ngược các bản cũ.

### 5.5 Còn thiếu ở những gì đã có
- Bọc Kotlin cho `nPushBacking` và `nSfxLoad` (JNI đã sẵn sàng) để nạp tiếng cười và các SFX từ file.
- Thử trên nhiều máy thật để chỉnh ngưỡng xrun, kích thước buffer, độ nhạy của phép đo độ trễ.
