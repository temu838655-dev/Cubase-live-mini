#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>

#if defined(__SSE__)
#include <xmmintrin.h>
#endif

namespace cl {

constexpr float kPi = 3.14159265358979323846f;

/** Largest block the DSP code ever sees in one call. Larger callbacks are split. */
constexpr int kMaxBlockFrames = 512;

inline float clampf(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }

/** dB -> linear amplitude. exp form is cheaper than pow(10, x). */
inline float dbToLin(float db) { return std::exp(db * 0.115129254649702f); }

/** Linear amplitude -> dB, floored at -120 dB so silence never produces -inf. */
inline float linToDb(float lin) { return 20.0f * std::log10(lin < 1e-6f ? 1e-6f : lin); }

/**
 * One-pole smoothing coefficient for a time constant in milliseconds.
 * Use as: y = c * y + (1 - c) * x.  ms <= 0 returns 0 (instant).
 */
inline float msToCoef(float ms, float sampleRate) {
  if (ms <= 0.0f || sampleRate <= 0.0f) return 0.0f;
  return std::exp(-1.0f / (0.001f * ms * sampleRate));
}

/** float parameter written by the UI thread, read by the audio thread. */
class AtomicParam {
 public:
  explicit AtomicParam(float v = 0.0f) : v_(v) {}
  void set(float v) { v_.store(v, std::memory_order_relaxed); }
  float get() const { return v_.load(std::memory_order_relaxed); }

 private:
  std::atomic<float> v_;
};

/** Per-sample smoothed value, used for gains to avoid zipper noise. Audio thread only. */
struct SmoothedValue {
  float current = 0.0f;
  float target = 0.0f;

  void snap(float v) { current = target = v; }
  void setTarget(float t) { target = t; }
  float next(float coef) {
    current = coef * current + (1.0f - coef) * target;
    return current;
  }
};

/** Enables flush-to-zero for denormals on the current thread while in scope. */
class ScopedFlushDenormals {
 public:
  ScopedFlushDenormals() {
#if defined(__aarch64__)
    uint64_t fpcr = 0;
    asm volatile("mrs %0, fpcr" : "=r"(fpcr));
    saved_ = fpcr;
    asm volatile("msr fpcr, %0" : : "r"(fpcr | (1ULL << 24)));
#elif defined(__SSE__)
    saved_ = _mm_getcsr();
    _mm_setcsr(saved_ | 0x8040u);  // FTZ + DAZ
#endif
  }
  ~ScopedFlushDenormals() {
#if defined(__aarch64__)
    asm volatile("msr fpcr, %0" : : "r"(saved_));
#elif defined(__SSE__)
    _mm_setcsr(static_cast<unsigned int>(saved_));
#endif
  }
  ScopedFlushDenormals(const ScopedFlushDenormals&) = delete;
  ScopedFlushDenormals& operator=(const ScopedFlushDenormals&) = delete;

 private:
  [[maybe_unused]] uint64_t saved_ = 0;
};

}  // namespace cl
