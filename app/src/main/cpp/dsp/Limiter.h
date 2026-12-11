#pragma once

#include <atomic>

#include "dsp/Common.h"

namespace cl {

/**
 * Stereo-linked safety limiter on the master bus: instant attack, smooth release, then a
 * hard clamp to +/-1. It is a guard against clipping the DAC, not a mastering limiter.
 */
class Limiter {
 public:
  void prepare(float sampleRate) {
    sampleRate_ = sampleRate;
    setReleaseMs(80.0f);
    reset();
  }

  void reset() {
    gain_ = 1.0f;
    meter_.store(0.0f, std::memory_order_relaxed);
  }

  void setCeilingDb(float db) { ceiling_ = dbToLin(clampf(db, -24.0f, 0.0f)); }

  void setReleaseMs(float ms) { releaseCoef_ = msToCoef(clampf(ms, 5.0f, 1000.0f), sampleRate_); }

  void process(float* left, float* right, int n) {
    float worst = 1.0f;
    for (int i = 0; i < n; ++i) {
      const float peak = std::max(std::fabs(left[i]), std::fabs(right[i]));
      const float needed = peak > ceiling_ ? ceiling_ / peak : 1.0f;
      if (needed < gain_) {
        gain_ = needed;
      } else {
        gain_ = releaseCoef_ * gain_ + (1.0f - releaseCoef_);
      }
      worst = std::min(worst, gain_);
      left[i] = clampf(left[i] * gain_, -1.0f, 1.0f);
      right[i] = clampf(right[i] * gain_, -1.0f, 1.0f);
    }
    meter_.store(-linToDb(worst), std::memory_order_relaxed);
  }

  /** Gain reduction of the last block in dB (>= 0). */
  float gainReductionDb() const { return meter_.load(std::memory_order_relaxed); }

 private:
  float sampleRate_ = 48000.0f;
  float ceiling_ = 0.944f;  // -0.5 dBFS
  float releaseCoef_ = 0.999f;
  float gain_ = 1.0f;
  std::atomic<float> meter_{0.0f};
};

}  // namespace cl
