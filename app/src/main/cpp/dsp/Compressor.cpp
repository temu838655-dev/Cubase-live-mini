#include "dsp/Compressor.h"

namespace cl {

namespace {
struct Spec {
  float min, max, def;
};

// Keep in sync with CompressorParams in app/src/main/java/.../audio/EngineModels.kt
constexpr Spec kSpecs[Compressor::kParamCount] = {
    {-60.0f, 0.0f, -18.0f},  // threshold
    {1.0f, 20.0f, 3.0f},     // ratio
    {0.1f, 200.0f, 8.0f},    // attack
    {10.0f, 2000.0f, 120.0f},// release
    {0.0f, 24.0f, 6.0f},     // knee
    {-12.0f, 24.0f, 3.0f},   // make-up
    {0.0f, 1.0f, 1.0f},      // mix
};
}  // namespace

Compressor::Compressor() {
  for (int i = 0; i < kParamCount; ++i) params_[i].set(kSpecs[i].def);
}

void Compressor::prepare(float sampleRate, int /*maxBlockFrames*/) {
  sampleRate_ = sampleRate;
  reset();
}

void Compressor::reset() {
  gainDb_ = 0.0f;
  lastLin_ = dbToLin(params_[kMakeupDb].get());
  grMeter_.store(0.0f, std::memory_order_relaxed);
}

bool Compressor::setParam(int id, float v) {
  if (id < 0 || id >= kParamCount) return false;
  params_[id].set(clampf(v, kSpecs[id].min, kSpecs[id].max));
  return true;
}

float Compressor::getParam(int id) const {
  if (id < 0 || id >= kParamCount) return 0.0f;
  return params_[id].get();
}

void Compressor::setControlRateDivisor(int divisor) {
  divisor_.store(divisor < 1 ? 1 : (divisor > 8 ? 8 : divisor), std::memory_order_relaxed);
}

void Compressor::process(float* x, int n) {
  const float threshold = params_[kThresholdDb].get();
  const float ratio = std::max(1.0f, params_[kRatio].get());
  const float knee = params_[kKneeDb].get();
  const float makeup = params_[kMakeupDb].get();
  const float mix = clampf(params_[kMix].get(), 0.0f, 1.0f);
  const int d = divisor_.load(std::memory_order_relaxed);

  // Coefficients are per sample; a group of d samples advances the smoother d steps at once.
  const float attack = std::pow(msToCoef(params_[kAttackMs].get(), sampleRate_), static_cast<float>(d));
  const float release = std::pow(msToCoef(params_[kReleaseMs].get(), sampleRate_), static_cast<float>(d));
  const float slope = 1.0f / ratio - 1.0f;  // <= 0

  float maxReduction = 0.0f;
  int i = 0;
  while (i < n) {
    const int m = std::min(d, n - i);

    float peak = 0.0f;
    for (int k = 0; k < m; ++k) peak = std::max(peak, std::fabs(x[i + k]));

    const float over = linToDb(peak) - threshold;
    float target;  // desired gain change in dB (<= 0)
    if (2.0f * over < -knee) {
      target = 0.0f;
    } else if (knee > 1e-3f && 2.0f * std::fabs(over) <= knee) {
      const float t = over + knee * 0.5f;
      target = slope * t * t / (2.0f * knee);
    } else {
      target = slope * over;
    }

    const float c = target < gainDb_ ? attack : release;
    gainDb_ = c * gainDb_ + (1.0f - c) * target;
    if (gainDb_ > -1e-4f) gainDb_ = 0.0f;
    maxReduction = std::max(maxReduction, -gainDb_);

    const float endLin = dbToLin(gainDb_ + makeup);
    const float step = (endLin - lastLin_) / static_cast<float>(m);
    float g = lastLin_;
    for (int k = 0; k < m; ++k) {
      g += step;
      x[i + k] *= (1.0f - mix) + mix * g;
    }
    lastLin_ = endLin;
    i += m;
  }

  grMeter_.store(maxReduction, std::memory_order_relaxed);
}

}  // namespace cl
