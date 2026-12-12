#include "dsp/PitchDetector.h"

#include <cmath>

namespace cl {

namespace {
constexpr float kThreshold = 0.20f;
constexpr float kSilenceRms = 0.002f;
}  // namespace

void PitchDetector::prepare(float sampleRate) {
  sampleRate_ = sampleRate;
  decim_ = std::max(1, static_cast<int>(sampleRate / 11000.0f));
  dsRate_ = sampleRate / static_cast<float>(decim_);
  tauMin_ = std::max(2, static_cast<int>(dsRate_ / kMaxHz));
  tauMax_ = std::min(kMaxTau, static_cast<int>(std::ceil(dsRate_ / kMinHz)));
  ring_.assign(kRing, 0.0f);
  win_.assign(static_cast<size_t>(kIntegration + kMaxTau + 4), 0.0f);
  const float fc = std::min(3000.0f, 0.4f * dsRate_);
  lp1_.setLowpass(fc, 0.7071f, sampleRate);
  lp2_.setLowpass(fc, 0.7071f, sampleRate);
  setHopMs(hopMs_);
  reset();
}

void PitchDetector::setHopMs(float ms) {
  hopMs_ = clampf(ms, 5.0f, 40.0f);
  hopDs_ = std::max(16, static_cast<int>(hopMs_ * 0.001f * dsRate_));
}

void PitchDetector::reset() {
  lp1_.reset();
  lp2_.reset();
  std::fill(ring_.begin(), ring_.end(), 0.0f);
  phase_ = 0;
  sinceAnalysis_ = 0;
  written_ = 0;
  result_ = Result();
}

bool PitchDetector::push(const float* x, int n) {
  for (int i = 0; i < n; ++i) {
    const float y = lp2_.process(lp1_.process(x[i]));
    if (++phase_ >= decim_) {
      phase_ = 0;
      ring_[static_cast<size_t>(written_ & (kRing - 1))] = y;
      ++written_;
      ++sinceAnalysis_;
    }
  }
  const int needed = kIntegration + tauMax_ + 2;
  if (sinceAnalysis_ >= hopDs_ && written_ >= needed) {
    sinceAnalysis_ -= hopDs_;
    if (sinceAnalysis_ >= hopDs_) sinceAnalysis_ = 0;
    analyze();
    return true;
  }
  return false;
}

void PitchDetector::analyze() {
  const int m = kIntegration + tauMax_ + 2;
  float mean = 0.0f;
  for (int i = 0; i < m; ++i) {
    const float v = ring_[static_cast<size_t>((written_ - m + i) & (kRing - 1))];
    win_[static_cast<size_t>(i)] = v;
    mean += v;
  }
  mean /= static_cast<float>(m);
  float energy = 0.0f;
  for (int i = 0; i < m; ++i) {
    win_[static_cast<size_t>(i)] -= mean;
    if (i >= m - kIntegration) energy += win_[static_cast<size_t>(i)] * win_[static_cast<size_t>(i)];
  }
  const float rms = std::sqrt(energy / static_cast<float>(kIntegration));

  Result r;
  r.rms = rms;
  if (rms < kSilenceRms) {
    result_ = r;
    return;
  }

  const float* w = win_.data();
  float running = 0.0f;
  cmnd_[0] = 1.0f;
  for (int tau = 1; tau <= tauMax_; ++tau) {
    float d = 0.0f;
    const float* a = w;
    const float* b = w + tau;
    for (int j = 0; j < kIntegration; ++j) {
      const float diff = a[j] - b[j];
      d += diff * diff;
    }
    running += d;
    cmnd_[tau] = running > 1e-12f ? d * static_cast<float>(tau) / running : 1.0f;
  }

  int found = 0;
  for (int tau = tauMin_; tau <= tauMax_; ++tau) {
    if (cmnd_[tau] < kThreshold) {
      while (tau + 1 <= tauMax_ && cmnd_[tau + 1] < cmnd_[tau]) ++tau;
      found = tau;
      break;
    }
  }
  if (found == 0) {
    float best = 2.0f;
    for (int tau = tauMin_; tau <= tauMax_; ++tau) best = std::min(best, cmnd_[tau]);
    r.clarity = clampf(1.0f - best, 0.0f, 1.0f);
    result_ = r;
    return;
  }

  float tauRef = static_cast<float>(found);
  if (found > 1 && found < tauMax_) {
    const float s0 = cmnd_[found - 1];
    const float s1 = cmnd_[found];
    const float s2 = cmnd_[found + 1];
    const float denom = s0 + s2 - 2.0f * s1;
    if (std::fabs(denom) > 1e-9f) tauRef += clampf(0.5f * (s0 - s2) / denom, -1.0f, 1.0f);
  }
  r.f0Hz = dsRate_ / tauRef;
  r.clarity = clampf(1.0f - cmnd_[found], 0.0f, 1.0f);
  r.voiced = r.f0Hz >= kMinHz * 0.95f && r.f0Hz <= kMaxHz * 1.05f;
  result_ = r;
}

}  // namespace cl
