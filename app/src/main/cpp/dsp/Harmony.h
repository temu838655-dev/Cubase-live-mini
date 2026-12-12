#pragma once

#include <atomic>
#include <vector>

#include "dsp/Common.h"
#include "dsp/PitchShifter.h"
#include "dsp/Scale.h"
#include "dsp/Tuner.h"

namespace cl {

/**
 * Live harmony: two extra voices (a third and a fifth above, in the chosen scale) made by shifting
 * the dry voice. The interval is taken from the note the tuner locked onto, and stacked on top of
 * whatever correction the tuner applies, so the harmony follows the lead.
 */
class Harmony {
 public:
  enum Param : int { kEnabled = 0, kThirdLevel, kFifthLevel, kParamCount };

  Harmony();

  void prepare(float sampleRate, int maxBlockFrames);
  void reset();

  bool setParam(int paramId, float value);
  float getParam(int paramId) const;
  bool enabled() const { return params_[kEnabled].get() >= 0.5f; }

  /**
   * Audio thread. dry: the voice before the tuner; writes stereo harmony into outL / outR
   * (overwritten, n frames).
   */
  void process(const float* dry, int n, const Tuner& tuner, float* outL, float* outR);

 private:
  AtomicParam params_[kParamCount];
  PitchShifter third_, fifth_;
  float sampleRate_ = 48000.0f;
  float voicedGain_ = 0.0f;
  float voicedCoef_ = 0.99f;
  float levelThird_ = 0.0f;
  float levelFifth_ = 0.0f;
  float levelCoef_ = 0.99f;
  float ratioThird_ = 1.0f;
  float ratioFifth_ = 1.0f;
  float smoothThird_ = 1.0f;
  float smoothFifth_ = 1.0f;
  float ratioCoef_ = 0.99f;
  bool wasEnabled_ = false;
};

}  // namespace cl
