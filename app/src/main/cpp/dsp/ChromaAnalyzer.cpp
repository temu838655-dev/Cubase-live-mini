#include "dsp/ChromaAnalyzer.h"

#include <algorithm>
#include <cmath>

#include "dsp/Scale.h"

namespace cl {

namespace {
constexpr float kLowHz = 80.0f;
constexpr float kHighHz = 1500.0f;
constexpr float kBassLowHz = 60.0f;
constexpr float kBassHighHz = 250.0f;
constexpr float kPeakFloor = 0.05f;
constexpr float kGridTolerance = 0.30f;
constexpr float kMemorySeconds = 45.0f;
constexpr float kMinMassSeconds = 6.0f;
constexpr float kSilenceMagnitude = 2.0f;
constexpr int kPublishEvery = 2;
constexpr double kTuneDecay = 0.98;
constexpr double kTuneMinConcentration = 0.40;
constexpr float kTuneDeadZoneCents = 6.0f;
constexpr float kTuneMaxCents = 45.0f;
}  // namespace

ChromaAnalyzer::ChromaAnalyzer() = default;

void ChromaAnalyzer::prepare(float sampleRate) {
  sampleRate_ = sampleRate;
  decim_ = std::max(1, static_cast<int>(sampleRate / 11000.0f));
  dsRate_ = sampleRate / static_cast<float>(decim_);
  const float fc = std::min(2600.0f, 0.4f * dsRate_);
  lp1_.setLowpass(fc, 0.7071f, sampleRate);
  lp2_.setLowpass(fc, 0.7071f, sampleRate);
  fft_ = std::make_unique<Fft>(kFrame);
  frame_.assign(kFrame, 0.0f);
  re_.assign(kFrame, 0.0f);
  im_.assign(kFrame, 0.0f);
  window_.assign(kFrame, 0.0f);
  mag_.assign(kFrame / 2 + 1, 0.0f);
  peaks_.clear();
  peaks_.reserve(1024);
  for (int i = 0; i < kFrame; ++i) {
    window_[static_cast<size_t>(i)] = 0.5f - 0.5f * std::cos(2.0f * kPi * static_cast<float>(i) / static_cast<float>(kFrame));
  }
  ready_ = true;
  reset();
}

void ChromaAnalyzer::reset() {
  lp1_.reset();
  lp2_.reset();
  std::fill(frame_.begin(), frame_.end(), 0.0f);
  fill_ = 0;
  phase_ = 0;
  frames_ = 0;
  key_.reset();
  tuneCos_ = tuneSin_ = tuneWeight_ = 0.0;
  valid_.store(false, std::memory_order_relaxed);
  score_.store(0.0f, std::memory_order_relaxed);
  mass_.store(0.0f, std::memory_order_relaxed);
  tuningCents_.store(0.0f, std::memory_order_relaxed);
}

KeyEstimator::Result ChromaAnalyzer::result() const {
  KeyEstimator::Result r;
  r.valid = valid_.load(std::memory_order_relaxed);
  r.root = root_.load(std::memory_order_relaxed);
  r.minor = minor_.load(std::memory_order_relaxed);
  r.score = score_.load(std::memory_order_relaxed);
  r.mass = mass_.load(std::memory_order_relaxed);
  return r;
}

void ChromaAnalyzer::push(const float* in, size_t frames) {
  if (!ready_) return;
  if (resetRequested_.exchange(false, std::memory_order_relaxed)) reset();
  for (size_t i = 0; i < frames; ++i) {
    const float mono = 0.5f * (in[2 * i] + in[2 * i + 1]);
    const float y = lp2_.process(lp1_.process(std::isfinite(mono) ? mono : 0.0f));
    if (++phase_ < decim_) continue;
    phase_ = 0;
    frame_[static_cast<size_t>(fill_++)] = y;
    if (fill_ == kFrame) {
      analyzeFrame();
      std::copy(frame_.begin() + kHop, frame_.end(), frame_.begin());
      fill_ = kHop;
    }
  }
}

void ChromaAnalyzer::analyzeFrame() {
  for (int i = 0; i < kFrame; ++i) {
    re_[static_cast<size_t>(i)] = frame_[static_cast<size_t>(i)] * window_[static_cast<size_t>(i)];
    im_[static_cast<size_t>(i)] = 0.0f;
  }
  fft_->forward(re_.data(), im_.data());

  const int half = kFrame / 2;
  const float binHz = dsRate_ / static_cast<float>(kFrame);
  const int lo = std::max(2, static_cast<int>(kLowHz / binHz));
  const int hi = std::min(half - 2, static_cast<int>(kHighHz / binHz));
  const int bassLo = std::max(2, static_cast<int>(kBassLowHz / binHz));
  const int bassHi = std::min(half - 2, static_cast<int>(kBassHighHz / binHz));

  float* mag = mag_.data();
  float peak = 0.0f;
  float bassPeak = 0.0f;
  for (int k = 0; k <= half; ++k) {
    const float m = std::sqrt(re_[static_cast<size_t>(k)] * re_[static_cast<size_t>(k)] +
                              im_[static_cast<size_t>(k)] * im_[static_cast<size_t>(k)]);
    mag[k] = m;
    if (k >= lo && k <= hi) peak = std::max(peak, m);
    if (k >= bassLo && k <= bassHi) bassPeak = std::max(bassPeak, m);
  }
  if (peak < kSilenceMagnitude) return;

  peaks_.clear();
  const int first = std::min(lo, bassLo);
  const int last = std::max(hi, bassHi);
  for (int k = first; k <= last; ++k) {
    if (!(mag[k] > mag[k - 1] && mag[k] >= mag[k + 1])) continue;
    const bool inMain = k >= lo && k <= hi && mag[k] >= kPeakFloor * peak;
    const bool inBass = k >= bassLo && k <= bassHi && bassPeak > 0.0f && mag[k] >= kPeakFloor * bassPeak;
    if (!inMain && !inBass) continue;
    // Parabolic refinement of the peak position on the log magnitude.
    const float a = std::log(mag[k - 1] + 1e-9f);
    const float b = std::log(mag[k] + 1e-9f);
    const float c = std::log(mag[k + 1] + 1e-9f);
    const float denom = a - 2.0f * b + c;
    const float delta = std::fabs(denom) > 1e-9f ? clampf(0.5f * (a - c) / denom, -0.5f, 0.5f) : 0.0f;
    const float midi = hzToMidi((static_cast<float>(k) + delta) * binHz);
    if (inMain) peaks_.push_back({midi, mag[k] / peak, false});
    if (inBass) peaks_.push_back({midi, std::sqrt(mag[k] / bassPeak), true});
  }

  // How far the whole track sits from A = 440 Hz: the circular mean of every peak's distance to
  // the nearest note, over a slow memory. A weak or scattered result is ignored.
  for (const Peak& p : peaks_) {
    if (p.bass) continue;
    const double dev = static_cast<double>(p.midi - std::floor(p.midi + 0.5f));
    tuneCos_ += static_cast<double>(p.weight) * std::cos(2.0 * kPi * dev);
    tuneSin_ += static_cast<double>(p.weight) * std::sin(2.0 * kPi * dev);
    tuneWeight_ += static_cast<double>(p.weight);
  }
  const double offset = std::atan2(tuneSin_, tuneCos_) / (2.0 * kPi);  // semitones, -0.5..0.5
  const double concentration = tuneWeight_ > 1e-9 ? std::sqrt(tuneCos_ * tuneCos_ + tuneSin_ * tuneSin_) / tuneWeight_ : 0.0;
  tuneCos_ *= kTuneDecay;
  tuneSin_ *= kTuneDecay;
  tuneWeight_ *= kTuneDecay;

  float chroma[12] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
  float bass[12] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
  float sum = 0.0f;
  float bassSum = 0.0f;
  for (const Peak& p : peaks_) {
    const double m = static_cast<double>(p.midi) - offset;
    const double nearest = std::floor(m + 0.5);
    const double dev = std::fabs(m - nearest);
    if (dev > static_cast<double>(kGridTolerance)) continue;  // not on a note: noise, drums, a voice's glide
    int pc = static_cast<int>(nearest) % 12;
    if (pc < 0) pc += 12;
    const float w = p.weight * static_cast<float>(1.0 - dev / (static_cast<double>(kGridTolerance) + 0.15));
    if (p.bass) {
      bass[pc] += w;
      bassSum += w;
    } else {
      chroma[pc] += w;
      sum += w;
    }
  }
  if (sum <= 1e-6f) return;
  for (float& v : chroma) v /= sum;
  if (bassSum > 1e-6f) {
    for (float& v : bass) v /= bassSum;
  }

  const float hopSeconds = static_cast<float>(kHop) / dsRate_;
  key_.decay(std::exp(-hopSeconds / kMemorySeconds));
  key_.addChroma(chroma, hopSeconds);
  if (bassSum > 1e-6f) key_.addBass(bass, hopSeconds);

  float cents = clampf(static_cast<float>(offset * 100.0), -kTuneMaxCents, kTuneMaxCents);
  if (concentration < kTuneMinConcentration || std::fabs(cents) < kTuneDeadZoneCents) cents = 0.0f;
  tuningCents_.store(cents, std::memory_order_relaxed);

  if (++frames_ % kPublishEvery == 0) {
    const KeyEstimator::Result r = key_.estimate(kMinMassSeconds);
    root_.store(r.root, std::memory_order_relaxed);
    minor_.store(r.minor, std::memory_order_relaxed);
    score_.store(r.score, std::memory_order_relaxed);
    mass_.store(r.mass, std::memory_order_relaxed);
    valid_.store(r.valid, std::memory_order_relaxed);
  }
}

}  // namespace cl
