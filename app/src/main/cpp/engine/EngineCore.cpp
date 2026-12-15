#include "engine/EngineCore.h"

#include <algorithm>
#include <cmath>
#include <cstring>

#include "engine/EngineLogger.h"

namespace cl {

namespace {
constexpr size_t kBackingRingFloats = 1u << 19;   // 131072 stereo frames (~2.7 s at 48 kHz)
constexpr size_t kBackingDelayFrames = 1u << 17;  // up to ~2.7 s of record offset at 48 kHz
constexpr float kAgcTargetDb = -12.0f;               // sung peaks aim at this level after the auto level
}  // namespace

EngineCore::EngineCore() : backing_(kBackingRingFloats) {
  auto gate = std::make_unique<NoiseGate>();
  auto comp = std::make_unique<Compressor>();
  gate_ = gate.get();
  compressor_ = comp.get();
  chain_.install(kSlotGate, std::move(gate));
  chain_.install(kSlotCompressor, std::move(comp));
  auto eq = std::make_unique<ParametricEq>();
  auto tuner = std::make_unique<Tuner>();
  eq_ = eq.get();
  tuner_ = tuner.get();
  chain_.install(kSlotEq, std::move(eq));
  chain_.install(kSlotTuner, std::move(tuner));

  mix_[kInputGainDb].set(0.0f);
  mix_[kVoiceGain].set(1.0f);
  mix_[kBackingGain].set(1.0f);
  mix_[kSfxGain].set(0.8f);
  mix_[kMasterGain].set(1.0f);
  mix_[kMonitorOn].set(1.0f);
  mix_[kRecordBackingGain].set(1.0f);
  mix_[kRecordVoiceGain].set(1.0f);
  mix_[kAgcOn].set(1.0f);
  mix_[kAgcMaxGainDb].set(30.0f);

  backingDelay_.assign(kBackingDelayFrames * 2, 0.0f);
  backingDelayMask_ = kBackingDelayFrames - 1;

  voice_.assign(kMaxBlockFrames, 0.0f);
  backingBuf_.assign(kMaxBlockFrames * 2, 0.0f);
  sfxBuf_.assign(kMaxBlockFrames * 2, 0.0f);
  recBuf_.assign(kMaxBlockFrames * 2, 0.0f);
  probeOut_.assign(kMaxBlockFrames, 0.0f);
  left_.assign(kMaxBlockFrames, 0.0f);
  right_.assign(kMaxBlockFrames, 0.0f);
  harmL_.assign(kMaxBlockFrames, 0.0f);
  harmR_.assign(kMaxBlockFrames, 0.0f);
  wetL_.assign(kMaxBlockFrames, 0.0f);
  wetR_.assign(kMaxBlockFrames, 0.0f);
  send_.assign(kMaxBlockFrames, 0.0f);
}

void EngineCore::prepare(float sampleRate) {
  sampleRate_ = sampleRate;
  smoothCoef_ = msToCoef(15.0f, sampleRate);
  chain_.prepare(sampleRate, kMaxBlockFrames);
  agc_.configure(mix_[kAgcOn].get() >= 0.5f, mix_[kAgcMaxGainDb].get(), kAgcTargetDb);
  agc_.prepare(sampleRate);
  harmony_.prepare(sampleRate, kMaxBlockFrames);
  reverb_.prepare(sampleRate);
  chroma_.prepare(sampleRate);
  limiter_.prepare(sampleRate);
  limiter_.setCeilingDb(-0.5f);
  sfx_.prepare(sampleRate);
  probe::makeBurst(&probeBurst_, sampleRate);

  inGain_.snap(dbToLin(mix_[kInputGainDb].get()));
  voiceGain_.snap(mix_[kMonitorOn].get() >= 0.5f ? mix_[kVoiceGain].get() : 0.0f);
  backingGain_.snap(mix_[kBackingGain].get());
  sfxGain_.snap(mix_[kSfxGain].get());
  masterGain_.snap(mix_[kMasterGain].get());

  backingPlaying_ = false;
  backingIdleFrames_ = 1 << 30;
  const bool lowEnd = lowEnd_.load(std::memory_order_relaxed);
  compressor_->setControlRateDivisor(lowEnd ? 4 : 1);
  tuner_->setParam(Tuner::kLowEnd, lowEnd ? 1.0f : 0.0f);
  prepared_ = true;
}

void EngineCore::setMixerParam(int id, float v) {
  if (id < 0 || id >= kMixerParamCount) return;
  switch (id) {
    case kInputGainDb: v = clampf(v, -24.0f, 24.0f); break;
    case kMonitorOn:
    case kAgcOn: v = v >= 0.5f ? 1.0f : 0.0f; break;
    case kAgcMaxGainDb: v = clampf(v, 0.0f, 36.0f); break;
    default: v = clampf(v, 0.0f, 2.0f); break;
  }
  mix_[id].set(v);
}

float EngineCore::getMixerParam(int id) const {
  if (id < 0 || id >= kMixerParamCount) return 0.0f;
  return mix_[id].get();
}

void EngineCore::setLowEndMode(bool on) {
  lowEnd_.store(on, std::memory_order_relaxed);
  compressor_->setControlRateDivisor(on ? 4 : 1);
  tuner_->setParam(Tuner::kLowEnd, on ? 1.0f : 0.0f);
}

bool EngineCore::setFxParam(int fxId, int paramId, float value) {
  switch (fxId) {
    case kFxReverb: return reverb_.setParam(paramId, value);
    case kFxHarmony: return harmony_.setParam(paramId, value);
    case kFxBackingKey:  // any write forgets the key and tuning heard in the music
      chroma_.requestReset();
      return true;
    default: return false;
  }
}

float EngineCore::getFxParam(int fxId, int paramId) const {
  switch (fxId) {
    case kFxReverb: return reverb_.getParam(paramId);
    case kFxHarmony: return harmony_.getParam(paramId);
    default: return 0.0f;
  }
}

size_t EngineCore::pushBacking(const float* interleavedStereo, size_t frames) {
  const size_t room = backing_.writeAvailable() / 2;
  const size_t n = std::min(frames, room);
  if (n > 0) backing_.write(interleavedStereo, n * 2);
  if (n < frames) {
    stats_.backingOverflowFrames.fetch_add(static_cast<int64_t>(frames - n), std::memory_order_relaxed);
  }
  backingPushSeq_.fetch_add(1, std::memory_order_release);
  chroma_.push(interleavedStereo, frames);
  return n;
}

void EngineCore::setRecordOffsetFrames(int frames) {
  recordOffsetFrames_.store(std::max(0, std::min(frames, static_cast<int>(kBackingDelayFrames) - 1)),
                            std::memory_order_relaxed);
}

void EngineCore::raisePeak(std::atomic<float>& peak, float value) {
  if (value > peak.load(std::memory_order_relaxed)) peak.store(value, std::memory_order_relaxed);
}

void EngineCore::process(const float* mic, float* out, int frames) {
  int done = 0;
  while (done < frames) {
    const int n = std::min(frames - done, kMaxBlockFrames);
    processChunk(mic + done, out + 2 * done, n);
    done += n;
  }
}

void EngineCore::readBacking(int n) {
  float* dst = backingBuf_.data();

  const uint32_t seq = backingPushSeq_.load(std::memory_order_acquire);
  if (seq != backingSeenSeq_) {
    backingSeenSeq_ = seq;
    backingIdleFrames_ = 0;
  } else if (backingIdleFrames_ < (1 << 30)) {
    backingIdleFrames_ += n;
  }
  const bool active = backingIdleFrames_ < static_cast<int>(0.5f * sampleRate_);

  size_t avail = backing_.readAvailable() / 2;

  // Bound the added latency: if the producer runs ahead of us, drop the oldest audio.
  const size_t maxFrames = static_cast<size_t>(0.25f * sampleRate_);
  const size_t targetFrames = static_cast<size_t>(0.06f * sampleRate_);
  if (avail > maxFrames) {
    const size_t skip = avail - targetFrames;
    backing_.skip(skip * 2);
    avail = targetFrames;
    stats_.backingSkippedFrames.fetch_add(static_cast<int64_t>(skip), std::memory_order_relaxed);
    EngineLogger::instance().logRt(RtEvent::BackingSkip, static_cast<int64_t>(skip));
  }

  // After an underrun (or at the start) wait for a small cushion before playing again.
  const size_t prebuffer = static_cast<size_t>(0.03f * sampleRate_);
  if (!backingPlaying_) {
    if (avail >= prebuffer + static_cast<size_t>(n)) backingPlaying_ = true;
  }

  size_t got = 0;
  if (backingPlaying_) {
    got = backing_.read(dst, static_cast<size_t>(n) * 2) / 2;
    if (got < static_cast<size_t>(n)) {
      backingPlaying_ = false;
      if (active) {
        const int64_t total = stats_.backingUnderruns.fetch_add(1, std::memory_order_relaxed) + 1;
        if (backingUnderrunLog_.ready(n, static_cast<int>(sampleRate_))) {
          EngineLogger::instance().logRt(RtEvent::BackingUnderrun, total);
        }
      }
    }
  }
  if (got < static_cast<size_t>(n)) {
    std::memset(dst + got * 2, 0, (static_cast<size_t>(n) - got) * 2 * sizeof(float));
  }
}

bool EngineCore::probeStep(const float* mic, int n) {
  if (probeState_.load(std::memory_order_acquire) != kProbeCapturing) return false;

  const int burstLen = static_cast<int>(probeBurst_.size());
  constexpr float kProbeLevel = 0.5f;
  for (int i = 0; i < n; ++i) {
    const int idx = probeIndex_ + i;
    if (idx < probeTotalFrames_) probeCapture_[static_cast<size_t>(idx)] = mic[i];
    float o = 0.0f;
    for (int k = 0; k < probe::kNumBursts; ++k) {
      const int rel = idx - probeStarts_[k];
      if (rel >= 0 && rel < burstLen) o += probeBurst_[static_cast<size_t>(rel)] * kProbeLevel;
    }
    probeOut_[static_cast<size_t>(i)] = o;
  }
  probeIndex_ += n;
  if (probeIndex_ >= probeTotalFrames_) probeState_.store(kProbeDone, std::memory_order_release);
  return true;
}

bool EngineCore::startProbe() {
  if (!prepared_ || probeBurst_.empty()) return false;
  if (probeState_.load(std::memory_order_acquire) == kProbeCapturing) return false;

  const int lead = static_cast<int>(0.15f * sampleRate_);
  const int spacing = static_cast<int>(0.40f * sampleRate_);
  const int burstLen = static_cast<int>(probeBurst_.size());
  probeWindowFrames_ = static_cast<int>(0.35f * sampleRate_);
  for (int k = 0; k < probe::kNumBursts; ++k) probeStarts_[k] = lead + k * spacing;
  probeTotalFrames_ = probeStarts_[probe::kNumBursts - 1] + burstLen + probeWindowFrames_;
  probeCapture_.assign(static_cast<size_t>(probeTotalFrames_), 0.0f);
  probeIndex_ = 0;
  probeState_.store(kProbeCapturing, std::memory_order_release);
  return true;
}

bool EngineCore::finishProbe(probe::Result* result) {
  if (probeState_.load(std::memory_order_acquire) != kProbeDone) return false;
  const probe::Result r = probe::analyze(probeCapture_.data(), probeTotalFrames_, probeBurst_, probeStarts_,
                                         probe::kNumBursts, probeWindowFrames_, sampleRate_);
  if (r.ok) measuredRttMs_.store(r.lagMs, std::memory_order_relaxed);
  if (result != nullptr) *result = r;
  probeState_.store(kProbeIdle, std::memory_order_release);
  return true;
}

void EngineCore::processChunk(const float* mic, float* out, int n) {
  // ---- parameter snapshot ----
  inGain_.setTarget(dbToLin(mix_[kInputGainDb].get()));
  voiceGain_.setTarget(mix_[kMonitorOn].get() >= 0.5f ? mix_[kVoiceGain].get() : 0.0f);
  backingGain_.setTarget(mix_[kBackingGain].get());
  sfxGain_.setTarget(mix_[kSfxGain].get());
  masterGain_.setTarget(mix_[kMasterGain].get());
  const float recVoice = mix_[kRecordVoiceGain].get();
  const float recBacking = mix_[kRecordBackingGain].get();
  const int recOffset = recordOffsetFrames_.load(std::memory_order_relaxed);
  const bool recording = recorder_.isRecording();

  // The latency probe replaces the monitor output while it runs.
  const bool probing = probeStep(mic, n);

  // ---- mic -> voice -> insert rack ----
  float peakIn = 0.0f;
  for (int i = 0; i < n; ++i) {
    float s = mic[i];
    if (!std::isfinite(s)) s = 0.0f;
    peakIn = std::max(peakIn, std::fabs(s));
    voice_[static_cast<size_t>(i)] = s * inGain_.next(smoothCoef_);
  }
  raisePeak(inPeak_, peakIn);
  agc_.configure(mix_[kAgcOn].get() >= 0.5f, mix_[kAgcMaxGainDb].get(), kAgcTargetDb);
  agc_.process(voice_.data(), n);
  float peakPost = 0.0f;
  for (int i = 0; i < n; ++i) peakPost = std::max(peakPost, std::fabs(voice_[static_cast<size_t>(i)]));
  raisePeak(micPostPeak_, peakPost);
  chain_.process(voice_.data(), n);

  // ---- harmony + reverb (voice bus) ----
  harmony_.process(tuner_->dryInput(), n, *tuner_, harmL_.data(), harmR_.data());
  for (int i = 0; i < n; ++i) {
    const size_t si = static_cast<size_t>(i);
    send_[si] = voice_[si] + 0.5f * (harmL_[si] + harmR_[si]);
  }
  reverb_.process(send_.data(), wetL_.data(), wetR_.data(), n);

  // ---- backing + effects ----
  readBacking(n);
  sfx_.render(sfxBuf_.data(), n);

  // ---- mix ----
  for (int i = 0; i < n; ++i) {
    const size_t si = static_cast<size_t>(i);
    const float vg = voiceGain_.next(smoothCoef_);
    const float bg = backingGain_.next(smoothCoef_);
    const float sg = sfxGain_.next(smoothCoef_);
    const float mg = masterGain_.next(smoothCoef_);

    const float vL = voice_[si] + harmL_[si] + wetL_[si];
    const float vR = voice_[si] + harmR_[si] + wetR_[si];
    const float bl = backingBuf_[2 * si];
    const float br = backingBuf_[2 * si + 1];
    const float sl = sfxBuf_[2 * si];
    const float sr = sfxBuf_[2 * si + 1];

    left_[si] = (vL * vg + bl * bg + sl * sg) * mg;
    right_[si] = (vR * vg + br * bg + sr * sg) * mg;

    // Record bus: independent of monitor / master levels. The backing goes through a delay so the
    // vocal (which arrives late by the round-trip latency) lines up with it in the file.
    backingDelay_[2 * backingDelayWrite_] = bl;
    backingDelay_[2 * backingDelayWrite_ + 1] = br;
    if (recording) {
      const size_t rd = (backingDelayWrite_ - static_cast<size_t>(recOffset)) & backingDelayMask_;
      recBuf_[2 * si] = clampf(vL * recVoice + backingDelay_[2 * rd] * recBacking + sl * sg, -1.0f, 1.0f);
      recBuf_[2 * si + 1] = clampf(vR * recVoice + backingDelay_[2 * rd + 1] * recBacking + sr * sg, -1.0f, 1.0f);
    }
    backingDelayWrite_ = (backingDelayWrite_ + 1) & backingDelayMask_;
  }

  if (probing) {
    for (int i = 0; i < n; ++i) {
      left_[static_cast<size_t>(i)] = right_[static_cast<size_t>(i)] = probeOut_[static_cast<size_t>(i)];
    }
  }

  limiter_.process(left_.data(), right_.data(), n);

  float peakL = 0.0f;
  float peakR = 0.0f;
  for (int i = 0; i < n; ++i) {
    const size_t si = static_cast<size_t>(i);
    out[2 * i] = left_[si];
    out[2 * i + 1] = right_[si];
    peakL = std::max(peakL, std::fabs(left_[si]));
    peakR = std::max(peakR, std::fabs(right_[si]));
  }
  raisePeak(outPeakL_, peakL);
  raisePeak(outPeakR_, peakR);

  if (recording) {
    const int64_t before = recorder_.framesDropped();
    recorder_.push(recBuf_.data(), n);
    const int64_t after = recorder_.framesDropped();
    if (after != before && recorderLog_.ready(n, static_cast<int>(sampleRate_))) {
      EngineLogger::instance().logRt(RtEvent::RecorderOverflow, after);
    }
  }
}

void EngineCore::readAnalysis(float* out) const {
  const KeyEstimator::Result v = tuner_->voiceKey();
  const KeyEstimator::Result b = chroma_.result();
  out[0] = v.valid ? 1.0f : 0.0f;
  out[1] = static_cast<float>(v.root);
  out[2] = v.minor ? 1.0f : 0.0f;
  out[3] = v.score;
  out[4] = v.mass;
  out[5] = b.valid ? 1.0f : 0.0f;
  out[6] = static_cast<float>(b.root);
  out[7] = b.minor ? 1.0f : 0.0f;
  out[8] = b.score;
  out[9] = b.mass;
  out[10] = chroma_.tuningCents();
}

void EngineCore::readMeters(float* out) {
  out[0] = inPeak_.exchange(0.0f, std::memory_order_relaxed);
  out[1] = outPeakL_.exchange(0.0f, std::memory_order_relaxed);
  out[2] = outPeakR_.exchange(0.0f, std::memory_order_relaxed);
  out[3] = compressor_->gainReductionDb();
  out[4] = gate_->openAmount();
  out[5] = limiter_.gainReductionDb();
  out[6] = tuner_->detectedMidi();
  out[7] = tuner_->targetMidi();
  out[8] = micPostPeak_.exchange(0.0f, std::memory_order_relaxed);
  out[9] = agc_.gainDb();
}

}  // namespace cl
