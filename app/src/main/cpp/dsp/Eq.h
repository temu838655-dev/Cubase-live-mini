#pragma once

#include "dsp/Biquad.h"
#include "dsp/Common.h"
#include "dsp/DspProcessor.h"

namespace cl {

/**
 * Five-band parametric equaliser: low shelf, three bells, high shelf.
 * Parameter id = band * 3 + {0 frequency Hz, 1 gain dB, 2 Q}. Bands whose gain is ~0 dB are skipped.
 */
class ParametricEq : public DspProcessor {
 public:
  static constexpr int kBands = 5;
  static constexpr int kParamCount = kBands * 3;
  enum Field : int { kFreq = 0, kGainDb = 1, kQ = 2 };

  ParametricEq();

  void prepare(float sampleRate, int maxBlockFrames) override;
  void reset() override;
  void process(float* samples, int numFrames) override;
  bool setParam(int paramId, float value) override;
  float getParam(int paramId) const override;

 private:
  void refreshCoefficients();

  float sampleRate_ = 48000.0f;
  AtomicParam params_[kParamCount];
  float applied_[kParamCount];
  bool active_[kBands] = {false, false, false, false, false};
  Biquad filters_[kBands];
};

}  // namespace cl
