#pragma once

#include <atomic>
#include <vector>

#include "dsp/Common.h"
#include "dsp/DspProcessor.h"
#include "dsp/KeyEstimator.h"
#include "dsp/PitchDetector.h"
#include "dsp/PitchShifter.h"
#include "dsp/Scale.h"

namespace cl {

/**
 * Last insert of the vocal rack. It always tracks the sung pitch and the key (so the UI can show
 * them), and when `kCorrect` is on it also pulls the voice to the nearest note of the chosen scale
 * (Auto-Tune). Correction only acts while a note is being held: a gliding voice (speech, a scoop
 * between two notes) is left alone, so talking never turns into stair-stepped pitch. The note grid
 * can be offset by `kTuningCents` so the voice follows a backing track that is not tuned to 440 Hz.
 * The dry input of each block stays available for the harmony generator.
 */
class Tuner : public DspProcessor {
 public:
  enum Param : int {
    kKeyRoot = 0,   // 0..11, C = 0
    kScale,         // ScaleType
    kRetuneMs,      // 0 = instant (hard tune) .. 400 = natural
    kAmount,        // 0..1 correction depth
    kCorrect,       // 0 / 1
    kLowEnd,        // 0 / 1, halves the analysis rate
    kResetKey,      // any write clears the key memory
    kTuningCents,   // -50..50, offset of the note grid from A = 440 Hz
    kParamCount
  };

  /** Audio-thread view of the last analysis; refreshed once per pitch hop. */
  struct Status {
    bool voiced = false;
    float midi = 0.0f;         // detected pitch, fractional MIDI
    float f0Hz = 0.0f;
    float periodSamples = 0.0f;
    int target = 0;            // nearest note of the scale
    float clarity = 0.0f;
  };

  Tuner();

  void prepare(float sampleRate, int maxBlockFrames) override;
  void reset() override;
  void process(float* samples, int numFrames) override;
  bool setParam(int paramId, float value) override;
  float getParam(int paramId) const override;
  int latencySamples() const override;

  // Audio thread
  const float* dryInput() const { return dry_.data(); }
  const Status& status() const { return status_; }
  /** True while a steady note is held, i.e. while the correction is allowed to act. */
  bool holdingNote() const { return holding_; }
  /** Pitch ratio currently applied to the voice (1 when correction is off). */
  float effectiveRatio() const { return 1.0f + wet_ * (ratio_ - 1.0f); }
  int keyRoot() const { return root_; }
  int scale() const { return scale_; }

  // Any thread
  float detectedMidi() const { return detMidi_.load(std::memory_order_relaxed); }  // < 0 when unvoiced
  float targetMidi() const { return targetMidi_.load(std::memory_order_relaxed); }  // < 0 when unvoiced
  float clarity() const { return clarity_.load(std::memory_order_relaxed); }
  KeyEstimator::Result voiceKey() const;

 private:
  void onPitch();
  void publishKey();
  bool noteIsHeld(float midi);

  float sampleRate_ = 48000.0f;
  AtomicParam params_[kParamCount];
  std::atomic<int> resetSeq_{0};
  int resetSeen_ = 0;

  PitchDetector detector_;
  PitchShifter shifter_;
  KeyEstimator key_;
  std::vector<float> dry_;
  Status status_;

  int root_ = 0;
  int scale_ = kScaleMajor;
  float ratio_ = 1.0f;
  float ratioTarget_ = 1.0f;
  float ratioCoef_ = 0.99f;
  float wet_ = 0.0f;
  float wetCoef_ = 0.99f;
  float shiftSemis_ = 0.0f;
  bool haveTarget_ = false;
  int target_ = 0;
  int unvoicedHops_ = 100;
  float recent_[3] = {0, 0, 0};
  int recentCount_ = 0;
  static constexpr int kMaxWindow = 16;
  float window_[kMaxWindow] = {};
  int windowPos_ = 0;
  int windowCount_ = 0;
  int windowSize_ = 8;
  int steadyHops_ = 0;
  int unsteadyHops_ = 0;
  bool holding_ = false;
  int keyHops_ = 0;
  float keyDecay_ = 1.0f;

  std::atomic<float> detMidi_{-1.0f};
  std::atomic<float> targetMidi_{-1.0f};
  std::atomic<float> clarity_{0.0f};
  std::atomic<bool> keyValid_{false};
  std::atomic<int> keyRoot_{0};
  std::atomic<bool> keyMinor_{false};
  std::atomic<float> keyScore_{0.0f};
  std::atomic<float> keyMass_{0.0f};
};

}  // namespace cl
