#pragma once

#include <vector>

#include "dsp/Common.h"

namespace cl {

/** Stereo Freeverb-style room: 8 damped combs + 4 allpasses per channel, mono in, stereo out. */
class Reverb {
 public:
  enum Param : int { kEnabled = 0, kSize, kDamp, kMix, kParamCount };

  Reverb();

  void prepare(float sampleRate);
  void reset();

  bool setParam(int paramId, float value);
  float getParam(int paramId) const;
  bool enabled() const { return params_[kEnabled].get() >= 0.5f; }

  /** Audio thread. Writes the wet signal (not including the dry) into outL / outR. */
  void process(const float* in, float* outL, float* outR, int n);

 private:
  static constexpr int kCombs = 8;
  static constexpr int kAllpasses = 4;

  struct Comb {
    std::vector<float> buf;
    size_t idx = 0;
    float store = 0.0f;
  };
  struct Allpass {
    std::vector<float> buf;
    size_t idx = 0;
  };

  AtomicParam params_[kParamCount];
  Comb combL_[kCombs], combR_[kCombs];
  Allpass apL_[kAllpasses], apR_[kAllpasses];
  float mixSmooth_ = 0.0f;
  bool wasEnabled_ = false;
};

}  // namespace cl
