#include "dsp/Tuner.h"

#include <algorithm>
#include <cmath>

namespace cl {

namespace {
constexpr float kKeyMemorySeconds = 90.0f;
constexpr float kKeyMinMassSeconds = 4.0f;
constexpr int kKeyEveryHops = 40;
constexpr float kHysteresisSemis = 0.15f;
constexpr float kMaxShiftSemis = 3.0f;
constexpr float kHoldWindowMs = 80.0f;
constexpr float kHoldRangeSemis = 1.2f;
constexpr int kHoldEngageHops = 3;
constexpr int kHoldReleaseHops = 2;
constexpr float kReleaseMs = 30.0f;

float median3(float a, float b, float c) { return std::max(std::min(a, b), std::min(std::max(a, b), c)); }
}  // namespace

Tuner::Tuner() {
  params_[kKeyRoot].set(0.0f);
  params_[kScale].set(static_cast<float>(kScaleMajor));
  params_[kRetuneMs].set(60.0f);
  params_[kAmount].set(1.0f);
  params_[kCorrect].set(0.0f);
  params_[kLowEnd].set(0.0f);
  params_[kResetKey].set(0.0f);
  params_[kTuningCents].set(0.0f);
}

void Tuner::prepare(float sampleRate, int maxBlockFrames) {
  sampleRate_ = sampleRate;
  dry_.assign(static_cast<size_t>(std::max(maxBlockFrames, 1)), 0.0f);
  detector_.prepare(sampleRate);
  shifter_.prepare(sampleRate);
  ratioCoef_ = msToCoef(8.0f, sampleRate);
  wetCoef_ = msToCoef(12.0f, sampleRate);
  reset();
}

void Tuner::reset() {
  detector_.reset();
  shifter_.reset();
  key_.reset();
  std::fill(dry_.begin(), dry_.end(), 0.0f);
  status_ = Status();
  ratio_ = ratioTarget_ = 1.0f;
  wet_ = 0.0f;
  shiftSemis_ = 0.0f;
  haveTarget_ = false;
  unvoicedHops_ = 100;
  recentCount_ = 0;
  windowCount_ = 0;
  windowPos_ = 0;
  steadyHops_ = unsteadyHops_ = 0;
  holding_ = false;
  keyHops_ = 0;
  detMidi_.store(-1.0f, std::memory_order_relaxed);
  targetMidi_.store(-1.0f, std::memory_order_relaxed);
  clarity_.store(0.0f, std::memory_order_relaxed);
  keyValid_.store(false, std::memory_order_relaxed);
  resetSeen_ = resetSeq_.load(std::memory_order_relaxed);
}

bool Tuner::setParam(int id, float v) {
  switch (id) {
    case kKeyRoot: params_[id].set(std::floor(clampf(v, 0.0f, 11.0f) + 0.5f)); return true;
    case kScale: params_[id].set(std::floor(clampf(v, 0.0f, static_cast<float>(kScaleTypeCount - 1)) + 0.5f)); return true;
    case kRetuneMs: params_[id].set(clampf(v, 0.0f, 400.0f)); return true;
    case kAmount: params_[id].set(clampf(v, 0.0f, 1.0f)); return true;
    case kCorrect:
    case kLowEnd: params_[id].set(v >= 0.5f ? 1.0f : 0.0f); return true;
    case kResetKey: resetSeq_.fetch_add(1, std::memory_order_relaxed); return true;
    case kTuningCents: params_[id].set(clampf(v, -50.0f, 50.0f)); return true;
    default: return false;
  }
}

float Tuner::getParam(int id) const {
  if (id < 0 || id >= kParamCount) return 0.0f;
  return params_[id].get();
}

int Tuner::latencySamples() const {
  return params_[kCorrect].get() >= 0.5f ? static_cast<int>(shifter_.nominalLatency()) : 0;
}

KeyEstimator::Result Tuner::voiceKey() const {
  KeyEstimator::Result r;
  r.valid = keyValid_.load(std::memory_order_relaxed);
  r.root = keyRoot_.load(std::memory_order_relaxed);
  r.minor = keyMinor_.load(std::memory_order_relaxed);
  r.score = keyScore_.load(std::memory_order_relaxed);
  r.mass = keyMass_.load(std::memory_order_relaxed);
  return r;
}

void Tuner::publishKey() {
  const KeyEstimator::Result r = key_.estimate(kKeyMinMassSeconds);
  keyRoot_.store(r.root, std::memory_order_relaxed);
  keyMinor_.store(r.minor, std::memory_order_relaxed);
  keyScore_.store(r.score, std::memory_order_relaxed);
  keyMass_.store(r.mass, std::memory_order_relaxed);
  keyValid_.store(r.valid, std::memory_order_relaxed);
}

bool Tuner::noteIsHeld(float midi) {
  const int size = std::min(windowSize_, kMaxWindow);
  window_[windowPos_] = midi;
  windowPos_ = (windowPos_ + 1) % kMaxWindow;
  if (windowCount_ < size) ++windowCount_;
  const bool full = windowCount_ >= size;
  float lowest = midi;
  float highest = midi;
  for (int i = 1; i < windowCount_; ++i) {
    const float v = window_[(windowPos_ - 1 - i + 2 * kMaxWindow) % kMaxWindow];
    lowest = std::min(lowest, v);
    highest = std::max(highest, v);
  }
  const bool steady = full && (highest - lowest) <= kHoldRangeSemis;
  if (steady) {
    unsteadyHops_ = 0;
    if (steadyHops_ < 1000) ++steadyHops_;
    if (steadyHops_ >= kHoldEngageHops) holding_ = true;
  } else {
    steadyHops_ = 0;
    if (++unsteadyHops_ >= kHoldReleaseHops) holding_ = false;
  }
  return holding_;
}

void Tuner::onPitch() {
  const PitchDetector::Result& res = detector_.result();
  const float hopMs = detector_.hopMs();
  const float retune = params_[kRetuneMs].get();
  const float amount = params_[kAmount].get();
  const float tuning = params_[kTuningCents].get() * 0.01f;
  windowSize_ = std::max(3, static_cast<int>(kHoldWindowMs / hopMs + 0.5f));
  float alpha = retune <= 0.5f ? 1.0f : 1.0f - std::exp(-hopMs / retune);

  float desired = 0.0f;
  if (res.voiced) {
    unvoicedHops_ = 0;
    const float raw = hzToMidi(res.f0Hz);
    if (recentCount_ < 3) {
      for (int i = recentCount_; i < 3; ++i) recent_[i] = raw;
      recentCount_ = 3;
    }
    recent_[0] = recent_[1];
    recent_[1] = recent_[2];
    recent_[2] = raw;
    const float midi = median3(recent_[0], recent_[1], recent_[2]);

    // The note grid is shifted by the tuning of the backing track.
    const float onGrid = midi - tuning;
    int cand = nearestScaleNote(onGrid, root_, scale_);
    if (haveTarget_ && cand != target_ && inScale(target_, root_, scale_) &&
        std::fabs(onGrid - static_cast<float>(target_)) <= std::fabs(onGrid - static_cast<float>(cand)) + kHysteresisSemis) {
      cand = target_;
    }
    target_ = cand;
    haveTarget_ = true;

    const bool held = noteIsHeld(midi);
    if (held) {
      desired = clampf((static_cast<float>(target_) + tuning - midi) * amount, -kMaxShiftSemis, kMaxShiftSemis);
    } else {
      // Speech and glides between notes: let go of the correction quickly instead of chasing the grid.
      alpha = std::max(alpha, 1.0f - std::exp(-hopMs / kReleaseMs));
    }

    status_.voiced = true;
    status_.midi = midi;
    status_.f0Hz = res.f0Hz;
    status_.periodSamples = sampleRate_ / res.f0Hz;
    status_.target = target_;
    status_.clarity = res.clarity;
    shifter_.setPeriod(status_.periodSamples);

    key_.addPitch(midi, res.clarity * hopMs * 0.001f);
    detMidi_.store(midi, std::memory_order_relaxed);
    targetMidi_.store(static_cast<float>(target_), std::memory_order_relaxed);
  } else {
    ++unvoicedHops_;
    recentCount_ = 0;
    steadyHops_ = 0;
    holding_ = false;
    if (unvoicedHops_ > 8) windowCount_ = 0;
    alpha = std::max(alpha, 1.0f - std::exp(-hopMs / kReleaseMs));
    status_.voiced = false;
    status_.clarity = res.clarity;
    if (unvoicedHops_ > 8) haveTarget_ = false;
    detMidi_.store(-1.0f, std::memory_order_relaxed);
    targetMidi_.store(-1.0f, std::memory_order_relaxed);
  }
  clarity_.store(res.clarity, std::memory_order_relaxed);

  shiftSemis_ += alpha * (desired - shiftSemis_);
  ratioTarget_ = std::exp2(shiftSemis_ / 12.0f);

  key_.decay(keyDecay_);
  if (++keyHops_ >= kKeyEveryHops) {
    keyHops_ = 0;
    publishKey();
  }
}

void Tuner::process(float* samples, int numFrames) {
  if (static_cast<size_t>(numFrames) > dry_.size()) numFrames = static_cast<int>(dry_.size());

  root_ = static_cast<int>(params_[kKeyRoot].get());
  scale_ = static_cast<int>(params_[kScale].get());
  const bool correct = params_[kCorrect].get() >= 0.5f;
  const float hop = params_[kLowEnd].get() >= 0.5f ? 20.0f : 10.0f;
  if (hop != detector_.hopMs()) {
    detector_.setHopMs(hop);
  }
  keyDecay_ = std::exp(-hop / (kKeyMemorySeconds * 1000.0f));

  const int seq = resetSeq_.load(std::memory_order_relaxed);
  if (seq != resetSeen_) {
    resetSeen_ = seq;
    key_.reset();
    keyHops_ = 0;
    publishKey();
  }

  std::copy(samples, samples + numFrames, dry_.begin());

  if (detector_.push(samples, numFrames)) onPitch();

  const float wetTarget = correct ? 1.0f : 0.0f;
  for (int i = 0; i < numFrames; ++i) {
    ratio_ = ratioCoef_ * ratio_ + (1.0f - ratioCoef_) * ratioTarget_;
    wet_ = wetCoef_ * wet_ + (1.0f - wetCoef_) * wetTarget;
    const float shifted = shifter_.process(samples[i], ratio_);
    samples[i] = samples[i] + wet_ * (shifted - samples[i]);
  }
}

}  // namespace cl
