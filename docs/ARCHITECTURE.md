# Kiến trúc Cubase Live Mini

## 1. Cấu trúc thư mục

```
.github/workflows/android.yml     CI: test C++, build APK, test emulator
.github/workflows/release.yml     Tag v*: build bản release và đính APK vào GitHub Releases
app/
  build.gradle.kts                AGP 8.9.1, Kotlin 2.1.20, Compose BOM 2025.04.01, Oboe 1.9.3 (prefab)
  ci-signing.jks                  Khóa thử nghiệm dùng chung (công khai, xem README)
  src/main/
    AndroidManifest.xml           Quyền, service microphone + mediaProjection, PiP, FileProvider
    cpp/
      CMakeLists.txt, core_sources.cmake
      dsp/        Common, SpscRing, Biquad, NoiseGate, Compressor, Limiter, DspChain, Eq, Scale, Fft,
                  PitchDetector, PitchShifter, Tuner, KeyEstimator, ChromaAnalyzer, Harmony, Reverb, InputAgc,
                  SfxBank, SfxLive (16 âm phím live), SfxSynth (bộ tạo âm dùng chung)
      io/         WavFormat, Recorder
      engine/     EngineCore (không phụ thuộc Oboe), MicFifo (đệm mic co giãn), AudioEngine (vỏ Oboe), LatencyProbe, EngineLogger
      jni/        jni_bridge.cpp
    java/com/cubaselive/mini/
      CubaseLiveApp.kt            Singleton toàn app: engine, devices, settings, presets, youtube, capture, sfx
      MainActivity.kt             Quyền, edge-to-edge, điều hướng Studio <-> Cài đặt, PiP, xin quyền thu âm thanh
      audio/
        NativeBridge.kt           Khai báo external fun (JNI)
        AudioEngineController.kt  Chủ sở hữu handle native, StateFlow info / meters / analysis
        AudioDeviceRepository.kt  Quét thiết bị, hot-plug, định tuyến Bluetooth
        AudioForegroundService.kt Giữ engine sống khi app ở nền
        PlaybackCaptureService.kt Thu âm thanh phát lại của chính app (YouTube) -> nPushBacking
        PlaybackCapture.kt        Trạng thái thu (CaptureState) dùng chung giữa service và giao diện
        SfxDecoder.kt             MediaCodec: file âm thanh -> PCM float cho pad
        AacExporter.kt            WAV 16-bit -> m4a
        RackModels.kt, EqMath.kt  Tham số EQ / Tuner / Harmony / Reverb, đường cong EQ để vẽ
        AutoVoice.kt              Trợ lý Auto giọng: nghe 8 giây rồi tính gain, gate, nén, EQ, kiểu Auto-Tune
        EngineModels.kt           Data class, hằng số khớp với C++
      data/                       AppLog, SettingsStore, PresetCodec, FactoryPresets, PresetRepository, SfxLibrary
      youtube/                    YoutubeSession: một WebView sống cùng process
      ui/
        theme/                    StudioTheme, UiText
        components/               Knob, LevelMeter, StudioPanel, SfxPad, Shimmer, FeatureTile, FeatureIcons, ...
        studio/                   StudioViewModel, StudioScreen, StudioHome (lưới icon + trang từng mục), KaraokeStrip,
                                  AutoVoicePanel, StudioPanels, VoicePanels
        youtube/                  Khung phát (tự đổi cỡ, toàn màn hình), thanh điều khiển, BackingPanel
        settings/                 SettingsViewModel, SettingsScreen
native-tests/                     Test C++ trên máy host (cùng mã nguồn với app)
```

## 2. Luồng âm thanh

```
 Mic (điện thoại / dây / USB / Bluetooth)
        |
   Oboe input stream (callback) --> MicFifo (đệm co giãn)
        |
        v
 +--------------------- Oboe output callback (đồng hồ chủ) -----------------------------+
 |  input gain -> AGC -> Gate -> Compressor -> EQ 5 băng -> Auto-Tune (insert rack)     |
 |        |                               |                                              |
 |        |                               +-- giọng khô --> Harmony (bè 3, bè 5)         |
 |        +--> voice + hòa âm + reverb (send/return) --> voice gain --+                  |
 |  backing (ring) ------------------------------> backing gain ------+--> master gain  |
 |  SFX pad -------------------------------------> sfx gain ----------+--> Limiter -> ra|
 |                                                                                       |
 |  Bus ghi âm (không phụ thuộc monitor/master):                                         |
 |     giọng + hòa âm + reverb, nhạc nền trễ recordOffset, SFX ----> ring ----> WAV/AAC |
 +---------------------------------------------------------------------------------------+
```

Quy tắc của đường thời gian thực: không cấp phát, không khóa mutex, không I/O. Mọi dữ liệu ra khỏi
callback đi qua hàng đợi SPSC không khóa (log, ghi âm), mọi tham số vào callback là atomic
(làm mượt 15 ms để không bị tiếng "tách").

### Duplex
- Output là đồng hồ chủ. Input mở dạng callback và ghi vào `MicFifo`; callback của output luôn lấy đủ một block từ FIFO.
  Lý do: trên một số máy (vivo V2111, Android 12) burst của input là 240 mẫu còn burst của output là 256, nên kiểu
  `read(timeout = 0)` trong callback output thiếu mẫu ở gần như mọi block (log ghi ~188 lần thiếu mỗi giây) và giọng bị cắt vụn.
- `MicFifo` giữ đầu đọc cách đầu ghi `target` mẫu. `target` thích ứng theo cục dữ liệu lớn nhất input từng giao (tối đa 1024),
  tăng thêm một chunk sau mỗi lần cạn, và giảm chậm sau 20 giây sạch. Lệch xung nhịp giữa hai thiết bị được triệt bằng cách
  đọc nhanh hoặc chậm tối đa ±0,4% (nội suy tuyến tính). Cạn thì làm mờ rồi nạp lại; dư quá nhiều thì khóa lại vị trí.
- Preset input: chế độ 0 (mặc định) VoiceRecognition -> Generic -> Unprocessed; chế độ 1 Unprocessed -> VoiceRecognition -> Generic;
  chế độ 2 Generic -> VoiceRecognition -> Unprocessed. VoiceCommunication dùng cho Bluetooth SCO/BLE.
- Canh mic im lặng (`AudioEngineController`): nếu đỉnh input < 1e-6 suốt 4 giây sau 1,5 giây chạy thì khởi động lại với chế độ preset kế tiếp
  (tối đa 2 lần), sau đó báo `MicHealth.NoSignal` để giao diện hiện hướng dẫn.
- Định tuyến: ở chế độ tự động engine nhận device id 0 (hệ thống tự chọn), nên cắm tai nghe là âm thanh chuyển sang tai nghe;
  chỉ ghim id khi người dùng chọn tay, hoặc khi có Bluetooth / mic giao tiếp. Khi thiết bị đã chọn đổi so với thiết bị đang chạy,
  `reconcileRoute()` khởi động lại engine. Mọi sự kiện cắm / rút thiết bị đều được ghi vào log (`Devices`).
- Khi thiết bị ngắt, stream tự mở lại (tối đa 4 lần / 10 giây), sau đó báo trạng thái Error.
- Stream output đặt `AllowedCapturePolicy::None` để tiếng monitor không bị chính bộ thu âm thanh phát lại bắt vào (tránh vòng lặp).

### Buffer thích ứng
Bắt đầu 2 burst (4 burst ở Chế độ máy yếu). Mỗi 250 ms đọc `xrunCount`; có xrun mới thì tăng 1 burst
(2 ở máy yếu) đến dung lượng tối đa. Lần kiểm tra đầu chỉ lấy mốc.

### Chế độ máy yếu
Tăng buffer ban đầu, Compressor tính gain mỗi 4 mẫu thay vì mỗi mẫu, bước dò cao độ 20 ms thay vì 10 ms,
meter 10 Hz thay vì 30 Hz, tắt animation vô hạn (shimmer, đèn nhấp nháy, giữ đỉnh meter), nền panel phẳng.

## 3. Khối DSP

Rack chèn (`DspChain`): `kSlotGate=0`, `kSlotCompressor=1`, `kSlotEq=2`, `kSlotTuner=3`. Mỗi khối bật/tắt
độc lập, bộ xử lý được reset khi bật lại. Khe Tuner luôn chạy để phần phân tích (dò cao độ, dò key) không bị gián đoạn.

- **Tự tăng âm mic (`InputAgc`)**: đứng ngay sau input gain và trước Gate, để giọng nhỏ không bị Gate cắt. Bộ dò đỉnh
  (attack 2 ms, release 250 ms) và một bộ dò nền ồn (hạ xuống tức thì, nhích lên chậm, có trần). Gain chỉ được tăng khi
  tín hiệu cao hơn nền ồn (tăng với hằng số 350 ms, giảm 25 ms), đứng yên 6 s khi im lặng rồi thả dần về +6 dB (τ = 4 s) để câu
  hát kế tiếp không bị bật to. Một bộ chặn đỉnh tức thời giữ mẫu dưới 0,7. Mục tiêu -12 dBFS, tối đa +30 dB (chỉnh 0..36 dB).
  Tham số mixer `kAgcOn = 8`, `kAgcMaxGainDb = 9`. `out[8]` của `nGetMeters` là đỉnh mic sau AGC, `out[9]` là gain AGC (dB);
  `out[0]` vẫn là đỉnh thô trước gain, dùng cho Auto giọng và bộ canh mic im lặng. Phía Kotlin báo `MicHealth.Quiet`
  khi đỉnh sau AGC vẫn nằm giữa 0,002 và 0,03 sau 5 s có tiếng.
- **EQ**: 5 băng (low shelf, 3 bell, high shelf), biquad RBJ. Tham số băng `b`: `b*3 + {0 tần số, 1 gain, 2 Q}`,
  gain giới hạn ±18 dB. Chế độ Cơ bản chỉ là 3 slider Bass / Mid / Treble trỏ vào các băng 0 / 2 / 4.
- **Dò cao độ**: YIN trên tín hiệu giảm mẫu x4 (~12 kHz), cửa sổ tích phân 384 mẫu, ngưỡng 0,20, nội suy parabol,
  bước 10 ms. Ngưỡng im lặng RMS 0,002.
- **Dịch cao độ**: đồng bộ theo chu kỳ (period-synchronous). Một đầu đọc chạy với tốc độ `ratio`, và nhảy đúng một chu kỳ
  cao độ (lặp hoặc bỏ một chu kỳ) với crossfade ≤ 64 mẫu, nên ở ratio ≈ 1 không có méo lược (comb). Nội suy Catmull-Rom.
- **Auto-Tune (Tuner)**: cao độ trung vị 3, nốt gần nhất trong thang với trễ 0,15 nửa cung, `shift = (đích − hiện tại) × amount`,
  làm mượt theo retune speed (0 = tức thì). Tín hiệu đã sửa trộn qua dốc 12 ms; khi tắt sửa, đường khô không thêm độ trễ.
  - **Chỉ chỉnh khi giữ nốt** (`noteIsHeld`): cửa sổ 80 ms của cao độ phải nằm trong 1,2 nửa cung, giữ 3 bước mới bật, mất 2 bước thì nhả (nhả nhanh 30 ms).
    Tiếng nói và đoạn lướt giữa hai nốt thay đổi cao độ liên tục nên không bao giờ bị "bậc thang".
  - **Lưới nốt lệch theo bài**: `kTuningCents` (−50..50) dịch lưới nốt, để giọng khớp bài không chuẩn 440 Hz.
  Tham số `nSetDspParam(slot 3, ...)`: 0 keyRoot, 1 thang (0 chromatic, 1 major, 2 minor), 2 retuneMs, 3 amount, 4 correct, 5 lowEnd, 6 resetKey, 7 tuningCents.
- **Dò key**: tương quan Pearson với hồ sơ Temperley trên histogram 12 lớp cao độ, kèm histogram nốt trầm (trọng số 0,5) để chọn giữa tông trưởng và tông thứ song song.
  Kết quả hợp lệ khi đủ bằng chứng và điểm tương quan > 0,40 (tiếng ồn chỉ đạt ≤ 0,30).
  - Từ nhạc nền: `ChromaAnalyzer` chạy trên thread thu (trong `pushBacking`), FFT 8192 điểm cửa sổ Hann, bước 4096.
    Đỉnh phổ 80–1500 Hz (và 60–250 Hz cho nốt trầm) nội suy parabol; **ước lượng độ lệch chuẩn** của cả bài (trung bình vòng của khoảng cách tới nốt gần nhất),
    trừ đi trước khi gom chroma; bỏ đỉnh lệch > 0,3 nửa cung khỏi nốt nào (tiếng ồn, trống, giọng lướt). Bộ nhớ 45 s, cần tối thiểu 6 s.
    Độ lệch chuẩn xuất ra `out[10]` (cent), chỉ khi đủ tập trung (≥ 0,40) và ≥ 6 cent.
    `nSetFxParam(BACKING_KEY)` xin thread thu xóa bộ nhớ khi đổi bài.
  - Từ giọng: Tuner vẫn tính key giọng (bộ nhớ 90 s) nhưng **không dùng** để chỉnh giọng: sửa giọng theo key lấy từ chính giọng chỉ đuổi theo lỗi của nó.
  - Đo trên 432 bài tổng hợp (24 tông × 6 chuỗi hợp âm × lệch chuẩn 0, ±30 cent, có trống và nhiễu): bản cũ đúng nốt 70,6%, bản mới ≈ 99% (cùng nốt, tính cả tông song song).
  - Phía Kotlin chỉ theo key nhạc nền và chuyển key khi kết quả lặp lại 3 lần liên tiếp. Chưa nghe được nhạc (`keyWaiting`) thì engine nhận `correct = 0`.
    Đổi video (id trong URL) thì dò lại từ đầu. Chọn key hoặc thang bằng tay sẽ tắt chế độ tự theo key.
  - `MainActivity` tự xin quyền nghe âm thanh (MediaProjection) một lần mỗi lần mở app, ngay lúc mic bật lần đầu.
- **Harmony**: hai bộ dịch cao độ (+2 và +4 bậc trong thang, tính từ nốt đích của Tuner), bè 3 pan trái, bè 5 pan phải,
  nhỏ dần khi không có giọng.
- **Reverb**: Freeverb stereo (8 comb + 4 allpass mỗi kênh), tín hiệu vào được chuẩn hóa theo feedback để mức ra ổn định.
  Tham số `nSetFxParam(fx 0, ...)`: enabled, size, damp, mix. Harmony dùng `fx 1`: enabled, third, fifth.

JNI bổ sung: `nGetMeters` cần mảng >= 10 float (`[6]` nốt đang hát MIDI hoặc −1, `[7]` nốt đích);
`nGetAnalysis(handle, FloatArray(10))` trả `{valid, root, minor, score, seconds}` cho giọng rồi cho nhạc nền.

## 4. Bù độ trễ khi ghi âm

Giọng ca đến file trễ một khoảng bằng độ trễ vòng (round trip) so với nhạc nền. Engine trì hoãn
nhạc nền trong bus ghi âm đúng `recordOffsetFrames` để hai thứ khớp nhau trong file.

Nguồn giá trị, theo thứ tự ưu tiên:
1. **Đo thật**: phát 3 chirp Hann 20 ms (1 -> 6 kHz), thu lại qua mic, dò bằng matched filter
   chuẩn hóa. Hợp lệ khi >= 2 chirp rõ và lệch nhau <= 2 ms. Cần mic nghe được loa (loa ngoài hoặc
   mic sát tai nghe).
2. **Ước lượng** từ timestamp của stream (output + input) khi chưa đo.
3. Người dùng chỉnh tay bằng thanh **Căn nhạc nền khi thu** (0–500 ms), việc này tắt chế độ tự theo ước lượng.

## 5. YouTube, thu âm thanh phát lại, PiP

- `YoutubeSession` giữ một `WebView` (m.youtube.com) trong suốt vòng đời process, bọc `MutableContextWrapper`.
  Giao diện chỉ gắn / gỡ view, nên video không bị tạo lại khi xoay máy hay chuyển màn.
  Chặn các scheme không phải http(s) (link mở app YouTube), từ chối toàn màn hình của WebView (dùng PiP thay thế).
- **Thu âm thanh**: `PlaybackCaptureService` (foreground service loại `mediaProjection`) tạo `AudioRecord` với
  `AudioPlaybackCaptureConfiguration` lọc theo UID của chính app và usage MEDIA / GAME / UNKNOWN, đọc từng khối 10 ms,
  đổi sang float stereo và gọi `nPushBacking`. Android bắt buộc người dùng đồng ý mỗi lần bật, cần Android 10+.
  Thông báo trong service có nút Dừng. Khi hệ thống dừng projection (người dùng bấm dừng chia sẻ), service tự dọn.
- **Nhạc nền khi nghe**: WebView vẫn phát ra loa / tai nghe như bình thường, nên monitor của engine để `backingGain = 0`
  (không lưu trong preset) để khỏi nghe hai lần. Bản thu thập dùng cho dò key và bus ghi âm
  (`RECORD_BACKING_GAIN`, công tắc "Ghi cả nhạc nền vào bản thu").
- **Mượt trên máy yếu**: `H264_ONLY_JS` (kiểu h264ify) chèn ở `onPageStarted`, `onPageCommitVisible` và `onPageFinished` để trang báo không hỗ trợ
  VP9 / AV1 (`MediaSource.isTypeSupported`, `canPlayType`, `mediaCapabilities.decodingInfo`), nên YouTube chọn H.264 mà chip giải mã bằng phần cứng.
  Giao diện cũng không còn hoạt ảnh lặp vô hạn nằm trên WebView (vòng xung nhịp mic, chấm trạng thái), và vòng đọc mức mic chạy 66 ms
  (100 ms ở chế độ máy yếu) thay vì 30 ms.
- **Mini**: WebView giữ nguyên kích thước logic 384x216 dp và được thu nhỏ bằng `graphicsLayer` còn 128x72 dp để trang vẫn bố trí
  như bình thường và video vẫn phát.
- **PiP**: `supportsPictureInPicture` trên Activity. Thoát app khi engine đang chạy, khung phát đang mở và công tắc bật thì app vào PiP
  (tỉ lệ 16:9). Trong PiP chỉ hiện WebView. Các màn hệ thống do chính app mở (quyền, chia sẻ, chọn file, hộp thoại thu âm thanh)
  đặt cờ `suppressPip` vì Android cũng gọi `onUserLeaveHint` cho những trường hợp đó.
- Rủi ro cần biết: điều khoản của YouTube, quảng cáo / đăng nhập trong WebView, và nhiều app khác không cho phép thu âm thanh của họ
  (ở đây chỉ thu chính app nên không bị ảnh hưởng).

## 6. Preset

JSON schema v1, `PresetCodec` đọc dễ tính: giá trị được kẹp vào khoảng hợp lệ, từ chối schema mới hơn bằng `PresetTooNewException`,
không lưu `monitorOn` và `backingGain`. 5 preset có sẵn (chỉ đọc) trong `FactoryPresets`; preset người dùng lưu thành file
`filesDir/presets/<slug>.json`, id `user:<slug>` / `factory:<key>`. Cấu hình rack hiện tại tự lưu sau 600 ms không đổi
(`SettingsStore.lastRack`) và được khôi phục khi mở app.

## 7. Pad SFX

### Auto giọng
`AutoVoiceAnalyzer` thu `inPeak` và cao độ đang hát trong 8 giây, rồi tính:
- Gain mic để đỉnh giọng nằm quanh -10 dBFS (giới hạn -6..+24 dB).
- Ngưỡng Gate = nền ồn (phân vị 10) + gain + 9 dB; ngưỡng Compressor = mức to - 8 dB, tỉ lệ 3 hoặc 4 theo độ chênh to nhỏ.
- EQ Trầm / Giữa / Cao theo âm vực (trung vị MIDI < 55: giọng trầm, >= 62: giọng cao).
- Kiểu Auto-Tune: Tự nhiên (retune 90 ms, amount 0,7), Ca sĩ (35 ms, 0,9, mặc định), Pop (8 ms, 1,0).
Áp dụng xong sẽ bật Gate, Compressor, EQ, Reverb, bật Theo key nhạc nền và Auto-Tune. Khi chưa nghe được nhạc, Auto-Tune đứng yên
cho tới khi có tông của bài (không đoán tông từ giọng).

`SfxBank` có 32 slot. Slot 0–7 (vỗ tay, pháo tay, trống, snare, còi hơi, còi, chuông, laser) và 16–31 (phím live) tổng hợp sẵn khi engine
`prepare()`, không cần file âm thanh. Slot 16–31 do `SfxLive.cpp` tạo: giọng nói dùng nguồn-lọc (xung răng cưa PolyBLEP + ba bộ cộng hưởng formant + nhiễu thở),
dùng cho tiếng cười (6 âm "ha" có chữ h thở, cao độ rơi dần), khán giả cười (8 giọng lệch tông, lệch pha, pan khác nhau), hoan hô (9 giọng + tiếng vỗ tay), ồ, tiếc quá, huuu;
phần còn lại là trống / chũm chọe 808 (ba-dum-tss, hồi hộp), kèn đồng (kèn buồn, ta-da, dun dun dun), chuông (đúng), buzzer (sai), còi trượt, còi hụ, boing.
Mỗi âm được đưa về cùng mức RMS (trần đỉnh 0,9) và có đuôi tắt 12 ms để không bị tiếng lách tách. Tổng hợp mất khoảng 0,1 giây trên máy host, chạy một lần mỗi tần số lấy mẫu.
`loadPcm` chỉ nhận slot 8–15 nên không ghi đè được âm có sẵn. Phía Kotlin, `SfxCatalog` liệt kê tên, emoji và nhóm (Live & khán giả, Hài & game show, Nhạc cụ & nhịp);
`LivePadRow` là hàng phím tắt ngay dưới thanh mic (khi engine tắt, nó là một lời nhắc bấm bật mic; khi đang mở một trang chỉnh thì ẩn đi để nhường chỗ cho trang), `FullscreenPads` là cột phím nhỏ khi xem toàn màn hình.
Phím phát ngay lúc chạm xuống (không đợi nhả tay) để độ trễ thấp nhất.

8 pad cuối (slot 8–15) nạp từ file người dùng chọn: `SfxLibrary` chép file vào bộ nhớ riêng của app,
`SfxDecoder` giải mã bằng MediaCodec (tối đa 15 s, chuẩn hóa đỉnh về 0,9), rồi `nSfxLoad`. Engine chỉ nhận âm khi đã chạy (cần tần số lấy mẫu),
nên các pad được nạp lại mỗi lần engine khởi động.

## 8. Luồng trạng thái phía Kotlin

```
 AudioEngineController (singleton)
   info     : StateFlow<EngineInfo>   ~4 Hz   ──┐
   meters   : StateFlow<Meters>       30 Hz  ───┤
   analysis : StateFlow<Analysis>     ~4 Hz  ───┤  chỉ các composable nhỏ thu thập
   recordOffsetMs, recordingResults           ──┤
 PlaybackCaptureHub: state, level (10 Hz)     ──┘
                                              v
 StudioViewModel ── StateFlow<StudioUiState> (bất biến, chỉ chứa thứ ít đổi) ──> StudioScreen
   state.phase = Loading | FatalError | NeedPermission | NoInput | Ready (suy ra, không lưu)
```

- `StudioUiState` không chứa dữ liệu tần số cao, nên kéo núm vặn chỉ làm recompose panel liên quan.
- Màn hình có đủ bốn trạng thái: Loading (shimmer), Empty/NeedPermission (hình + nút), Error (thông
  báo + Thử lại), Ready. Khung YouTube và panel preset cũng có shimmer, lỗi + Thử lại.
- Bố cục màn Studio: khung YouTube cố định ở trên (cao ~40% khi duyệt, đúng khổ 16:9 khi mở video, chiếm nửa trái khi xoay ngang),
  dưới đó là `KaraokeStrip` (nút nguồn mic, đồng hồ mức mic, nút Auto, chỉnh tông, kim cao độ), dưới nữa là `StudioHome`.
  `StudioHome` là lưới icon 3D (`FeatureTile`); chạm một icon thì lưới đổi sang trang riêng của mục đó (`AnimatedContent`),
  nút Quay lại hoặc phím Back về lưới. Mục đang mở lưu bằng `rememberSaveable`.
- Toàn màn hình: `YoutubeSession` bắt `onShowCustomView`, giao view video cho `YoutubeFullscreen` (xoay ngang, ẩn thanh hệ thống) và
  phủ `FullscreenBar` (nguồn mic, tông, kim cao độ) lên trên. Nút "Toàn màn hình" tìm nút của YouTube bằng JS rồi gửi một cú chạm thật.
- Giao diện không gọi JNI trực tiếp, chỉ đi qua `AudioEngineController`.
- Log: Kotlin và C++ ghi chung `files/logs/engine.log` (xoay vòng ở ~1.5 MB). Cài đặt -> Xuất log lỗi
  gộp thông tin thiết bị + log cũ + log hiện tại thành một file để chia sẻ.

## 9. Build, ký và phát hành

- CI `android.yml`: test C++ (cmake + ctest) -> build debug và release -> test emulator Android 14 cho cả hai APK
  (`scripts/ci/smoke.sh`, ảnh chụp đẩy lên nhánh `ci-smoke`).
- Release được thu nhỏ bằng R8; `proguard-rules.pro` giữ `NativeBridge` và các phương thức native cho JNI. Bản release được chạy
  thử trên emulator trong CI để bắt lỗi do R8.
- Ký: nếu repo có secret `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD` thì dùng khóa riêng;
  nếu không thì dùng khóa thử nghiệm dùng chung `app/ci-signing.jks` (công khai) để mọi bản có cùng chữ ký.
- `versionCode` = số lần chạy CI, `versionName` đặt trong `app/build.gradle.kts`.
- `release.yml`: đẩy tag `v*` để build và tạo GitHub Release có đính APK.

## 10. Việc còn lại

- Thử trên nhiều máy thật để chỉnh ngưỡng xrun, kích thước buffer, độ nhạy phép đo độ trễ, và nghe thử chất lượng Auto-Tune / hòa âm.
- Tắt tiếng monitor hoàn toàn khi người dùng muốn nghe nhạc nền qua engine (hiện nhạc nền luôn nghe trực tiếp từ WebView).
- Âm phím live là tổng hợp nên nghe "nhân tạo" hơn tiếng thật; muốn thật hơn cần file ghi âm có bản quyền rõ ràng (nạp qua 8 pad của người dùng).
- Cửa sổ nổi trên mọi app (overlay) chưa làm; hiện dùng PiP của Android.

## Thông số mặc định "Phòng thu chuẩn"

Mặc định của `GateParams`, `CompressorParams`, `EqParams.DEFAULT_BANDS`, `ReverbParams`, `TunerParams` và `MixerState` là preset `factory:studio`.
Máy có rack lưu từ bản cũ được thay bằng preset này một lần (`SettingsStore.rackDefaultsVersion`).

| Khối | Giá trị |
|---|---|
| Gate | −50 dB, range −35 dB (mềm), attack 2 ms, hold 120 ms, release 220 ms |
| Compressor | −20 dB, 3,5:1, attack 12 ms, release 140 ms, knee 8 dB, makeup +4 dB |
| EQ | 100 Hz −2 dB, 300 Hz −1,5 dB, 1 kHz 0, 3 kHz +2 dB, 8 kHz +2,5 dB |
| Reverb | bật, size 0,5, damp 0,5, mix 20% |
| Auto-Tune | bật, retune 80 ms, amount 0,85, theo tông nhạc, đứng yên khi chưa có tông |
| Mic | AGC bật (tối đa +30 dB), limiter cuối chuỗi, monitor bật |

## YouTube tự phát ở khung nhỏ

`YoutubeSession` chèn `PAGE_JS` vào mọi trang: ép H.264, giữ `document.visibilityState = 'visible'` (YouTube không tự dừng khi WebView bị gỡ ra
gắn vào bố cục khác), ghi nhớ video đã phát hay bị dừng do đổi bố cục. Mỗi video mới có một "người gác" (`startPlaybackGuard`, 14 lần, mỗi giây) đọc
trạng thái thẻ `<video>`; nếu chưa phát thì gọi `play()`, bấm nút phát của YouTube rồi bấm thật vào giữa khung (tối đa 3 lần). Đã phát một lần thì thôi,
nên không giành quyền với nút tạm dừng của người hát. Kết quả ghi vào log (`[YouTube]`). Chia sẻ link từ app YouTube (`ACTION_SEND`) mở đúng video.
