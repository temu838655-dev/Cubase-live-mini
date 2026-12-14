#pragma once

#include <atomic>

#include "dsp/Common.h"

namespace cl {

/**
 * Automatic input level for the microphone. Phone mics deliver a quiet voice (peaks around
 * -40 dBFS when singing at normal distance), which a noise gate and a compressor then treat as
 * barely there. This stage rides the gain so the sung peaks sit near the target level:
 *
 *  - gain falls quickly when the voice is loud and rises slowly when it is quiet;
 *  - it only rises while something clearly above the noise floor is being sung, so room noise is
 *    not pumped up between phrases;
 *  - in a long pause the gain is held for a while, then relaxes to a modest resting value so the
 *    noise floor stays below the gate.
 *
 * Audio thread only, except gainDb() which may be read from any thread.
 */
class InputAgc {
 public:
  static constexpr float kStartGain = 3.0f;      // ~ +9.5 dB, so the first words are not lost
  static constexpr float kRestGain = 2.0f;       // ~ +6 dB after a long pause
  static constexpr float kMinGain = 0.1f;        // -20 dB for very hot mics
  static constexpr float kVoiceMin = 0.0016f;    // ~ -56 dBFS: below this nothing counts as voice
  static constexpr float kVoiceOverFloor = 3.0f;  // voice must be ~10 dB above the tracked floor
  static constexpr float kFloorCeiling = 0.0015f;  // the noise-floor estimate never exceeds ~ -56 dBFS
  static constexpr float kGuardLevel = 0.7f;

  void prepare(float sampleRate) {
    attackCoef_ = msToCoef(2.0f, sampleRate);
    releaseCoef_ = msToCoef(250.0f, sampleRate);
    floorRise_ = 1.0f + 7.2e-7f * (48000.0f / sampleRate);
    gainDownCoef_ = msToCoef(25.0f, sampleRate);
    gainUpCoef_ = msToCoef(350.0f, sampleRate);
    relaxCoef_ = msToCoef(4000.0f, sampleRate);
    offCoef_ = msToCoef(30.0f, sampleRate);
    holdFrames_ = static_cast<int>(6.0f * sampleRate);
    reset();
  }

  void reset() {
    env_ = 0.0f;
    floor_ = 1e-4f;
    holdLeft_ = 0;
    gain_ = enabled_ ? kStartGain : 1.0f;
    gainDb_.store(linToDb(gain_), std::memory_order_relaxed);
  }

  void configure(bool enabled, float maxGainDb, float targetDb) {
    enabled_ = enabled;
    maxGain_ = dbToLin(clampf(maxGainDb, 0.0f, 36.0f));
    target_ = dbToLin(clampf(targetDb, -30.0f, -3.0f));
  }

  void process(float* x, int n) {
    if (!enabled_) {
      for (int i = 0; i < n; ++i) {
        gain_ = offCoef_ * gain_ + (1.0f - offCoef_);
        x[i] *= gain_;
      }
      gainDb_.store(linToDb(gain_), std::memory_order_relaxed);
      return;
    }
    for (int i = 0; i < n; ++i) {
      const float s = x[i];
      const float a = std::fabs(s);
      env_ = a > env_ ? attackCoef_ * env_ + (1.0f - attackCoef_) * a : releaseCoef_ * env_ + (1.0f - releaseCoef_) * a;

      if (env_ < floor_) {
        floor_ = env_;
      } else {
        floor_ *= floorRise_;
      }
      floor_ = clampf(floor_, 1e-6f, kFloorCeiling);

      const bool voiced = env_ > std::max(kVoiceMin, floor_ * kVoiceOverFloor);
      if (voiced) {
        holdLeft_ = holdFrames_;
        const float desired = clampf(target_ / env_, kMinGain, maxGain_);
        const float c = desired < gain_ ? gainDownCoef_ : gainUpCoef_;
        gain_ = c * gain_ + (1.0f - c) * desired;
      } else if (holdLeft_ > 0) {
        --holdLeft_;
      } else if (gain_ > kRestGain) {
        gain_ = relaxCoef_ * gain_ + (1.0f - relaxCoef_) * kRestGain;
      }

      if (gain_ > maxGain_) gain_ = maxGain_;
      if (a * gain_ > kGuardLevel) gain_ = kGuardLevel / a;

      x[i] = s * gain_;
    }
    gainDb_.store(linToDb(gain_), std::memory_order_relaxed);
  }

  /** Current gain in dB (0 dB when off). */
  float gainDb() const { return gainDb_.load(std::memory_order_relaxed); }

 private:
  bool enabled_ = true;
  float maxGain_ = 31.6f;  // +30 dB
  float target_ = 0.251f;  // -12 dBFS

  float attackCoef_ = 0.0f, releaseCoef_ = 0.0f, floorRise_ = 1.0f;
  float gainDownCoef_ = 0.0f, gainUpCoef_ = 0.0f, relaxCoef_ = 0.0f, offCoef_ = 0.0f;
  int holdFrames_ = 0;

  float env_ = 0.0f;
  float floor_ = 1e-4f;
  int holdLeft_ = 0;
  float gain_ = 1.0f;
  std::atomic<float> gainDb_{0.0f};
};

}  // namespace cl
