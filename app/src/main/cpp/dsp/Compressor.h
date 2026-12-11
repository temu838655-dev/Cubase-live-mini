#pragma once

#include <atomic>

#include "dsp/Common.h"
#include "dsp/DspProcessor.h"

namespace cl {

/**
 * Feed-forward peak compressor with soft knee, attack / release in the dB domain,
 * make-up gain and a dry/wet mix (parallel compression).
 *
 * In Low-End Mode the engine raises the control-rate divisor: the level detector and gain
 * computer then run once every N samples and the gain is interpolated in between.
 */
class Compressor final : public DspProcessor {
 public:
  enum Param : int {
    kThresholdDb = 0,
    kRatio,
    kAttackMs,
    kReleaseMs,
    kKneeDb,
    kMakeupDb,
    kMix,  // 0 = dry, 1 = fully compressed
    kParamCount
  };

  Compressor();

  void prepare(float sampleRate, int maxBlockFrames) override;
  void reset() override;
  void process(float* samples, int numFrames) override;
  bool setParam(int paramId, float value) override;
  float getParam(int paramId) const override;

  /** 1..8. Values above 1 trade a little detector accuracy for CPU. */
  void setControlRateDivisor(int divisor);

  /** Largest gain reduction of the last block in dB (>= 0). Safe from the UI thread. */
  float gainReductionDb() const { return grMeter_.load(std::memory_order_relaxed); }

 private:
  AtomicParam params_[kParamCount];
  std::atomic<int> divisor_{1};
  std::atomic<float> grMeter_{0.0f};
  float sampleRate_ = 48000.0f;
  float gainDb_ = 0.0f;   // smoothed gain change in dB (<= 0)
  float lastLin_ = 1.0f;  // linear gain (incl. make-up) at the end of the previous group
};

}  // namespace cl
