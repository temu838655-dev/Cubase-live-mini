#pragma once

#include <cmath>
#include <vector>

#include "dsp/Common.h"

namespace cl {

/**
 * Period-synchronous pitch shifter for a monophonic voice.
 *
 * One read head moves through a delay line at `ratio` times real time. When it runs out of its
 * window it jumps by exactly one pitch period (repeating or skipping one cycle) with a short
 * crossfade, so for a periodic voice the jump is inaudible and no comb filtering appears at
 * ratio ~ 1. Needs the current period (samples) from a pitch detector.
 */
class PitchShifter {
 public:
  void prepare(float sampleRate) {
    sampleRate_ = sampleRate;
    int size = 1;
    while (size < static_cast<int>(0.06f * sampleRate) + 256) size <<= 1;
    buf_.assign(static_cast<size_t>(size), 0.0f);
    mask_ = static_cast<size_t>(size - 1);
    minDelay_ = std::max(48.0f, 0.002f * sampleRate);
    maxPeriod_ = sampleRate / 60.0f;
    reset();
  }

  void reset() {
    std::fill(buf_.begin(), buf_.end(), 0.0f);
    write_ = 0;
    period_ = sampleRate_ / 200.0f;
    delay_ = minDelay_ + 0.5f * period_;
    oldDelay_ = delay_;
    fadeLeft_ = 0;
  }

  /** Samples per cycle of the input voice. Ignored when out of range. */
  void setPeriod(float samples) {
    if (samples >= 16.0f && samples <= maxPeriod_) period_ = samples;
  }

  /** Average added delay in samples. */
  float nominalLatency() const { return minDelay_ + 0.5f * period_; }

  float process(float x, float ratio) {
    buf_[write_ & mask_] = x;
    ++write_;

    const float step = 1.0f - ratio;
    delay_ += step;
    if (fadeLeft_ > 0) oldDelay_ += step;

    if (fadeLeft_ == 0) {
      const float hi = minDelay_ + period_;
      if (delay_ < minDelay_) {
        const float k = std::ceil((minDelay_ - delay_) / period_);
        startJump(delay_ + k * period_);
      } else if (delay_ > hi) {
        const float k = std::ceil((delay_ - hi) / period_);
        startJump(delay_ - k * period_);
      }
    }

    float y = read(delay_);
    if (fadeLeft_ > 0) {
      const float a = static_cast<float>(fadeLeft_) / static_cast<float>(fadeLen_);
      y = y * (1.0f - a) + read(oldDelay_) * a;
      --fadeLeft_;
    }
    return y;
  }

 private:
  void startJump(float newDelay) {
    oldDelay_ = delay_;
    delay_ = newDelay;
    fadeLen_ = std::max(16, std::min(64, static_cast<int>(period_)));
    fadeLeft_ = fadeLen_;
  }

  float read(float delay) const {
    const float whole = std::floor(delay);
    const float t = 1.0f - (delay - whole);
    const long long base = write_ - 2 - static_cast<long long>(whole);
    const long long m = static_cast<long long>(mask_);
    const float y0 = buf_[static_cast<size_t>((base - 1) & m)];
    const float y1 = buf_[static_cast<size_t>(base & m)];
    const float y2 = buf_[static_cast<size_t>((base + 1) & m)];
    const float y3 = buf_[static_cast<size_t>((base + 2) & m)];
    const float c1 = 0.5f * (y2 - y0);
    const float c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3;
    const float c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);
    return ((c3 * t + c2) * t + c1) * t + y1;
  }

  float sampleRate_ = 48000.0f;
  std::vector<float> buf_;
  size_t mask_ = 0;
  long long write_ = 0;
  float minDelay_ = 96.0f;
  float maxPeriod_ = 800.0f;
  float period_ = 240.0f;
  float delay_ = 216.0f;
  float oldDelay_ = 216.0f;
  int fadeLeft_ = 0;
  int fadeLen_ = 64;
};

}  // namespace cl
