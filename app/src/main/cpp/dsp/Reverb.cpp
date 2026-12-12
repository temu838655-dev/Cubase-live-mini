#include "dsp/Reverb.h"

#include <cmath>

namespace cl {

namespace {
constexpr int kCombTuning[8] = {1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617};
constexpr int kAllpassTuning[4] = {556, 441, 341, 225};
constexpr int kStereoSpread = 23;
constexpr float kInputScale = 0.0306f;
constexpr float kWetScale = 2.0f;
constexpr float kAllpassFeedback = 0.5f;
}  // namespace

Reverb::Reverb() {
  params_[kEnabled].set(0.0f);
  params_[kSize].set(0.5f);
  params_[kDamp].set(0.4f);
  params_[kMix].set(0.25f);
}

void Reverb::prepare(float sampleRate) {
  const float scale = sampleRate / 44100.0f;
  for (int i = 0; i < kCombs; ++i) {
    combL_[i].buf.assign(static_cast<size_t>(std::lround(kCombTuning[i] * scale)), 0.0f);
    combR_[i].buf.assign(static_cast<size_t>(std::lround((kCombTuning[i] + kStereoSpread) * scale)), 0.0f);
  }
  for (int i = 0; i < kAllpasses; ++i) {
    apL_[i].buf.assign(static_cast<size_t>(std::lround(kAllpassTuning[i] * scale)), 0.0f);
    apR_[i].buf.assign(static_cast<size_t>(std::lround((kAllpassTuning[i] + kStereoSpread) * scale)), 0.0f);
  }
  reset();
}

void Reverb::reset() {
  for (auto* set : {combL_, combR_}) {
    for (int i = 0; i < kCombs; ++i) {
      std::fill(set[i].buf.begin(), set[i].buf.end(), 0.0f);
      set[i].idx = 0;
      set[i].store = 0.0f;
    }
  }
  for (auto* set : {apL_, apR_}) {
    for (int i = 0; i < kAllpasses; ++i) {
      std::fill(set[i].buf.begin(), set[i].buf.end(), 0.0f);
      set[i].idx = 0;
    }
  }
  mixSmooth_ = params_[kMix].get();
  wasEnabled_ = false;
}

bool Reverb::setParam(int id, float v) {
  switch (id) {
    case kEnabled: params_[id].set(v >= 0.5f ? 1.0f : 0.0f); return true;
    case kSize:
    case kDamp:
    case kMix: params_[id].set(clampf(v, 0.0f, 1.0f)); return true;
    default: return false;
  }
}

float Reverb::getParam(int id) const {
  if (id < 0 || id >= kParamCount) return 0.0f;
  return params_[id].get();
}

void Reverb::process(const float* in, float* outL, float* outR, int n) {
  if (!enabled()) {
    if (wasEnabled_) reset();
    for (int i = 0; i < n; ++i) outL[i] = outR[i] = 0.0f;
    return;
  }
  wasEnabled_ = true;

  const float feedback = 0.70f + 0.28f * params_[kSize].get();
  const float damp = params_[kDamp].get() * 0.4f;
  const float mixTarget = params_[kMix].get();
  // Longer rooms would be louder; scaling the input by sqrt(1 - fb^2) keeps the level steady.
  const float inputGain = kInputScale * std::sqrt(1.0f - feedback * feedback);
  const float mixStep = (mixTarget - mixSmooth_) / static_cast<float>(n > 0 ? n : 1);

  for (int i = 0; i < n; ++i) {
    const float x = in[i] * inputGain;
    float l = 0.0f;
    float r = 0.0f;
    for (int c = 0; c < kCombs; ++c) {
      Comb& a = combL_[c];
      const float oa = a.buf[a.idx];
      a.store = oa * (1.0f - damp) + a.store * damp;
      a.buf[a.idx] = x + a.store * feedback;
      if (++a.idx >= a.buf.size()) a.idx = 0;
      l += oa;

      Comb& b = combR_[c];
      const float ob = b.buf[b.idx];
      b.store = ob * (1.0f - damp) + b.store * damp;
      b.buf[b.idx] = x + b.store * feedback;
      if (++b.idx >= b.buf.size()) b.idx = 0;
      r += ob;
    }
    for (int k = 0; k < kAllpasses; ++k) {
      Allpass& a = apL_[k];
      const float ba = a.buf[a.idx];
      a.buf[a.idx] = l + ba * kAllpassFeedback;
      l = ba - l;
      if (++a.idx >= a.buf.size()) a.idx = 0;

      Allpass& b = apR_[k];
      const float bb = b.buf[b.idx];
      b.buf[b.idx] = r + bb * kAllpassFeedback;
      r = bb - r;
      if (++b.idx >= b.buf.size()) b.idx = 0;
    }
    mixSmooth_ += mixStep;
    outL[i] = l * kWetScale * mixSmooth_;
    outR[i] = r * kWetScale * mixSmooth_;
  }
  mixSmooth_ = mixTarget;
}

}  // namespace cl
