#pragma once

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <mutex>
#include <string>
#include <thread>

#include "dsp/SpscRing.h"

namespace cl {

enum class LogLevel : int { Debug = 0, Info = 1, Warn = 2, Error = 3 };

/** Events the audio thread can report without formatting, locking or allocating. */
enum class RtEvent : int32_t {
  OutputXRun = 1,        // a = total output xruns, b = current buffer frames
  InputXRun = 2,         // a = total input xruns
  BufferGrow = 3,        // a = old buffer frames, b = new buffer frames
  InputUnderrun = 4,     // a = total underruns
  InputDrain = 5,        // a = frames discarded to cut latency
  BackingUnderrun = 6,   // a = total underruns
  BackingSkip = 7,       // a = frames skipped to cut latency
  RecorderOverflow = 8,  // a = total frames dropped
  CpuOverload = 9,       // a = callback load in permille (1000 = whole period)
};

/**
 * Process-wide log file. Normal calls (log) format and write directly under a mutex.
 * logRt() is wait-free: it pushes a small POD into a ring and a worker thread formats it, so the
 * audio callback can report xruns without ever touching the file system.
 * The file rotates at ~1.5 MB (keeps one ".1" backup) so it cannot grow without bound.
 */
class EngineLogger {
 public:
  static EngineLogger& instance();

  /** Opens (appends to) the log file. Safe to call again; the first path wins. */
  void init(const std::string& path);
  void shutdown();

  void log(LogLevel level, const char* tag, const char* fmt, ...) __attribute__((format(printf, 4, 5)));

  /** Audio-thread safe. */
  void logRt(RtEvent event, int64_t a = 0, int64_t b = 0);

  /** Drains pending RT events to the file right now (also done by the worker every 100 ms). */
  void flush();

  std::string path() const;

 private:
  EngineLogger();
  ~EngineLogger();
  EngineLogger(const EngineLogger&) = delete;
  EngineLogger& operator=(const EngineLogger&) = delete;

  struct RtRecord {
    int64_t timestampNs;
    int64_t a;
    int64_t b;
    int32_t event;
    int32_t pad;
  };

  void writeLineLocked(LogLevel level, const char* tag, const char* message, int64_t timestampNs);
  void drainRtLocked();
  void rotateIfNeededLocked();
  void workerLoop();

  mutable std::mutex mutex_;
  std::string path_;
  FILE* file_ = nullptr;
  long bytesWritten_ = 0;

  SpscRing<RtRecord> rtRing_;
  std::atomic<int64_t> rtDropped_{0};
  std::atomic<bool> running_{false};
  std::thread worker_;
};

}  // namespace cl
