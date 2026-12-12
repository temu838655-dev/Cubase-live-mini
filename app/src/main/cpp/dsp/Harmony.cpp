#include "dsp/Harmony.h"

#include <cmath>

namespace cl {

namespace {
// Third sits a little left, fifth a little right.
constexpr float kThirdL = 0.85f, kThirdR = 0.50f;
constexpr float kFifthL = 0.50f, kFifthR = 0.85f;
}  // namespace

Harmony::Harmony() {
  params_[kEnabled].set(0.0f);
  params_[kThirdLevel].set(0.6f);
  params_[kFifthLevel].set(0.5f);
}

void Harmony::prepare(float sampleRate, int /*maxBlockFrames*/) {
  sampleRate_ = sampleRate;
  third_.prepare(sampleRate);
  fifth_.prepare(sampleRate);
  voicedCoef_ = msToCoef(25.0f, sampleRate);
  levelCoef_ = msToCoef(15.0f, sampleRate);
  ratioCoef_ = msToCoef(8.0f, sampleRate);
  reset();
}

void Harmony::reset() {
  third_.reset();
  fifth_.reset();
  voicedGain_ = 0.0f;
  levelThird_ = levelFifth_ = 0.0f;
  ratioThird_ = ratioFifth_ = smoothThird_ = smoothFifth_ = 1.0f;
  wasEnabled_ = false;
}

bool Harmony::setParam(int id, float v) {
  switch (id) {
    case kEnabled: params_[id].set(v >= 0.5f ? 1.0f : 0.0f); return true;
    case kThirdLevel:
    case kFifthLevel: params_[id].set(clampf(v, 0.0f, 1.5f)); return true;
    default: return false;
  }
}

float Harmony::getParam(int id) const {
  if (id < 0 || id >= kParamCount) return 0.0f;
  return params_[id].get();
}

void Harmony::process(const float* dry, int n, const Tuner& tuner, float* outL, float* outR) {
  const bool on = enabled();
  if (!on) {
    if (wasEnabled_) reset();
    for (int i = 0; i < n; ++i) outL[i] = outR[i] = 0.0f;
    return;
  }
  wasEnabled_ = true;

  const Tuner::Status& st = tuner.status();
  if (st.voiced) {
    const int thirdNote = stepScale(st.target, tuner.keyRoot(), tuner.scale(), 2);
    const int fifthNote = stepScale(st.target, tuner.keyRoot(), tuner.scale(), 4);
    const float applied = tuner.effectiveRatio();
    ratioThird_ = std::exp2(static_cast<float>(thirdNote - st.target) / 12.0f) * applied;
    ratioFifth_ = std::exp2(static_cast<float>(fifthNote - st.target) / 12.0f) * applied;
    third_.setPeriod(st.periodSamples);
    fifth_.setPeriod(st.periodSamples);
  }
  const float voicedTarget = st.voiced ? 1.0f : 0.0f;
  const float thirdTarget = params_[kThirdLevel].get();
  const float fifthTarget = params_[kFifthLevel].get();

  for (int i = 0; i < n; ++i) {
    voicedGain_ = voicedCoef_ * voicedGain_ + (1.0f - voicedCoef_) * voicedTarget;
    levelThird_ = levelCoef_ * levelThird_ + (1.0f - levelCoef_) * thirdTarget;
    levelFifth_ = levelCoef_ * levelFifth_ + (1.0f - levelCoef_) * fifthTarget;
    smoothThird_ = ratioCoef_ * smoothThird_ + (1.0f - ratioCoef_) * ratioThird_;
    smoothFifth_ = ratioCoef_ * smoothFifth_ + (1.0f - ratioCoef_) * ratioFifth_;

    const float t = third_.process(dry[i], smoothThird_) * levelThird_ * voicedGain_;
    const float f = fifth_.process(dry[i], smoothFifth_) * levelFifth_ * voicedGain_;
    outL[i] = t * kThirdL + f * kFifthL;
    outR[i] = t * kThirdR + f * kFifthR;
  }
}

}  // namespace cl
