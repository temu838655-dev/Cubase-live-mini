#include "dsp/NoiseGate.h"

namespace cl {

namespace {
struct Spec {
  float min, max, def;
};

// Keep in sync with GateParams in app/src/main/java/.../audio/EngineModels.kt
constexpr Spec kSpecs[NoiseGate::kParamCount] = {
    {-90.0f, 0.0f, -50.0f},   // threshold
    {-90.0f, 0.0f, -60.0f},   // range
    {0.1f, 50.0f, 3.0f},      // attack
    {0.0f, 500.0f, 80.0f},    // hold
    {5.0f, 1000.0f, 150.0f},  // release
    {0.0f, 20.0f, 4.0f},      // hysteresis
};
}  // namespace

NoiseGate::NoiseGate() {
  for (int i = 0; i < kParamCount; ++i) params_[i].set(kSpecs[i].def);
}

void NoiseGate::prepare(float sampleRate, int /*maxBlockFrames*/) {
  sampleRate_ = sampleRate;
  envDecay_ = msToCoef(8.0f, sampleRate);
  reset();
}

void NoiseGate::reset() {
  // Start closed: room noise must not leak through while the gate waits for the first phrase.
  env_ = 0.0f;
  gain_ = dbToLin(params_[kRangeDb].get());
  holdCount_ = 0;
  open_ = false;
  openMeter_.store(gain_, std::memory_order_relaxed);
}

bool NoiseGate::setParam(int id, float v) {
  if (id < 0 || id >= kParamCount) return false;
  params_[id].set(clampf(v, kSpecs[id].min, kSpecs[id].max));
  return true;
}

float NoiseGate::getParam(int id) const {
  if (id < 0 || id >= kParamCount) return 0.0f;
  return params_[id].get();
}

void NoiseGate::process(float* x, int n) {
  const float thresholdDb = params_[kThresholdDb].get();
  const float openThr = dbToLin(thresholdDb);
  const float closeThr = dbToLin(thresholdDb - params_[kHysteresisDb].get());
  const float floorGain = dbToLin(params_[kRangeDb].get());
  const float attack = msToCoef(params_[kAttackMs].get(), sampleRate_);
  const float release = msToCoef(params_[kReleaseMs].get(), sampleRate_);
  const int holdSamples = static_cast<int>(params_[kHoldMs].get() * 0.001f * sampleRate_);

  for (int i = 0; i < n; ++i) {
    const float a = std::fabs(x[i]);
    env_ = a > env_ ? a : env_ * envDecay_;
    if (env_ < 1e-12f) env_ = 0.0f;

    if (!open_) {
      if (env_ > openThr) {
        open_ = true;
        holdCount_ = holdSamples;
      }
    } else if (env_ > closeThr) {
      holdCount_ = holdSamples;
    } else if (holdCount_ > 0) {
      --holdCount_;
    } else {
      open_ = false;
    }

    const float target = open_ ? 1.0f : floorGain;
    const float c = target > gain_ ? attack : release;
    gain_ = c * gain_ + (1.0f - c) * target;
    x[i] *= gain_;
  }

  openMeter_.store(gain_, std::memory_order_relaxed);
}

}  // namespace cl
