#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

#include "dsp/Biquad.h"
#include "dsp/Common.h"

namespace cl {
namespace synth {

/** Deterministic noise so the built-in sounds are identical on every run. */
class Rng {
 public:
  explicit Rng(uint32_t seed) : s_(seed ? seed : 1u) {}
  float bipolar() {
    s_ ^= s_ << 13;
    s_ ^= s_ >> 17;
    s_ ^= s_ << 5;
    return static_cast<float>(s_) * (2.0f / 4294967296.0f) - 1.0f;
  }
  float unipolar() { return 0.5f * (bipolar() + 1.0f); }
  float range(float lo, float hi) { return lo + (hi - lo) * unipolar(); }

 private:
  uint32_t s_;
};

inline void normalize(std::vector<float>& v, float peakTarget) {
  float peak = 0.0f;
  for (float s : v) peak = std::max(peak, std::fabs(s));
  if (peak < 1e-9f) return;
  const float g = peakTarget / peak;
  for (float& s : v) s *= g;
}

inline std::vector<float> toStereo(const std::vector<float>& mono) {
  std::vector<float> st(mono.size() * 2);
  for (size_t i = 0; i < mono.size(); ++i) st[2 * i] = st[2 * i + 1] = mono[i];
  return st;
}

/**
 * Scales interleaved audio to a target RMS (measured over the audible part only, so long silent
 * tails do not make a sound too loud), but never above peakCeil.
 */
inline void setLevel(std::vector<float>& v, float targetRms, float peakCeil) {
  float peak = 0.0f;
  for (float s : v) peak = std::max(peak, std::fabs(s));
  if (peak < 1e-9f) return;
  const float gate = peak * 0.02f;
  double sum = 0.0;
  size_t count = 0;
  for (float s : v) {
    if (std::fabs(s) >= gate) {
      sum += static_cast<double>(s) * static_cast<double>(s);
      ++count;
    }
  }
  const float rms = count > 0 ? static_cast<float>(std::sqrt(sum / static_cast<double>(count))) : peak;
  float g = targetRms / std::max(rms, 1e-9f);
  g = std::min(g, peakCeil / peak);
  for (float& s : v) s *= g;
}

/** Fades the last `frames` frames of interleaved stereo audio to zero so a sound never ends on a click. */
inline void fadeTail(std::vector<float>& stereo, int frames) {
  const int total = static_cast<int>(stereo.size() / 2);
  const int n = std::min(frames, total);
  for (int i = 0; i < n; ++i) {
    const float g = static_cast<float>(i) / static_cast<float>(n);
    const size_t idx = static_cast<size_t>(total - 1 - i) * 2;
    stereo[idx] *= g;
    stereo[idx + 1] *= g;
  }
}

inline float smoothstep(float x) {
  const float t = clampf(x, 0.0f, 1.0f);
  return t * t * (3.0f - 2.0f * t);
}

inline float lerp(float a, float b, float t) { return a + (b - a) * t; }

/** Constant-power pan gains for pan in -1..1. */
inline void panGains(float pan, float* left, float* right) {
  const float a = (clampf(pan, -1.0f, 1.0f) + 1.0f) * 0.25f * kPi;
  *left = std::cos(a);
  *right = std::sin(a);
}

/** Interleaved stereo accumulator with bounds-checked adds. */
class StereoBus {
 public:
  explicit StereoBus(int frames) : frames_(std::max(frames, 1)), data_(static_cast<size_t>(frames_) * 2, 0.0f) {}
  int frames() const { return frames_; }
  void add(int frame, float s, float gl, float gr) {
    if (frame < 0 || frame >= frames_) return;
    data_[static_cast<size_t>(frame) * 2] += s * gl;
    data_[static_cast<size_t>(frame) * 2 + 1] += s * gr;
  }
  void addMono(int frame, float s) { add(frame, s, 1.0f, 1.0f); }
  std::vector<float>& data() { return data_; }

 private:
  int frames_;
  std::vector<float> data_;
};

/** Band-limited sawtooth (PolyBLEP). */
class Saw {
 public:
  explicit Saw(float phase = 0.0f) : phase_(phase) {}
  float next(float freq, float sampleRate) {
    const float dt = clampf(freq / sampleRate, 1e-5f, 0.45f);
    phase_ += dt;
    if (phase_ >= 1.0f) phase_ -= 1.0f;
    return 2.0f * phase_ - 1.0f - blep(phase_, dt);
  }

 private:
  static float blep(float t, float dt) {
    if (t < dt) {
      const float x = t / dt;
      return x + x - x * x - 1.0f;
    }
    if (t > 1.0f - dt) {
      const float x = (t - 1.0f) / dt;
      return x * x + x + x + 1.0f;
    }
    return 0.0f;
  }
  float phase_;
};

/** Vowel formants (F1..F3, Hz) for an adult voice. */
struct Vowel {
  float f[3];
};
constexpr Vowel kVowelA{{800.0f, 1250.0f, 2800.0f}};
constexpr Vowel kVowelO{{540.0f, 960.0f, 2600.0f}};
constexpr Vowel kVowelU{{320.0f, 800.0f, 2250.0f}};
constexpr Vowel kVowelAw{{600.0f, 1000.0f, 2500.0f}};

/** Formant scale for a voice: higher pitched voices have shorter vocal tracts. */
inline float formantScale(float f0) { return clampf(1.0f + (f0 - 190.0f) / 190.0f * 0.12f, 0.9f, 1.25f); }

/**
 * Source-filter voice: PolyBLEP glottal saw with spectral tilt plus aspiration noise, shaped by
 * three parallel formant resonators. Cheap enough to run a dozen of them for a crowd.
 */
class VowelVoice {
 public:
  VowelVoice(float sampleRate, uint32_t seed, float saw0 = 0.0f)
      : sr_(sampleRate), rng_(seed), osc_(saw0), tilt_(1.0f - std::exp(-2.0f * kPi * 1300.0f / sampleRate)) {}

  void setVowel(const Vowel& v, float scale) {
    static const float kBandwidth[3] = {90.0f, 115.0f, 170.0f};
    for (int i = 0; i < 3; ++i) {
      const float fc = std::min(v.f[i] * scale, sr_ * 0.45f);
      bp_[i].setBandpass(fc, fc / kBandwidth[i], sr_);
    }
  }

  float process(float f0, float voiced, float breath) {
    const float saw = osc_.next(f0, sr_);
    glottal_ += tilt_ * (saw - glottal_);
    const float src = glottal_ * voiced + rng_.bipolar() * breath;
    return bp_[0].process(src) + 0.7f * bp_[1].process(src) + 0.4f * bp_[2].process(src);
  }

 private:
  float sr_;
  Rng rng_;
  Saw osc_;
  float tilt_;
  float glottal_ = 0.0f;
  Biquad bp_[3];
};

}  // namespace synth
}  // namespace cl
