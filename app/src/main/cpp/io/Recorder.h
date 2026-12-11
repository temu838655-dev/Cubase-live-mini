#pragma once

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <string>
#include <thread>

#include "dsp/SpscRing.h"
#include "io/WavFormat.h"

namespace cl {

/**
 * Writes the master recording to a WAV file.
 * The audio thread only calls push() (lock-free copy into a ring). A worker thread converts and
 * writes to disk, so a slow storage write can never glitch the audio callback.
 */
class Recorder {
 public:
  enum StartResult : int {
    kOk = 0,
    kAlreadyRecording = -1,
    kOpenFailed = -2,
    kBadArgs = -3,
  };

  Recorder();
  ~Recorder();

  Recorder(const Recorder&) = delete;
  Recorder& operator=(const Recorder&) = delete;

  /** Opens the file and starts the writer thread. Non-realtime. */
  int start(const std::string& path, int sampleRate, WavSampleFormat format);

  /** Flushes pending audio, patches the header and closes the file. Returns frames written. */
  int64_t stop();

  bool isRecording() const { return accepting_.load(std::memory_order_acquire); }

  /** Audio thread. Interleaved stereo. Frames that do not fit in the ring are counted as dropped. */
  void push(const float* interleavedStereo, int frames);

  int64_t framesWritten() const { return framesWritten_.load(std::memory_order_relaxed); }
  int64_t framesDropped() const { return framesDropped_.load(std::memory_order_relaxed); }
  bool hadWriteError() const { return writeError_.load(std::memory_order_relaxed); }

  static constexpr int kChannels = 2;

 private:
  void writerLoop();
  void finalizeHeader();

  SpscRing<float> ring_;
  std::thread worker_;
  std::atomic<bool> accepting_{false};
  std::atomic<bool> stopRequested_{false};
  std::atomic<int64_t> framesWritten_{0};
  std::atomic<int64_t> framesDropped_{0};
  std::atomic<bool> writeError_{false};

  FILE* file_ = nullptr;
  WavSampleFormat format_ = WavSampleFormat::kPcm16;
  int sampleRate_ = 48000;
  uint32_t ditherState_ = 0x12345678u;
};

}  // namespace cl
