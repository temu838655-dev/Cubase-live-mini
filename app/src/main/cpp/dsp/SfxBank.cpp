#include "dsp/SfxBank.h"

#include <cmath>
#include <cstring>

#include "dsp/Biquad.h"
#include "dsp/Common.h"

namespace cl {

namespace {

/** Deterministic noise so the built-in sounds are identical on every run. */
class Rng {
 public:
  explicit Rng(uint32_t seed) : s_(seed ? seed : 1u) {}
  float bipolar() {
    s_ ^= s_ << 13;
    s_ ^= s_ >> 17;
    s_ ^= s_ << 5;
    return static_cast<float>(s_) * (2.0f / 4294967296.0f) - 1.0f;
  }
  float unipolar() { return 0.5f * (bipolar() + 1.0f); }

 private:
  uint32_t s_;
};

void normalize(std::vector<float>& v, float peakTarget) {
  float peak = 0.0f;
  for (float s : v) peak = std::max(peak, std::fabs(s));
  if (peak < 1e-9f) return;
  const float g = peakTarget / peak;
  for (float& s : v) s *= g;
}

std::vector<float> toStereo(const std::vector<float>& mono) {
  std::vector<float> st(mono.size() * 2);
  for (size_t i = 0; i < mono.size(); ++i) st[2 * i] = st[2 * i + 1] = mono[i];
  return st;
}

std::vector<float> synthClap(float sr) {
  const int n = static_cast<int>(0.35f * sr);
  std::vector<float> out(n, 0.0f);
  Rng rng(11);
  Biquad bp;
  bp.setBandpass(1400.0f, 1.2f, sr);
  const int bursts[3] = {0, static_cast<int>(0.009f * sr), static_cast<int>(0.019f * sr)};
  for (int i = 0; i < n; ++i) {
    float env = 0.0f;
    for (int b : bursts) {
      if (i >= b) env += std::exp(-static_cast<float>(i - b) / (0.006f * sr));
    }
    env += 0.6f * std::exp(-static_cast<float>(i) / (0.07f * sr));
    out[i] = bp.process(rng.bipolar()) * env;
  }
  normalize(out, 0.8f);
  return out;
}

std::vector<float> synthApplauseChannel(float sr, uint32_t seed) {
  const int n = static_cast<int>(2.4f * sr);
  std::vector<float> out(n, 0.0f);
  Rng rng(seed);
  Biquad bp;
  bp.setBandpass(1600.0f, 0.7f, sr);
  float env = 0.0f;
  const float decay = std::exp(-1.0f / (0.004f * sr));
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    const float swell = std::min(1.0f, t / 0.5f) * (t < 1.7f ? 1.0f : std::exp(-(t - 1.7f) / 0.25f));
    if (rng.unipolar() < 0.0016f * swell) env = 0.35f + 0.65f * rng.unipolar();
    env *= decay;
    out[i] = bp.process(rng.bipolar()) * env + 0.03f * swell * bp.process(rng.bipolar());
  }
  return out;
}

std::vector<float> synthApplause(float sr) {
  std::vector<float> l = synthApplauseChannel(sr, 101);
  std::vector<float> r = synthApplauseChannel(sr, 202);
  float peak = 0.0f;
  for (size_t i = 0; i < l.size(); ++i) peak = std::max(peak, std::max(std::fabs(l[i]), std::fabs(r[i])));
  const float g = peak > 1e-9f ? 0.75f / peak : 1.0f;
  std::vector<float> st(l.size() * 2);
  for (size_t i = 0; i < l.size(); ++i) {
    st[2 * i] = l[i] * g;
    st[2 * i + 1] = r[i] * g;
  }
  return st;
}

std::vector<float> synthKick(float sr) {
  const int n = static_cast<int>(0.5f * sr);
  std::vector<float> out(n);
  float phase = 0.0f;
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    const float f = 45.0f + 120.0f * std::exp(-t / 0.035f);
    phase += 2.0f * kPi * f / sr;
    out[i] = std::sin(phase) * std::exp(-t / 0.14f);
  }
  normalize(out, 0.9f);
  return out;
}

std::vector<float> synthSnare(float sr) {
  const int n = static_cast<int>(0.3f * sr);
  std::vector<float> out(n);
  Rng rng(7);
  Biquad hp;
  hp.setHighpass(1800.0f, 0.7f, sr);
  float phase = 0.0f;
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    phase += 2.0f * kPi * 190.0f / sr;
    const float noise = hp.process(rng.bipolar()) * std::exp(-t / 0.07f);
    const float tone = std::sin(phase) * std::exp(-t / 0.05f) * 0.6f;
    out[i] = noise + tone;
  }
  normalize(out, 0.85f);
  return out;
}

std::vector<float> synthAirHorn(float sr) {
  const int n = static_cast<int>(1.1f * sr);
  std::vector<float> out(n, 0.0f);
  const float freqs[3] = {392.0f, 494.0f, 587.0f};
  for (float f : freqs) {
    float phase = 0.0f;
    const float inc = f / sr;  // cycles per sample
    for (int i = 0; i < n; ++i) {
      phase += inc;
      if (phase >= 1.0f) phase -= 1.0f;
      // Band-limited-ish sawtooth: first 10 harmonics.
      float s = 0.0f;
      for (int h = 1; h <= 10; ++h) {
        if (f * static_cast<float>(h) > sr * 0.45f) break;
        s += std::sin(2.0f * kPi * phase * static_cast<float>(h)) / static_cast<float>(h);
      }
      const float t = static_cast<float>(i) / sr;
      const float env = std::min(1.0f, t / 0.02f) * (t < 0.95f ? 1.0f : std::max(0.0f, 1.0f - (t - 0.95f) / 0.15f));
      out[i] += s * env;
    }
  }
  normalize(out, 0.8f);
  return out;
}

std::vector<float> synthWhistle(float sr) {
  const int n = static_cast<int>(0.7f * sr);
  std::vector<float> out(n);
  Rng rng(5);
  float phase = 0.0f;
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    const float f = 2600.0f + 70.0f * std::sin(2.0f * kPi * 26.0f * t);
    phase += 2.0f * kPi * f / sr;
    const float env = std::min(1.0f, t / 0.015f) * std::min(1.0f, (0.7f - t) / 0.08f);
    out[i] = (std::sin(phase) + 0.04f * rng.bipolar()) * env;
  }
  normalize(out, 0.7f);
  return out;
}

std::vector<float> synthBell(float sr) {
  const int n = static_cast<int>(1.6f * sr);
  std::vector<float> out(n, 0.0f);
  const float ratios[5] = {1.0f, 2.0f, 2.76f, 5.4f, 8.93f};
  const float amps[5] = {1.0f, 0.6f, 0.45f, 0.25f, 0.12f};
  const float decays[5] = {0.9f, 0.7f, 0.5f, 0.3f, 0.15f};
  for (int p = 0; p < 5; ++p) {
    const float f = 880.0f * ratios[p];
    if (f > sr * 0.45f) continue;
    for (int i = 0; i < n; ++i) {
      const float t = static_cast<float>(i) / sr;
      out[i] += amps[p] * std::sin(2.0f * kPi * f * t) * std::exp(-t / decays[p]);
    }
  }
  normalize(out, 0.7f);
  return out;
}

std::vector<float> synthLaser(float sr) {
  const int n = static_cast<int>(0.35f * sr);
  std::vector<float> out(n);
  float phase = 0.0f;
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    const float f = 180.0f + 2300.0f * std::exp(-t / 0.07f);
    phase += 2.0f * kPi * f / sr;
    const float env = std::exp(-t / 0.18f);
    out[i] = (std::sin(phase) + 0.3f * std::sin(3.0f * phase)) * env;
  }
  normalize(out, 0.7f);
  return out;
}

}  // namespace

SfxBank::SfxBank() : commands_(64) {
  for (auto& s : slots_) s.store(nullptr, std::memory_order_relaxed);
}

bool SfxBank::storeStereo(int slot, std::vector<float>&& stereo) {
  if (slot < 0 || slot >= kSlots || stereo.empty()) return false;
  auto sample = std::make_unique<Sample>();
  sample->frames = static_cast<int>(stereo.size() / 2);
  sample->data = std::move(stereo);
  const Sample* raw = sample.get();
  std::lock_guard<std::mutex> lock(loadMutex_);
  owned_.push_back(std::move(sample));
  slots_[slot].store(raw, std::memory_order_release);
  return true;
}

void SfxBank::prepare(float sampleRate) {
  if (sampleRate <= 0.0f) return;
  if (std::fabs(sampleRate - sampleRate_) < 0.5f) return;
  sampleRate_ = sampleRate;

  storeStereo(kClap, toStereo(synthClap(sampleRate)));
  storeStereo(kApplause, synthApplause(sampleRate));
  storeStereo(kKick, toStereo(synthKick(sampleRate)));
  storeStereo(kSnare, toStereo(synthSnare(sampleRate)));
  storeStereo(kAirHorn, toStereo(synthAirHorn(sampleRate)));
  storeStereo(kWhistle, toStereo(synthWhistle(sampleRate)));
  storeStereo(kBell, toStereo(synthBell(sampleRate)));
  storeStereo(kLaser, toStereo(synthLaser(sampleRate)));
}

bool SfxBank::loadPcm(int slot, const float* interleaved, int frames, int channels, int sourceRate) {
  if (slot < 0 || slot >= kSlots || interleaved == nullptr) return false;
  if (frames <= 0 || channels < 1 || sourceRate <= 0 || sampleRate_ <= 0.0f) return false;

  const double ratio = static_cast<double>(sourceRate) / static_cast<double>(sampleRate_);
  const int outFrames = std::max(1, static_cast<int>(static_cast<double>(frames) / ratio));
  std::vector<float> stereo(static_cast<size_t>(outFrames) * 2);

  auto fetch = [&](int frame, int ch) -> float {
    const int c = channels == 1 ? 0 : std::min(ch, channels - 1);
    return interleaved[static_cast<size_t>(frame) * channels + c];
  };

  for (int i = 0; i < outFrames; ++i) {
    const double pos = static_cast<double>(i) * ratio;
    const int i0 = std::min(static_cast<int>(pos), frames - 1);
    const int i1 = std::min(i0 + 1, frames - 1);
    const float frac = static_cast<float>(pos - static_cast<double>(i0));
    for (int ch = 0; ch < 2; ++ch) {
      const float a = fetch(i0, ch);
      const float b = fetch(i1, ch);
      stereo[static_cast<size_t>(i) * 2 + ch] = a + (b - a) * frac;
    }
  }
  return storeStereo(slot, std::move(stereo));
}

bool SfxBank::hasSample(int slot) const {
  if (slot < 0 || slot >= kSlots) return false;
  return slots_[slot].load(std::memory_order_acquire) != nullptr;
}

void SfxBank::trigger(int slot, float gain) {
  if (slot < 0 || slot >= kSlots) return;
  const Command cmd{slot, clampf(gain, 0.0f, 2.0f)};
  commands_.write(&cmd, 1);  // a full queue just drops the tap
}

void SfxBank::stopAll() { stopRequested_.store(true, std::memory_order_release); }

void SfxBank::render(float* out, int frames) {
  std::memset(out, 0, sizeof(float) * 2 * static_cast<size_t>(frames));

  if (stopRequested_.exchange(false, std::memory_order_acq_rel)) {
    for (auto& v : voices_) v.sample = nullptr;
  }

  Command cmd;
  while (commands_.read(&cmd, 1) == 1) {
    const Sample* s = slots_[cmd.slot].load(std::memory_order_acquire);
    if (s == nullptr) continue;
    Voice& v = voices_[nextVoice_];
    nextVoice_ = (nextVoice_ + 1) % kVoices;
    v.sample = s;
    v.pos = 0;
    v.gain = cmd.gain;
  }

  for (auto& v : voices_) {
    if (v.sample == nullptr) continue;
    const int remaining = v.sample->frames - v.pos;
    const int n = std::min(frames, remaining);
    const float* src = v.sample->data.data() + static_cast<size_t>(v.pos) * 2;
    for (int i = 0; i < n; ++i) {
      out[2 * i] += src[2 * i] * v.gain;
      out[2 * i + 1] += src[2 * i + 1] * v.gain;
    }
    v.pos += n;
    if (v.pos >= v.sample->frames) v.sample = nullptr;
  }
}

}  // namespace cl
