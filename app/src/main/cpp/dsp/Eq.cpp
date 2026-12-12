#include "dsp/Eq.h"

#include <cmath>

namespace cl {

namespace {
struct Spec {
  float min, max, def;
};

constexpr float kDefaultFreq[ParametricEq::kBands] = {100.0f, 300.0f, 1000.0f, 3000.0f, 8000.0f};
constexpr float kDefaultQ[ParametricEq::kBands] = {0.71f, 1.0f, 1.0f, 1.0f, 0.71f};
constexpr Spec kFreqSpec{20.0f, 20000.0f, 1000.0f};
constexpr Spec kGainSpec{-18.0f, 18.0f, 0.0f};
constexpr Spec kQSpec{0.3f, 8.0f, 1.0f};
}  // namespace

ParametricEq::ParametricEq() {
  for (int b = 0; b < kBands; ++b) {
    params_[b * 3 + kFreq].set(kDefaultFreq[b]);
    params_[b * 3 + kGainDb].set(kGainSpec.def);
    params_[b * 3 + kQ].set(kDefaultQ[b]);
  }
  for (float& v : applied_) v = std::nanf("");
}

void ParametricEq::prepare(float sampleRate, int /*maxBlockFrames*/) {
  sampleRate_ = sampleRate;
  reset();
}

void ParametricEq::reset() {
  for (auto& f : filters_) f.reset();
  for (float& v : applied_) v = std::nanf("");
}

bool ParametricEq::setParam(int paramId, float value) {
  if (paramId < 0 || paramId >= kParamCount) return false;
  const Spec& spec = (paramId % 3 == kFreq) ? kFreqSpec : (paramId % 3 == kGainDb ? kGainSpec : kQSpec);
  params_[paramId].set(clampf(value, spec.min, spec.max));
  return true;
}

float ParametricEq::getParam(int paramId) const {
  if (paramId < 0 || paramId >= kParamCount) return 0.0f;
  return params_[paramId].get();
}

void ParametricEq::refreshCoefficients() {
  for (int b = 0; b < kBands; ++b) {
    const float f = params_[b * 3 + kFreq].get();
    const float g = params_[b * 3 + kGainDb].get();
    const float q = params_[b * 3 + kQ].get();
    if (f == applied_[b * 3 + kFreq] && g == applied_[b * 3 + kGainDb] && q == applied_[b * 3 + kQ]) continue;
    applied_[b * 3 + kFreq] = f;
    applied_[b * 3 + kGainDb] = g;
    applied_[b * 3 + kQ] = q;

    active_[b] = std::fabs(g) >= 0.05f;
    if (!active_[b]) continue;
    if (b == 0) {
      filters_[b].setLowShelf(f, q, g, sampleRate_);
    } else if (b == kBands - 1) {
      filters_[b].setHighShelf(f, q, g, sampleRate_);
    } else {
      filters_[b].setPeaking(f, q, g, sampleRate_);
    }
  }
}

void ParametricEq::process(float* samples, int numFrames) {
  refreshCoefficients();
  for (int b = 0; b < kBands; ++b) {
    if (!active_[b]) continue;
    Biquad& f = filters_[b];
    for (int i = 0; i < numFrames; ++i) samples[i] = f.process(samples[i]);
  }
}

}  // namespace cl
