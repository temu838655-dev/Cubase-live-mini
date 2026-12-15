package com.cubaselive.mini.ui.theme

import java.util.Locale

/** Every user-visible string. Vietnamese only for now; one place to translate later. */
object UiText {
    const val APP_TITLE = "CUBASE LIVE MINI"
    const val SETTINGS = "Cài đặt"
    const val BACK = "Quay lại"
    const val LOADING = "Đang tải"
    const val RETRY = "Thử lại"

    // Status chip
    const val STATUS_STOPPED = "NGHỈ"
    const val STATUS_STARTING = "ĐANG MỞ"
    const val STATUS_LIVE = "TRỰC TIẾP"
    const val STATUS_RESTARTING = "KẾT NỐI LẠI"
    const val STATUS_ERROR = "LỖI"

    // Permission
    const val PERM_TITLE = "Cần quyền micro"
    const val PERM_MESSAGE = "Cubase Live Mini cần micro để thu và xử lý giọng hát trực tiếp. Âm thanh chỉ được xử lý trên máy của bạn."
    const val PERM_DENIED_MESSAGE = "Quyền micro đã bị từ chối. Hãy bật lại trong cài đặt ứng dụng để tiếp tục."
    const val PERM_GRANT = "Cấp quyền micro"
    const val PERM_OPEN_SETTINGS = "Mở cài đặt ứng dụng"

    // Empty / fatal
    const val NO_INPUT_TITLE = "Không tìm thấy micro"
    const val NO_INPUT_MESSAGE = "Hãy cắm tai nghe có mic hoặc micro USB, rồi quét lại thiết bị."
    const val RESCAN = "Quét lại thiết bị"
    const val FATAL_TITLE = "Engine âm thanh không khởi động được"
    const val FATAL_MESSAGE = "Không nạp được thư viện âm thanh gốc của app. Hãy mở Cài đặt, xuất log lỗi và gửi cho nhà phát triển."
    const val EXPORT_LOG = "Xuất log lỗi"

    // Engine panel
    const val PANEL_ENGINE = "Engine"
    const val INPUT_LABEL = "Micro"
    const val OUTPUT_LABEL = "Đầu ra (loa / tai nghe)"
    const val START = "BẬT ENGINE"
    const val STOP = "DỪNG ENGINE"
    const val ADVICE_SPEAKER = "Đang dùng loa ngoài và mic máy: nghe lại giọng sẽ bị hú. Hãy cắm tai nghe, hoặc tắt \"Nghe lại giọng\" ở Mixer."
    const val ADVICE_SPEAKER_SHORT = "Loa ngoài + mic máy sẽ bị hú. Cắm tai nghe nhé."
    const val ADVICE_BLUETOOTH_SHORT = "Bluetooth bị trễ, không hợp để hát live."
    const val ADVICE_BLUETOOTH = "Tai nghe Bluetooth trễ 100–300 ms, không hợp để hát live. Dùng tai nghe có dây nếu có thể."
    const val START_FAILED_TITLE = "Không mở được engine"
    const val ENGINE_ERROR_TITLE = "Engine gặp lỗi"
    const val ENGINE_RECONNECTING = "Thiết bị âm thanh vừa thay đổi, đang kết nối lại…"
    const val LOW_END_HINT = "Phát hiện nhiều lần vỡ tiếng (xrun). Bật Chế độ máy yếu để ổn định hơn?"
    const val LOW_END_ENABLE = "Bật ngay"
    const val LATER = "Để sau"

    const val STAT_RTT = "ĐỘ TRỄ VÒNG"
    const val STAT_BUFFER = "BUFFER"
    const val STAT_API = "API"
    const val STAT_XRUN = "XRUN"
    const val STAT_CPU = "CPU"

    const val PROBE_BUTTON = "Đo độ trễ"
    const val PROBE_RUNNING = "Đang đo…"
    const val PROBE_NEEDS_ENGINE = "Bật engine để đo độ trễ"
    const val PROBE_HINT = "Đặt mic gần loa. Với tai nghe, hãy đưa mic sát tai nghe."
    const val PROBE_FAIL_NOT_RUNNING = "Engine chưa chạy hoặc đang ghi âm."
    const val PROBE_FAIL_NO_SIGNAL = "Không thu được tiếng bíp. Tăng âm lượng, đưa mic gần loa rồi đo lại."
    const val PROBE_FAIL_INCONSISTENT = "Kết quả các lần bíp không khớp nhau (môi trường ồn). Đo lại ở nơi yên tĩnh hơn."
    const val PROBE_FAIL_TOO_SHORT = "Dữ liệu thu quá ngắn. Hãy đo lại."
    const val PROBE_FAIL_TIMEOUT = "Hết thời gian chờ phép đo. Hãy đo lại."

    // Meters
    const val PANEL_METERS = "Mức tín hiệu"
    const val METER_IN = "VÀO"
    const val METER_OUT_L = "RA L"
    const val METER_OUT_R = "RA R"
    const val METER_GR = "NÉN"

    // DSP
    const val PANEL_GATE = "Cổng ồn"
    const val PANEL_COMPRESSOR = "Nén giọng"
    const val KNOB_THRESHOLD = "Ngưỡng"
    const val KNOB_RANGE = "Giảm"
    const val KNOB_HOLD = "Giữ"
    const val KNOB_RELEASE = "Nhả"
    const val KNOB_RATIO = "Tỉ lệ"
    const val KNOB_ATTACK = "Tấn công"
    const val KNOB_MAKEUP = "Bù"
    const val KNOB_MIX = "Trộn"
    const val GATE_OPEN = "MỞ"
    const val GATE_CLOSED = "ĐÓNG"

    // Mixer
    const val PANEL_MIXER = "Mixer"
    const val MIX_MIC = "Mic (chỉnh tay)"
    const val MIX_AGC_TITLE = "Tự tăng âm mic"
    const val MIX_AGC_SUBTITLE = "Tự nâng giọng nhỏ hoặc hát xa mic lên mức dễ nghe, giảm khi quá to"
    const val MIX_AGC_MAX = "Tăng tối đa"
    const val MIX_VOICE = "Giọng"
    const val MIX_SFX = "Hiệu ứng"
    const val MIX_MASTER = "Master"
    const val MONITOR_TITLE = "Nghe lại giọng"
    const val MONITOR_SUBTITLE = "Tắt khi dùng loa ngoài để tránh hú"

    // SFX
    const val PANEL_SFX = "Pad hiệu ứng"
    const val SFX_CAT_LIVE = "Live & khán giả"
    const val SFX_CAT_FUN = "Hài & game show"
    const val SFX_CAT_MUSIC = "Nhạc cụ & nhịp"
    const val SFX_STOP = "Dừng"
    const val SFX_STOP_ALL = "Dừng hết"
    const val SFX_ALL = "Tất cả"
    const val SFX_NEEDS_ENGINE = "Bật mic ở nút nguồn thì các pad mới phát tiếng."
    const val PADS_OFF = "Bật mic để dùng phím live: cười, vỗ tay, hoan hô…"
    const val PADS_STARTING = "Đang bật mic…"
    const val PADS_ENABLE = "BẬT"

    // Record
    const val PANEL_RECORD = "Ghi âm"
    const val REC_START = "Bắt đầu ghi"
    const val REC_STOP = "Dừng ghi"
    const val REC_FORMAT = "ĐỊNH DẠNG"
    const val REC_NEEDS_ENGINE = "Bật engine để ghi âm"
    const val REC_EXPORTING = "Đang xuất AAC…"
    const val REC_SAVED = "Đã lưu bản ghi"
    const val REC_FAILED = "Ghi âm thất bại"
    const val SHARE = "Chia sẻ"
    const val DISMISS = "Ẩn"

    // Settings
    const val SET_PERFORMANCE = "Hiệu năng"
    const val SET_LOW_END_TITLE = "Chế độ máy yếu"
    const val SET_LOW_END_SUBTITLE = "Giảm tốc độ xử lý phụ, tắt hiệu ứng đồ họa nặng và dùng buffer lớn hơn để tránh vỡ tiếng."
    const val SET_LOG = "Nhật ký lỗi"
    const val SET_LOG_DESC = "File log ẩn ghi sample rate, buffer, thiết bị vào/ra, xrun và trạng thái luồng Oboe."
    const val SET_REFRESH = "Làm mới"
    const val SET_LOG_EMPTY = "Chưa có dòng log nào."
    const val SET_LOG_ERROR = "Không đọc được file log."
    const val SET_EXPORT_FAILED = "Không tạo được file log. Hãy thử lại."
    const val SET_DEVICE = "Thiết bị và ứng dụng"

    // Auto-Tune and key
    const val PANEL_AUTOTUNE = "Auto-Tune & Key"
    const val AT_NO_PITCH = "—"
    const val KEY_LABEL = "KEY"
    const val KEY_DOWN_DESC = "Hạ key nửa cung"
    const val KEY_UP_DESC = "Tăng key nửa cung"
    const val KEY_FOLLOW_TITLE = "Tự dò key"
    const val KEY_FOLLOW_SUBTITLE = "Theo tông của nhạc YouTube đang phát; chưa nghe được nhạc thì Auto-Tune đứng yên"
    const val KEY_FROM_BACKING = "Nhạc YouTube"
    const val KEY_NO_MUSIC_YET = "chưa nghe thấy nhạc"
    const val KEY_LISTENING = "đang nghe…"
    const val KEY_RESET = "Dò lại"
    const val KNOB_RETUNE = "Tốc độ"
    const val KNOB_AMOUNT = "Mức độ"
    const val RETUNE_INSTANT = "Tức thì"
    const val AT_LATENCY_NOTE = "Auto-Tune thêm vài ms trễ cho giọng bạn nghe lại; bản thu vẫn khớp nhạc."

    // Harmony
    const val PANEL_HARMONY = "Hòa âm"
    const val HARMONY_THIRD = "Bè quãng 3"
    const val HARMONY_FIFTH = "Bè quãng 5"
    const val HARMONY_HINT = "Hát một nốt, app tự thêm bè quãng 3 và 5 theo key đang chọn."

    // EQ
    const val PANEL_EQ = "EQ giọng"
    const val EQ_BASIC = "Cơ bản"
    const val EQ_PRO = "Chuyên sâu"
    const val EQ_BASS = "Trầm"
    const val EQ_MID = "Giữa"
    const val EQ_TREBLE = "Cao"
    const val KNOB_FREQ = "Tần số"
    const val KNOB_GAIN = "Mức"
    const val KNOB_Q = "Q"

    // Reverb
    const val PANEL_REVERB = "Reverb phòng thu"
    const val KNOB_SIZE = "Phòng"
    const val KNOB_DAMP = "Dịu"

    // Presets
    const val PANEL_PRESETS = "Preset"
    const val PRESET_SAVE = "Lưu"
    const val PRESET_SAVE_TITLE = "Lưu cài đặt hiện tại"
    const val PRESET_NAME_LABEL = "Tên preset"
    const val PRESET_CONFIRM = "Lưu"
    const val PRESET_CANCEL = "Hủy"
    const val PRESET_DELETE = "Xóa"
    const val PRESET_LOADING = "Đang tải preset"
    const val PRESET_EMPTY_TITLE = "Chưa có preset của bạn"
    const val PRESET_EMPTY_BODY = "Chỉnh giọng theo ý rồi bấm Lưu để dùng lại lần sau."
    const val PRESET_YOURS = "CỦA BẠN"
    const val PRESET_BUILT_IN = "CÓ SẴN"
    const val PRESET_SAVE_FAILED = "Không lưu được preset. Hãy thử tên khác."
    const val PRESET_LOAD_FAILED = "Không đọc được preset này."
    const val PRESET_TOO_NEW = "Preset này tạo bởi phiên bản app mới hơn nên chưa mở được."

    fun hz(value: Float): String =
        if (value >= 1000f) String.format(Locale.US, "%.1f kHz", value / 1000f) else String.format(Locale.US, "%.0f Hz", value)
    fun q(value: Float): String = String.format(Locale.US, "%.2f", value)
    fun keyShift(shift: Int): String = if (shift == 0) "" else String.format(Locale.US, "%+d nửa cung", shift)
    fun cents(value: Int): String = String.format(Locale.US, "%+d cent", value)
    fun confidence(score: Float): String = String.format(Locale.US, "%.0f%%", (score.coerceIn(0f, 1f)) * 100f)
    fun presetSaved(name: String) = "Đã lưu \"$name\""
    fun presetLoaded(name: String) = "Đã áp dụng \"$name\""
    fun presetDeleted(name: String) = "Đã xóa \"$name\""

    // YouTube player and backing capture
    const val PANEL_BACKING = "Nhạc nền YouTube"
    const val YT_BACK = "Quay lại"
    const val YT_HOME = "Trang chủ"
    const val YT_RELOAD = "Tải lại"
    const val YT_PASTE = "Dán link"
    const val YT_MINI = "Thu nhỏ"
    const val YT_EXPAND = "Mở rộng"
    const val YT_PIP = "Cửa sổ nhỏ"
    const val YT_PASTE_INVALID = "Nội dung đã sao chép không phải link YouTube."
    const val YT_ERROR_TITLE = "Không tải được YouTube"
    const val YT_MINI_HINT = "Chạm vào video để mở rộng. Nhạc vẫn phát bình thường."
    const val CAP_START = "BẬT NGHE NHẠC YOUTUBE"
    const val CAP_STOP = "TẮT NGHE NHẠC YOUTUBE"
    const val CAP_IDLE = "Chưa nghe nhạc YouTube: Auto-Tune chưa biết tông bài hát"
    const val CAP_STARTING = "Đang xin quyền nghe âm thanh"
    const val CAP_ACTIVE = "Đang nghe nhạc YouTube để dò tông"
    const val LISTEN_START = "Chạm để bật nghe nhạc YouTube: Auto-Tune sẽ hát đúng tông bài"
    const val LISTEN_ACTIVE = "Đang nghe nhạc để dò tông, mất khoảng 10 giây sau khi bài phát"
    const val CAP_NEEDS_ENGINE = "Hãy bật Engine để nhạc nền vào mixer và bản thu."
    const val CAP_LEVEL = "Nhạc nền"
    const val CAP_OFFSET = "Căn nhạc nền khi thu"
    const val CAP_OFFSET_HINT = "Nếu bản thu bị lệch giữa giọng và nhạc, kéo thanh này rồi nghe lại."
    const val CAP_REC_TITLE = "Ghi cả nhạc nền vào bản thu"
    const val CAP_REC_SUB = "Tắt nếu chỉ muốn thu riêng giọng hát"
    const val CAP_PIP_TITLE = "Tự mở cửa sổ nhỏ khi thoát app"
    const val CAP_PIP_SUB = "Giữ video phát khi bạn chuyển sang app khác lúc đang hát"
    const val CAP_HINT = "Nhạc vẫn phát ra loa hoặc tai nghe như bình thường, app chỉ nghe lại để dò key và ghi vào bản thu. Nên dùng tai nghe để micro không thu lại tiếng nhạc."
    const val CAP_NEEDS_Q = "Nghe nhạc YouTube để dò tông cần Android 10 trở lên. Hãy chọn tông bằng tay: bấm Trưởng hoặc Thứ trong mục Auto-Tune."
    const val CAP_FAILED_TITLE = "Không thu được nhạc nền"

    // Custom sound pads
    const val SFX_CUSTOM = "Âm thanh của bạn"
    const val SFX_EDIT = "Chỉnh pad"
    const val SFX_DONE = "Xong"
    const val SFX_ADD = "Thêm"
    const val SFX_REPLACE = "Chọn file khác"
    const val SFX_REMOVE = "Xóa khỏi pad"
    const val SFX_CANCEL = "Hủy"
    const val SFX_CUSTOM_HINT = "Chạm Chỉnh pad rồi chọn một file nhạc hoặc tiếng ngắn (tối đa 15 giây), ví dụ tiếng cười."
    fun sfxImportFailed(reason: String?): String =
        "Không nạp được file âm thanh" + if (reason.isNullOrBlank()) "." else ": $reason"
    fun sfxPadTitle(name: String): String = "Pad \"$name\""

    // Home grid and feature pages
    const val FEATURE_AUTO = "Auto giọng"
    const val FEATURE_AUTOTUNE = "Auto-Tune"
    const val FEATURE_HARMONY = "Hòa âm"
    const val FEATURE_EQ = "EQ"
    const val FEATURE_REVERB = "Vang"
    const val FEATURE_GATE = "Khử ồn"
    const val FEATURE_COMPRESSOR = "Nén giọng"
    const val FEATURE_MIXER = "Âm lượng"
    const val FEATURE_SFX = "Hiệu ứng"
    const val FEATURE_PRESETS = "Preset"
    const val FEATURE_RECORD = "Thu âm"
    const val FEATURE_BACKING = "Nhạc nền"
    const val FEATURE_DEVICE = "Thiết bị"
    const val FEATURE_PRESET_ON = "Đã nạp"
    const val FEATURE_PRESET_OFF = "Chưa nạp"
    const val FEATURE_REC_ON = "Đang thu"
    const val FEATURE_READY = "Sẵn sàng"
    const val FEATURE_NEEDS_MIC = "Cần bật mic"
    const val FEATURE_BACKING_ON = "Đang bắt"
    const val FEATURE_BACKING_OFF = "Chưa bắt"
    const val FEATURE_DEVICE_ON = "Đang chạy"
    const val FEATURE_DEVICE_OFF = "Đã dừng"
    const val FEATURE_MIXER_ON = "Nghe lại bật"
    const val FEATURE_MIXER_OFF = "Nghe lại tắt"
    const val FEATURE_ON = "Đang bật"
    const val FEATURE_OFF = "Đang tắt"
    const val ALL_FEATURES = "Tất cả"
    const val CLOSE = "Đóng"

    // Control strip
    const val STRIP_MIC = "MIC"
    const val STRIP_KEY = "TÔNG"
    const val STRIP_AUTO = "AUTO"
    const val STRIP_HINT_OFF = "Bấm để bật mic"
    const val STRIP_POWER_ON = "Tắt mic"
    const val STRIP_POWER_OFF = "Bật mic"
    const val STRIP_KEY_FOLLOW = "theo nhạc"
    const val STRIP_KEY_WAIT = "chờ nhạc"
    const val STRIP_KEY_NONE = "—"
    const val STRIP_KEY_ANY = "Mọi nốt"
    const val MIC_QUIET = "Mic hơi nhỏ. Hát sát mic hơn, hoặc bật Tự tăng âm ở mục Âm lượng."
    const val MIC_RETRYING = "Mic đang im lặng, thử chế độ thu khác…"
    const val MIC_NO_SIGNAL = "Mic không thu được tiếng. Kiểm tra quyền micro, tắt app khác đang dùng mic hoặc đổi mic ở mục Thiết bị."
    const val MIC_HEADPHONE_HINT = "Đang dùng tai nghe: nghe lại giọng sẽ không bị hú."

    // Auto voice
    const val AUTO_INTRO = "Bấm bắt đầu rồi hát hoặc nói to vài câu trong 8 giây. App tự chỉnh âm lượng mic, khử ồn, nén, EQ, tông và Auto-Tune cho hợp giọng bạn."
    const val AUTO_START = "BẮT ĐẦU NGHE GIỌNG"
    const val AUTO_AGAIN = "Nghe lại"
    const val AUTO_CANCEL = "Hủy"
    const val AUTO_NEEDS_ENGINE = "Hãy bật mic trước để app nghe được giọng bạn."
    const val AUTO_START_ENGINE = "Bật mic"
    const val AUTO_LISTENING = "Hãy hát một đoạn gần mic…"
    const val AUTO_STYLE = "KIỂU AUTO-TUNE"
    const val AUTO_TUNE_SWITCH = "Auto-Tune"
    const val AUTO_TUNE_SWITCH_SUB = "Tự kéo giọng về đúng nốt theo tông của bài"
    const val AUTO_DONE_TITLE = "Đã chỉnh xong theo giọng bạn"
    const val AUTO_KEY_PENDING = "Chưa nghe được nhạc YouTube nên Auto-Tune chưa chỉnh giọng. Mở bài hát và bật nghe nhạc, tông sẽ tự cập nhật."
    const val AUTO_MIC_WEAK = "Mic khá nhỏ nên đã tăng tối đa. Hãy hát gần mic hơn."
    const val AUTO_FAIL_NO_SIGNAL = "Không nghe thấy tín hiệu từ mic. Kiểm tra quyền micro, hát to hơn và gần mic hơn rồi thử lại."
    const val AUTO_FAIL_NO_VOICE = "Chưa nghe rõ giọng hát. Hãy hát hoặc ngân dài vài nốt thật rõ rồi thử lại."
    const val AUTO_FAIL_ENGINE_OFF = "Mic chưa bật. Bật mic rồi thử lại."
    const val AUTO_FAIL_TITLE = "Chưa chỉnh được"
    fun autoVoiceLine(label: String, low: String, high: String): String = "$label · $low–$high"
    fun autoGainLine(gainDb: Float): String = "Mic ${dbSigned(gainDb)}"
    fun autoGateLine(thresholdDb: Float): String = "Khử ồn từ ${db(thresholdDb)}"
    fun autoKeyLine(key: String): String = "Tông $key (tự theo bài)"
    fun keyPair(key: String, relative: String): String = "$key = $relative"
    fun tuning(cents: Float): String = String.format(Locale.US, "lệch chuẩn %+.0f cent", cents)
    fun autoStyleLine(style: String): String = "Auto-Tune kiểu $style"
    fun autoProgress(seconds: Float, total: Float): String =
        String.format(Locale.US, "%.0f / %.0f giây", seconds, total)

    // Player extras
    const val YT_FULLSCREEN = "Toàn màn hình"
    const val YT_FULLSCREEN_FAILED = "Không bật được toàn màn hình. Hãy bấm nút phóng to ngay trong khung YouTube."
    const val YT_EXIT_FULLSCREEN = "Thoát toàn màn hình"

    fun db(value: Float): String = String.format(Locale.US, "%.0f dB", value)
    fun dbSigned(value: Float): String = String.format(Locale.US, "%+.0f dB", value)
    fun db1(value: Float): String = String.format(Locale.US, "%.1f dB", value)
    fun ms(value: Float): String = String.format(Locale.US, "%.0f ms", value)
    fun ms1(value: Float): String = String.format(Locale.US, "%.1f ms", value)
    fun ratio(value: Float): String = String.format(Locale.US, "%.1f:1", value)
    fun percent(value: Float): String = String.format(Locale.US, "%.0f%%", value * 100f)
    fun clock(seconds: Float): String {
        val total = seconds.toInt().coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    fun probeOk(ms: Float): String = String.format(Locale.US, "Độ trễ vòng đo được: %.1f ms", ms)
    fun droppedFrames(frames: Long): String = "Mất $frames frame do máy quá tải. Thử bật Chế độ máy yếu."
    fun recordedLine(name: String, seconds: Float): String = "$name · ${clock(seconds)}"
}
