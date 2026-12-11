#pragma once

#include <atomic>

#include "dsp/Common.h"
#include "dsp/DspProcessor.h"

namespace cl {

/**
 * Downward gate with hysteresis, hold and independent attack / release.
 * Removes room noise and fan hiss between phrases; the vocal passes unchanged above threshold.
 */
class NoiseGate final : public DspProcessor {
 public:
  enum Param : int {
    kThresholdDb = 0,  // open threshold, dBFS
    kRangeDb,          // attenuation while closed, dB (negative)
    kAttackMs,
    kHoldMs,
    kReleaseMs,
    kHysteresisDb,     // gate closes this many dB below the open threshold
    kParamCount
  };

  NoiseGate();

  void prepare(float sampleRate, int maxBlockFrames) override;
  void reset() override;
  void process(float* samples, int numFrames) override;
  bool setParam(int paramId, float value) override;
  float getParam(int paramId) const override;

  /** 0 = fully closed, 1 = fully open (smoothed gain). Safe to read from the UI thread. */
  float openAmount() const { return openMeter_.load(std::memory_order_relaxed); }

 private:
  AtomicParam params_[kParamCount];
  std::atomic<float> openMeter_{1.0f};
  float sampleRate_ = 48000.0f;
  float env_ = 0.0f;
  float gain_ = 1.0f;
  int holdCount_ = 0;
  bool open_ = false;
  float envDecay_ = 0.0f;
};

}  // namespace cl
