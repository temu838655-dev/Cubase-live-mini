#pragma once

#include <vector>

#include "dsp/Biquad.h"

namespace cl {

/**
 * Monophonic pitch tracker (YIN, de Cheveigne & Kawahara 2002) running on a decimated copy of the
 * input (~11-12 kHz), so a 10 ms analysis hop costs a few tens of microseconds.
 */
class PitchDetector {
 public:
  struct Result {
    bool voiced = false;
    float f0Hz = 0.0f;
    float clarity = 0.0f;  // 1 - normalised difference at the chosen lag, 0..1
    float rms = 0.0f;
  };

  static constexpr float kMinHz = 70.0f;
  static constexpr float kMaxHz = 1000.0f;

  /** Allocates. Call with the audio stopped. */
  void prepare(float sampleRate);
  void reset();
  void setHopMs(float ms);
  float hopMs() const { return hopMs_; }

  /** Feeds input samples. Returns true when a new estimate was produced. */
  bool push(const float* x, int n);

  const Result& result() const { return result_; }

 private:
  static constexpr int kRing = 2048;
  static constexpr int kIntegration = 384;
  static constexpr int kMaxTau = 320;

  void analyze();

  float sampleRate_ = 48000.0f;
  float dsRate_ = 12000.0f;
  int decim_ = 4;
  int phase_ = 0;
  int tauMin_ = 12;
  int tauMax_ = 171;
  float hopMs_ = 10.0f;
  int hopDs_ = 120;
  int sinceAnalysis_ = 0;
  long long written_ = 0;

  Biquad lp1_, lp2_;
  std::vector<float> ring_;
  std::vector<float> win_;
  float cmnd_[kMaxTau + 2] = {};
  Result result_;
};

}  // namespace cl
