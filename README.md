# Cubase Live Mini

Studio thu âm và hát live trên Android, giao diện tối OLED, engine âm thanh C++ (Oboe) độ trễ thấp.
Mở app, mở YouTube ngay trong app, cắm tai nghe, bật engine và hát với Auto-Tune, dò key, hòa âm,
EQ, reverb, pad hiệu ứng, rồi ghi âm.

## Tải và cài

Bản build mới nhất: mở tab **Actions** của repo, chọn lần chạy `Android CI` mới nhất đã xanh, kéo xuống mục **Artifacts**
và tải `CubaseLiveMini-release` (file zip chứa `app-release.apk`; giải nén bằng app Files của Android rồi cài đặt).
Cần đăng nhập GitHub để tải artifact. Cần Android 8.0 trở lên; thu âm thanh YouTube cần Android 10 trở lên.

Khi có bản Release (xem mục Build), file APK nằm sẵn ở trang **Releases**, tải thẳng không cần giải nén.

APK ký bằng khóa thử nghiệm dùng chung nằm trong repo (`app/ci-signing.jks`), nên mọi bản đều cài đè được
lên bản trước. Khóa này công khai: đừng dùng để phát hành rộng rãi hoặc đưa lên Google Play. Muốn dùng khóa riêng,
thêm 4 secret vào repo: `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
`RELEASE_KEY_PASSWORD`. CI tự dùng khóa riêng khi có đủ (lần đầu đổi khóa phải gỡ app cũ rồi cài lại).

## Tính năng

| Hạng mục | Trạng thái |
|---|---|
| Engine Oboe duplex 48 kHz, tự chỉnh buffer theo xrun | Xong |
| Quét và chọn mic / loa / tai nghe (dây, USB, Bluetooth SCO/BLE) | Xong |
| Đo độ trễ vòng bằng chirp + tự bù khi ghi âm | Xong |
| Noise Gate, Compressor, Limiter (mỗi khối bật/tắt độc lập) | Xong |
| EQ 5 băng (chế độ Cơ bản: Bass / Mid / Treble, chế độ Pro: tần số, gain, Q từng băng, có đường cong) | Xong |
| Reverb phòng thu (size, damp, mix) | Xong |
| Auto-Tune (dò cao độ YIN, kéo về nốt gần nhất trong thang, retune speed và amount) | Xong |
| Dò tông (key) và độ lệch chuẩn của nhạc YouTube đang phát, Auto-Tune chỉ theo tông đó (không lấy giọng hát để đoán tông), nút +1 / −1 nửa cung, đổi thang tay | Xong |
| Auto-Tune chỉ chỉnh khi bạn giữ một nốt; nói chuyện hoặc lướt giữa hai nốt thì để nguyên giọng, chưa nghe được nhạc thì đứng yên | Xong |
| Preset "Phòng thu chuẩn" là mặc định (gate mềm, nén 3,5:1, EQ giọng hát, vang 20%, Auto-Tune, AGC): mở app, bật mic và hát | Xong |
| Hòa âm 3 và 5 theo thang, mỗi bè có âm lượng riêng | Xong |
| Preset JSON (5 preset có sẵn, lưu / xóa preset riêng, nhớ cấu hình lần trước) | Xong |
| Trình phát YouTube lớn (16:9 khi xem, toàn màn hình, xoay ngang chia đôi), thu nhỏ (mini), cửa sổ nhỏ (PiP) | Xong |
| Auto giọng: nghe 8 giây rồi tự chỉnh mic, gate, nén, EQ, tông và Auto-Tune theo giọng bạn (3 kiểu: Tự nhiên, Ca sĩ, Pop) | Xong |
| Màn chính gọn: nút nguồn mic + tông ở trên, lưới icon 3D, chạm icon nào mở trang chỉnh riêng của mục đó | Xong |
| Nghe âm thanh phát lại của YouTube để dò tông nhạc (app tự xin quyền lần đầu bật mic) và ghi vào bản thu | Xong (Android 10+) |
| Video YouTube tự phát ở khung nhỏ và cửa sổ nhỏ (không cần toàn màn hình), không bị tạm dừng khi đổi bố cục; chia sẻ link từ app YouTube sang app là mở đúng video | Xong |
| Phím live: 24 âm tổng hợp sẵn (cười, khán giả cười, pháo tay, hoan hô, ồ, tiếc quá, huuu, ba-dum-tss, kèn buồn, đúng / sai, ta-da, hồi hộp, dun dun, còi hụ, boing…) + 8 pad nạp từ file; hàng phím tắt ngay màn chính, cột phím nhỏ khi xem toàn màn hình, nút Dừng cắt mọi âm đang phát | Xong |
| Tự tăng âm mic (AGC): nâng giọng nhỏ hoặc hát xa mic lên mức dễ nghe, tự giảm khi quá to, có thanh "Tăng tối đa" và gợi ý khi mic vẫn quá nhỏ | Xong |
| YouTube mượt hơn trên máy yếu: ép trang phát H.264 (tránh giải mã VP9 / AV1 bằng CPU), bỏ các hiệu ứng lặp vô hạn, giảm tần suất vẽ mức mic | Xong |
| Mixer, ghi WAV 16/24/32f và AAC 320 | Xong |
| Chế độ máy yếu, log ẩn và nút Xuất log lỗi | Xong |

Xem kiến trúc chi tiết trong [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Đã kiểm chứng gì

- Test C++ trên máy host (568 kiểm tra, gồm 373 cho engine và 195 cho khối DSP): Gate, Compressor, EQ,
  dò cao độ, dịch cao độ, Auto-Tune, dò key, hòa âm, reverb, mixer, recorder, probe độ trễ, logger, và đệm mic `MicFifo`
  (lệch burst 240 / 256, trôi xung nhịp, mic đứng hình, hai luồng), bộ tự tăng âm mic (giọng -40 dBFS được nâng lên -11 dBFS,
  tiếng ồn nền không bị kéo lên quá 6,5 dB, tiếng hét đột ngột không vượt 0,75) và 16 âm phím live mới
  (độ dài, không NaN, không DC, không bị cắt cụt cuối âm, lặp lại giống hệt giữa các lần chạy, đúng 5-8 tiếng "ha" ở tiếng cười).
  Chạy sạch với ASan + UBSan; CI chạy lại ở chế độ Release mỗi lần push.
  Số đo: Auto-Tune kéo 450 Hz về 440,4 Hz; bè 3 và bè 5 của D4 trong C major ra F4 (349,2 Hz) và A4 (440,0 Hz);
  cả chuỗi hiệu ứng tốn khoảng 4% thời gian của một block 192 mẫu trên máy build.
- Build thật trên GitHub Actions: Kotlin/Compose, NDK, bản release đã nén bằng R8.
- Chạy thử trên emulator Android 14 (cả bản debug và bản release): app mở được, bật engine, đo độ trễ,
  YouTube tải trong khung lớn, chế độ mini, lưới icon và cả 13 trang chỉnh (Auto giọng, Auto-Tune, Hòa âm, EQ, Vang, Khử ồn,
  Nén giọng, Âm lượng, Hiệu ứng, Preset, Thu âm, Nhạc nền, Thiết bị), trợ lý Auto giọng chạy tới kết quả, bố cục xoay ngang,
  hộp thoại cấp quyền thu âm thanh, trạng thái "Đang nghe nhạc nền", và cửa sổ PiP khi thoát app.

## Chưa kiểm chứng (cần thử trên máy thật)

- Sửa lỗi mic im lặng và tai nghe không nghe được: nguyên nhân được tìm từ log trên máy vivo V2111 (burst input 240 so với output 256, và output bị ghim vào loa ngoài).
  Bản sửa đã qua test mô phỏng và emulator, nhưng chưa nghe thử trên chính máy đó.
- Độ chuẩn của Auto giọng (gain, gate, EQ, kiểu Auto-Tune) với giọng thật; nút Toàn màn hình với video YouTube thật.
- Mic có đủ to chưa khi đeo tai nghe và để gần mic: bộ tự tăng âm đã qua test mô phỏng, chưa nghe thử trên máy vivo V2111.
  Nếu vẫn nhỏ, tăng "Tăng tối đa" trong trang Âm lượng.
- YouTube đã mượt chưa: ép H.264 và bỏ hiệu ứng lặp là cách xử lý giả thuyết về giải mã VP9 và vẽ lại liên tục; chưa đo được trên máy thật.
- Âm thanh của 16 phím live mới là tổng hợp trong engine (không dùng file ghi âm), kiểm chứng bằng phổ và độ dài chứ chưa nghe bằng tai;
  muốn tiếng cười thật hơn, nạp file vào 8 pad "Âm thanh của bạn".
- Chất lượng âm thanh thật: Auto-Tune, hòa âm và reverb nghe thế nào qua tai nghe. Bài test chỉ đo tần số và mức tín hiệu.
- Độ trễ thật của từng máy (emulator không có đường âm thanh thật), và độ chính xác của phép đo độ trễ bằng chirp.
- Thu âm thanh YouTube trên máy thật: Android cho phép thu âm thanh của chính app, nhưng độ trễ của đường thu khác độ trễ phát,
  nên có thanh **Căn nhạc nền khi thu** để chỉnh tay cho giọng và nhạc khớp nhau trong file. Emulator chỉ xác nhận luồng thu chạy,
  chưa có nhạc thật chạy qua.
- Trang YouTube trong WebView có thể đổi giao diện hoặc hiện quảng cáo, đăng nhập, bảng đồng ý theo vùng. App không tải hay lưu
  video; chỉ nghe lại âm thanh đang phát trong chính app. Bản thu có thể chứa nhạc nền (tắt bằng công tắc
  "Ghi cả nhạc nền vào bản thu"), hãy tôn trọng bản quyền khi chia sẻ.

## Build

GitHub Actions (`.github/workflows/android.yml`) tự chạy khi push:

1. `Native engine tests`: build và chạy test C++ trên máy chủ.
2. `Build APK`: `assembleDebug` + `assembleRelease`.
3. `Emulator smoke test`: cài và chạy cả hai APK trên emulator, chụp ảnh màn hình
   (đẩy lên nhánh `ci-smoke`).

Phát hành: đẩy tag dạng `v1.0.0`, workflow `.github/workflows/release.yml` build bản release và đính APK
vào trang Releases.

Build local (cần JDK 17, Android SDK 35, NDK 27.0.12077973, CMake 3.22.1):

```bash
./gradlew assembleRelease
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
3. Bấm nút nguồn tròn trên thanh mic để bật mic, rồi bấm **AUTO** và hát vài câu trong 8 giây: app tự chỉnh theo giọng bạn.
   Muốn chỉnh tay thì chạm icon tương ứng (Auto-Tune, Hòa âm, EQ, Vang, Khử ồn, Nén giọng, Âm lượng, Hiệu ứng, Preset, Thu âm, Nhạc nền, Thiết bị), chỉnh trong trang đó rồi bấm Quay lại.
4. Mở một bài hát trong khung YouTube. Lần đầu bật mic, Android hỏi quyền nghe âm thanh của app: bấm **Bắt đầu** để app dò tông của nhạc (cần Android 10 trở lên, mất khoảng 10 giây sau khi bài phát).
   Nếu lỡ từ chối, chạm dòng "Chạm để bật nghe nhạc YouTube" ở màn chính. Dùng nút **Thu nhỏ** để thu gọn video, **Cửa sổ nhỏ** để giữ video khi sang app khác.
5. Ô **TÔNG** ở thanh mic hiện "chờ nhạc" cho tới khi nghe được tông của bài (ví dụ "C = Am · theo nhạc"; C trưởng và La thứ dùng chung các nốt). Từ lúc đó Auto-Tune kéo giọng về đúng các nốt của bài, kể cả khi bài lệch chuẩn đôi chút.
   Đổi bài thì app tự dò lại. Muốn tự chọn tông, bấm Trưởng / Thứ trong mục Auto-Tune; nút +1 / −1 đổi nửa cung ngay trên màn chính.
6. Vào icon **Thiết bị**, bấm **Đo độ trễ** (đặt mic gần loa) để app tự bù độ trễ khi ghi âm.
7. Máy giật hoặc vỡ tiếng: bật **Chế độ máy yếu** trong Cài đặt (app cũng tự gợi ý sau vài lần xrun).
8. Gặp lỗi: Cài đặt → **Xuất log lỗi**, gửi file log cho nhà phát triển.

## Cấu trúc

```
app/src/main/
  cpp/            Engine C++ (Oboe, DSP, mixer, recorder, probe, JNI)
  java/.../mini/
    audio/        JNI, controller, quét thiết bị, foreground service, thu âm thanh phát lại, giải mã SFX
    data/         Log file, cài đặt, preset, thư viện SFX
    youtube/      WebView YouTube dùng chung cho cả app
    ui/           Compose: theme, components, studio, youtube, settings
native-tests/     Test C++ chạy trên máy host
docs/             Kiến trúc
```
