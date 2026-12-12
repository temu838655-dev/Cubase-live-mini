#pragma once

#include <atomic>
#include <memory>
#include <vector>

#include "dsp/Biquad.h"
#include "dsp/Fft.h"
#include "dsp/KeyEstimator.h"

namespace cl {

/**
 * Detects the key of the backing track. Stereo frames are mixed to mono, decimated to ~12 kHz,
 * transformed in 8192-point frames and folded into a 12-bin chroma vector that feeds a
 * KeyEstimator. Runs on the capture thread (never the audio callback); results are atomics.
 */
class ChromaAnalyzer {
 public:
  ChromaAnalyzer();

  /** Allocates. Call with the capture stopped. */
  void prepare(float sampleRate);
  void reset();

  /** Capture thread only. Interleaved stereo. */
  void push(const float* interleavedStereo, size_t frames);

  /** Any thread. */
  KeyEstimator::Result result() const;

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

  std::atomic<bool> valid_{false};
  std::atomic<int> root_{0};
  std::atomic<bool> minor_{false};
  std::atomic<float> score_{0.0f};
  std::atomic<float> mass_{0.0f};
};

}  // namespace cl
