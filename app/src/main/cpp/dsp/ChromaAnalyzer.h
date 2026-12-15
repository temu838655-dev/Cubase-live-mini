#pragma once

#include <atomic>
#include <memory>
#include <vector>

#include "dsp/Biquad.h"
#include "dsp/Fft.h"
#include "dsp/KeyEstimator.h"

namespace cl {

/**
 * Detects the key and the tuning of the backing track. Stereo frames are mixed to mono, decimated
 * to ~12 kHz and transformed in 8192-point frames. Spectral peaks are corrected for the track's own
 * tuning (a song that sits 30 cents off A = 440 Hz is common), kept only when they sit on a note,
 * and folded into a full-range and a bass chroma vector that feed a KeyEstimator.
 * Runs on the capture thread (never the audio callback); results are atomics.
 */
class ChromaAnalyzer {
 public:
  ChromaAnalyzer();

  /** Allocates. Call with the capture stopped. */
  void prepare(float sampleRate);
  void reset();

  /** Any thread. The capture thread clears the memory before its next block, e.g. when a new song starts. */
  void requestReset() {
    resetRequested_.store(true, std::memory_order_relaxed);
    valid_.store(false, std::memory_order_relaxed);
    score_.store(0.0f, std::memory_order_relaxed);
    mass_.store(0.0f, std::memory_order_relaxed);
    tuningCents_.store(0.0f, std::memory_order_relaxed);
  }

  /** Capture thread only. Interleaved stereo. */
  void push(const float* interleavedStereo, size_t frames);

  /** Any thread. */
  KeyEstimator::Result result() const;

  /** Any thread. Offset of the track from A = 440 Hz in cents, 0 while it is unknown or negligible. */
  float tuningCents() const { return tuningCents_.load(std::memory_order_relaxed); }

 private:
  static constexpr int kFrame = 8192;
  static constexpr int kHop = 4096;

  void analyzeFrame();

  float sampleRate_ = 48000.0f;
  float dsRate_ = 12000.0f;
  int decim_ = 4;
  int phase_ = 0;
  Biquad lp1_, lp2_;
  std::unique_ptr<Fft> fft_;
  std::vector<float> frame_, re_, im_, window_, mag_;
  int fill_ = 0;
  KeyEstimator key_;
  int frames_ = 0;
  bool ready_ = false;

  struct Peak {
    float midi;
    float weight;
    bool bass;
  };
  std::vector<Peak> peaks_;
  double tuneCos_ = 0.0;
  double tuneSin_ = 0.0;
  double tuneWeight_ = 0.0;

  std::atomic<bool> valid_{false};
  std::atomic<int> root_{0};
  std::atomic<bool> minor_{false};
  std::atomic<float> score_{0.0f};
  std::atomic<float> mass_{0.0f};
  std::atomic<float> tuningCents_{0.0f};
  std::atomic<bool> resetRequested_{false};
};

}  // namespace cl
