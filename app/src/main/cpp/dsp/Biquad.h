#pragma once

#include <cmath>

#include "dsp/Common.h"

namespace cl {

/** RBJ-cookbook biquad, transposed direct form II. Audio thread only once configured. */
class Biquad {
 public:
  void reset() { z1_ = z2_ = 0.0f; }

  void setLowpass(float fc, float q, float sampleRate) {
    float cw, alpha;
    prep(fc, q, sampleRate, &cw, &alpha);
    set((1.0f - cw) * 0.5f, 1.0f - cw, (1.0f - cw) * 0.5f, 1.0f + alpha, -2.0f * cw, 1.0f - alpha);
  }

  void setHighpass(float fc, float q, float sampleRate) {
    float cw, alpha;
    prep(fc, q, sampleRate, &cw, &alpha);
    set((1.0f + cw) * 0.5f, -(1.0f + cw), (1.0f + cw) * 0.5f, 1.0f + alpha, -2.0f * cw, 1.0f - alpha);
  }

  /** Constant 0 dB peak gain band-pass. */
  void setBandpass(float fc, float q, float sampleRate) {
    float cw, alpha;
    prep(fc, q, sampleRate, &cw, &alpha);
    set(alpha, 0.0f, -alpha, 1.0f + alpha, -2.0f * cw, 1.0f - alpha);
  }

  /** Parametric bell. gainDb > 0 boosts, < 0 cuts. */
  void setPeaking(float fc, float q, float gainDb, float sampleRate) {
    float cw, alpha;
    prep(fc, q, sampleRate, &cw, &alpha);
    const float a = std::pow(10.0f, gainDb / 40.0f);
    set(1.0f + alpha * a, -2.0f * cw, 1.0f - alpha * a, 1.0f + alpha / a, -2.0f * cw, 1.0f - alpha / a);
  }

  void setLowShelf(float fc, float q, float gainDb, float sampleRate) {
    float cw, alpha;
    prep(fc, q, sampleRate, &cw, &alpha);
    const float a = std::pow(10.0f, gainDb / 40.0f);
    const float beta = 2.0f * std::sqrt(a) * alpha;
    set(a * ((a + 1.0f) - (a - 1.0f) * cw + beta), 2.0f * a * ((a - 1.0f) - (a + 1.0f) * cw),
        a * ((a + 1.0f) - (a - 1.0f) * cw - beta), (a + 1.0f) + (a - 1.0f) * cw + beta,
        -2.0f * ((a - 1.0f) + (a + 1.0f) * cw), (a + 1.0f) + (a - 1.0f) * cw - beta);
  }

  void setHighShelf(float fc, float q, float gainDb, float sampleRate) {
    float cw, alpha;
    prep(fc, q, sampleRate, &cw, &alpha);
    const float a = std::pow(10.0f, gainDb / 40.0f);
    const float beta = 2.0f * std::sqrt(a) * alpha;
    set(a * ((a + 1.0f) + (a - 1.0f) * cw + beta), -2.0f * a * ((a - 1.0f) + (a + 1.0f) * cw),
        a * ((a + 1.0f) + (a - 1.0f) * cw - beta), (a + 1.0f) - (a - 1.0f) * cw + beta,
        2.0f * ((a - 1.0f) - (a + 1.0f) * cw), (a + 1.0f) - (a - 1.0f) * cw - beta);
  }

  float process(float x) {
    const float y = b0_ * x + z1_;
    z1_ = b1_ * x - a1_ * y + z2_;
    z2_ = b2_ * x - a2_ * y;
    return y;
  }

 private:
  static void prep(float fc, float q, float sr, float* cw, float* alpha) {
    const float f = clampf(fc, 10.0f, sr * 0.49f);
    const float w = 2.0f * kPi * f / sr;
    *cw = std::cos(w);
    *alpha = std::sin(w) / (2.0f * (q < 0.05f ? 0.05f : q));
  }

  void set(float b0, float b1, float b2, float a0, float a1, float a2) {
    const float inv = 1.0f / a0;
    b0_ = b0 * inv;
    b1_ = b1 * inv;
    b2_ = b2 * inv;
    a1_ = a1 * inv;
    a2_ = a2 * inv;
  }

  float b0_ = 1.0f, b1_ = 0.0f, b2_ = 0.0f, a1_ = 0.0f, a2_ = 0.0f;
  float z1_ = 0.0f, z2_ = 0.0f;
};

}  // namespace cl
