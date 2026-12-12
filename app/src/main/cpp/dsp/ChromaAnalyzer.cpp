#include "dsp/ChromaAnalyzer.h"

#include <cmath>

#include "dsp/Scale.h"

namespace cl {

namespace {
constexpr float kLowHz = 80.0f;
constexpr float kHighHz = 2000.0f;
constexpr float kMemorySeconds = 45.0f;
constexpr float kMinMassSeconds = 6.0f;
constexpr float kSilenceMagnitude = 2.0f;
constexpr int kPublishEvery = 2;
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
  valid_.store(false, std::memory_order_relaxed);
  score_.store(0.0f, std::memory_order_relaxed);
  mass_.store(0.0f, std::memory_order_relaxed);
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

  float* mag = mag_.data();
  float peak = 0.0f;
  for (int k = 0; k <= half; ++k) {
    const float m = std::sqrt(re_[static_cast<size_t>(k)] * re_[static_cast<size_t>(k)] +
                              im_[static_cast<size_t>(k)] * im_[static_cast<size_t>(k)]);
    mag[k] = m;
    if (k >= lo && k <= hi) peak = std::max(peak, m);
  }
  if (peak < kSilenceMagnitude) return;

  float chroma[12] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
  float sum = 0.0f;
  for (int k = lo; k <= hi; ++k) {
    if (!(mag[k] > mag[k - 1] && mag[k] >= mag[k + 1])) continue;
    if (mag[k] < 0.02f * peak) continue;
    // Parabolic refinement of the peak position on the log magnitude.
    const float a = std::log(mag[k - 1] + 1e-9f);
    const float b = std::log(mag[k] + 1e-9f);
    const float c = std::log(mag[k + 1] + 1e-9f);
    const float denom = a - 2.0f * b + c;
    const float delta = std::fabs(denom) > 1e-9f ? clampf(0.5f * (a - c) / denom, -0.5f, 0.5f) : 0.0f;
    const float hz = (static_cast<float>(k) + delta) * binHz;
    const float midi = hzToMidi(hz);
    const float w = std::sqrt(mag[k] / peak);
    const float fl = std::floor(midi);
    const float frac = midi - fl;
    int pc = static_cast<int>(fl) % 12;
    if (pc < 0) pc += 12;
    chroma[pc] += w * (1.0f - frac);
    chroma[(pc + 1) % 12] += w * frac;
    sum += w;
  }
  if (sum <= 1e-6f) return;
  for (float& v : chroma) v /= sum;

  const float hopSeconds = static_cast<float>(kHop) / dsRate_;
  key_.decay(std::exp(-hopSeconds / kMemorySeconds));
  key_.addChroma(chroma, hopSeconds);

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
