#include "engine/EngineLogger.h"

#include <chrono>
#include <cstdarg>
#include <cstring>
#include <ctime>

#if defined(__ANDROID__)
#include <android/log.h>
#endif

namespace cl {

namespace {

constexpr long kMaxLogBytes = 1536 * 1024;

int64_t realtimeNs() {
  timespec ts{};
  clock_gettime(CLOCK_REALTIME, &ts);
  return static_cast<int64_t>(ts.tv_sec) * 1000000000ll + ts.tv_nsec;
}

const char* levelChar(LogLevel l) {
  switch (l) {
    case LogLevel::Debug: return "D";
    case LogLevel::Info: return "I";
    case LogLevel::Warn: return "W";
    case LogLevel::Error: return "E";
  }
  return "?";
}

#if defined(__ANDROID__)
int androidPriority(LogLevel l) {
  switch (l) {
    case LogLevel::Debug: return ANDROID_LOG_DEBUG;
    case LogLevel::Info: return ANDROID_LOG_INFO;
    case LogLevel::Warn: return ANDROID_LOG_WARN;
    case LogLevel::Error: return ANDROID_LOG_ERROR;
  }
  return ANDROID_LOG_INFO;
}
#endif

}  // namespace

EngineLogger& EngineLogger::instance() {
  static EngineLogger logger;
  return logger;
}

EngineLogger::EngineLogger() : rtRing_(2048) {}

EngineLogger::~EngineLogger() { shutdown(); }

void EngineLogger::init(const std::string& path) {
  {
    std::lock_guard<std::mutex> lock(mutex_);
    if (file_ != nullptr || path.empty()) return;
    path_ = path;
    file_ = std::fopen(path.c_str(), "ab");
    if (file_ == nullptr) return;
    std::fseek(file_, 0, SEEK_END);
    bytesWritten_ = std::ftell(file_);
    if (bytesWritten_ < 0) bytesWritten_ = 0;
  }
  log(LogLevel::Info, "Log", "==== log opened ====");

  bool expected = false;
  if (running_.compare_exchange_strong(expected, true)) {
    worker_ = std::thread(&EngineLogger::workerLoop, this);
  }
}

void EngineLogger::shutdown() {
  if (running_.exchange(false) && worker_.joinable()) worker_.join();
  std::lock_guard<std::mutex> lock(mutex_);
  if (file_ != nullptr) {
    drainRtLocked();
    std::fclose(file_);
    file_ = nullptr;
  }
}

void EngineLogger::log(LogLevel level, const char* tag, const char* fmt, ...) {
  char message[768];
  va_list args;
  va_start(args, fmt);
  std::vsnprintf(message, sizeof(message), fmt, args);
  va_end(args);

#if defined(__ANDROID__)
  __android_log_print(androidPriority(level), tag, "%s", message);
#endif

  std::lock_guard<std::mutex> lock(mutex_);
  writeLineLocked(level, tag, message, realtimeNs());
}

void EngineLogger::logRt(RtEvent event, int64_t a, int64_t b) {
  RtRecord rec{realtimeNs(), a, b, static_cast<int32_t>(event), 0};
  if (rtRing_.write(&rec, 1) == 0) rtDropped_.fetch_add(1, std::memory_order_relaxed);
}

void EngineLogger::flush() {
  std::lock_guard<std::mutex> lock(mutex_);
  drainRtLocked();
  if (file_ != nullptr) std::fflush(file_);
}

std::string EngineLogger::path() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return path_;
}

void EngineLogger::writeLineLocked(LogLevel level, const char* tag, const char* message, int64_t timestampNs) {
  if (file_ == nullptr) return;
  rotateIfNeededLocked();
  if (file_ == nullptr) return;

  const time_t secs = static_cast<time_t>(timestampNs / 1000000000ll);
  const int millis = static_cast<int>((timestampNs / 1000000ll) % 1000);
  tm local{};
  localtime_r(&secs, &local);
  char stamp[32];
  std::strftime(stamp, sizeof(stamp), "%Y-%m-%d %H:%M:%S", &local);

  const int written = std::fprintf(file_, "%s.%03d [%s][%s] %s\n", stamp, millis, levelChar(level), tag, message);
  if (written > 0) bytesWritten_ += written;
  if (level >= LogLevel::Warn) std::fflush(file_);
}

void EngineLogger::rotateIfNeededLocked() {
  if (file_ == nullptr || bytesWritten_ < kMaxLogBytes) return;
  std::fclose(file_);
  file_ = nullptr;
  const std::string backup = path_ + ".1";
  std::remove(backup.c_str());
  std::rename(path_.c_str(), backup.c_str());
  file_ = std::fopen(path_.c_str(), "wb");
  bytesWritten_ = 0;
}

void EngineLogger::drainRtLocked() {
  RtRecord rec;
  char message[160];
  while (rtRing_.read(&rec, 1) == 1) {
    LogLevel level = LogLevel::Warn;
    const char* tag = "Audio";
    switch (static_cast<RtEvent>(rec.event)) {
      case RtEvent::OutputXRun:
        std::snprintf(message, sizeof(message), "XRUN output: total=%lld bufferFrames=%lld",
                      static_cast<long long>(rec.a), static_cast<long long>(rec.b));
        break;
      case RtEvent::InputXRun:
        std::snprintf(message, sizeof(message), "XRUN input: total=%lld", static_cast<long long>(rec.a));
        break;
      case RtEvent::BufferGrow:
        level = LogLevel::Info;
        std::snprintf(message, sizeof(message), "Output buffer grown %lld -> %lld frames",
                      static_cast<long long>(rec.a), static_cast<long long>(rec.b));
        break;
      case RtEvent::InputUnderrun:
        std::snprintf(message, sizeof(message), "Mic underrun (read returned fewer frames): total=%lld",
                      static_cast<long long>(rec.a));
        break;
      case RtEvent::InputDrain:
        level = LogLevel::Info;
        std::snprintf(message, sizeof(message), "Mic backlog trimmed: %lld frames discarded",
                      static_cast<long long>(rec.a));
        break;
      case RtEvent::BackingUnderrun:
        std::snprintf(message, sizeof(message), "Backing underrun: total=%lld", static_cast<long long>(rec.a));
        break;
      case RtEvent::BackingSkip:
        level = LogLevel::Info;
        std::snprintf(message, sizeof(message), "Backing queue trimmed: %lld frames skipped",
                      static_cast<long long>(rec.a));
        break;
      case RtEvent::RecorderOverflow:
        std::snprintf(message, sizeof(message), "Recorder ring overflow: %lld frames dropped in total",
                      static_cast<long long>(rec.a));
        break;
      case RtEvent::CpuOverload:
        std::snprintf(message, sizeof(message), "Audio callback used %.1f%% of its period",
                      static_cast<double>(rec.a) / 10.0);
        break;
      default:
        std::snprintf(message, sizeof(message), "Unknown RT event %d a=%lld b=%lld", rec.event,
                      static_cast<long long>(rec.a), static_cast<long long>(rec.b));
        break;
    }
#if defined(__ANDROID__)
    __android_log_print(androidPriority(level), tag, "%s", message);
#endif
    writeLineLocked(level, tag, message, rec.timestampNs);
  }

  const int64_t dropped = rtDropped_.exchange(0, std::memory_order_relaxed);
  if (dropped > 0) {
    std::snprintf(message, sizeof(message), "%lld audio-thread log events were dropped (queue full)",
                  static_cast<long long>(dropped));
    writeLineLocked(LogLevel::Warn, "Audio", message, realtimeNs());
  }
}

void EngineLogger::workerLoop() {
  while (running_.load(std::memory_order_acquire)) {
    std::this_thread::sleep_for(std::chrono::milliseconds(100));
    std::lock_guard<std::mutex> lock(mutex_);
    drainRtLocked();
    if (file_ != nullptr) std::fflush(file_);
  }
}

}  // namespace cl
