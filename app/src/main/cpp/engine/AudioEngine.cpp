#include "engine/AudioEngine.h"

#include <algorithm>
#include <cstring>
#include <ctime>

#include "engine/EngineLogger.h"

namespace cl {

namespace {

constexpr const char* kTag = "Engine";

int64_t monotonicNs() {
  timespec ts{};
  clock_gettime(CLOCK_MONOTONIC, &ts);
  return static_cast<int64_t>(ts.tv_sec) * 1000000000ll + ts.tv_nsec;
}

const char* apiName(oboe::AudioApi api) {
  switch (api) {
    case oboe::AudioApi::OpenSLES: return "OpenSL ES";
    case oboe::AudioApi::AAudio: return "AAudio";
    default: return "unspecified";
  }
}

const char* sharingName(oboe::SharingMode mode) {
  return mode == oboe::SharingMode::Exclusive ? "exclusive" : "shared";
}

const char* presetName(oboe::InputPreset preset) {
  switch (preset) {
    case oboe::InputPreset::Generic: return "Generic";
    case oboe::InputPreset::Camcorder: return "Camcorder";
    case oboe::InputPreset::VoiceRecognition: return "VoiceRecognition";
    case oboe::InputPreset::VoiceCommunication: return "VoiceCommunication";
    case oboe::InputPreset::Unprocessed: return "Unprocessed";
    default: return "other";
  }
}

const char* perfName(oboe::PerformanceMode mode) {
  switch (mode) {
    case oboe::PerformanceMode::LowLatency: return "LowLatency";
    case oboe::PerformanceMode::PowerSaving: return "PowerSaving";
    default: return "None";
  }
}

}  // namespace

/** One object serves as data callback and error callback for both streams. */
class AudioEngine::Callbacks : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
 public:
  explicit Callbacks(AudioEngine* engine) : engine_(engine) {}

  oboe::DataCallbackResult onAudioReady(oboe::AudioStream* stream, void* audioData, int32_t numFrames) override {
    return engine_->onAudioReady(stream, audioData, numFrames);
  }

  void onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) override {
    engine_->onStreamError(stream, error);
  }

 private:
  AudioEngine* engine_;
};

AudioEngine::AudioEngine() { callbacks_ = std::make_shared<Callbacks>(this); }

AudioEngine::~AudioEngine() { stop(); }

// ---------------------------------------------------------------------------------------------
// Lifecycle
// ---------------------------------------------------------------------------------------------

int AudioEngine::start(const EngineConfig& config) {
  std::lock_guard<std::mutex> lock(lifecycleMutex_);
  closeStreamsLocked();
  restartsInWindow_ = 0;
  restartWindowStartNs_ = monotonicNs();
  activeConfig_ = config;
  return startLocked(config);
}

void AudioEngine::stop() {
  std::lock_guard<std::mutex> lock(lifecycleMutex_);
  const bool wasActive = state_.load() != static_cast<int32_t>(EngineState::kStopped);
  closeStreamsLocked();
  if (core_.recorder().isRecording()) core_.recorder().stop();
  state_.store(static_cast<int32_t>(EngineState::kStopped));
  if (wasActive) EngineLogger::instance().log(LogLevel::Info, kTag, "Engine stopped");
}

void AudioEngine::closeStreamsLocked() {
  // Closing the output first joins its callback thread, so nothing touches inRaw_ afterwards.
  if (out_) {
    out_->requestStop();
    out_->close();
  }
  inRaw_ = nullptr;
  if (in_) {
    in_->requestStop();
    in_->close();
  }
  out_.reset();
  in_.reset();
}

int AudioEngine::failLocked(int code, oboe::Result result, const char* what) {
  char message[200];
  std::snprintf(message, sizeof(message), "%s failed: %s (%d)", what, oboe::convertToText(result),
                static_cast<int>(result));
  EngineLogger::instance().log(LogLevel::Error, kTag, "%s", message);
  setLastError(message);
  lastResult_.store(static_cast<int32_t>(result));
  closeStreamsLocked();
  state_.store(static_cast<int32_t>(EngineState::kError));
  return code;
}

int AudioEngine::startLocked(const EngineConfig& cfg) {
  EngineLogger& log = EngineLogger::instance();
  state_.store(static_cast<int32_t>(EngineState::kStarting));
  setLastError("");
  lastResult_.store(0);

  log.log(LogLevel::Info, kTag, "Start: inputDevice=%d outputDevice=%d sampleRate=%d lowEnd=%d commMic=%d",
          cfg.inputDeviceId, cfg.outputDeviceId, cfg.sampleRate, cfg.lowEndMode ? 1 : 0,
          cfg.inputIsCommunication ? 1 : 0);

  core_.setLowEndMode(cfg.lowEndMode);

  // ---- output (master clock) ----
  oboe::AudioStreamBuilder outBuilder;
  outBuilder.setDirection(oboe::Direction::Output)
      ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
      ->setSharingMode(oboe::SharingMode::Exclusive)
      ->setFormat(oboe::AudioFormat::Float)
      ->setChannelCount(2)
      ->setSampleRate(cfg.sampleRate)
      ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
      ->setFormatConversionAllowed(true)
      ->setChannelConversionAllowed(true)
      ->setUsage(cfg.inputIsCommunication ? oboe::Usage::VoiceCommunication : oboe::Usage::Media)
      ->setContentType(cfg.inputIsCommunication ? oboe::ContentType::Speech : oboe::ContentType::Music)
      ->setAllowedCapturePolicy(oboe::AllowedCapturePolicy::None)
      ->setDeviceId(cfg.outputDeviceId)
      ->setDataCallback(callbacks_)
      ->setErrorCallback(callbacks_);

  oboe::Result r = outBuilder.openStream(out_);
  if (r != oboe::Result::OK) return failLocked(engine_error::kOpenOutput, r, "Open output stream");

  if (out_->getFormat() != oboe::AudioFormat::Float) {
    return failLocked(engine_error::kOpenOutput, oboe::Result::ErrorUnimplemented, "Output stream is not float PCM");
  }
  sampleRate_ = out_->getSampleRate();
  outChannels_ = out_->getChannelCount();
  outBurst_ = out_->getFramesPerBurst();
  const int32_t capacity = out_->getBufferCapacityInFrames();
  maxBufferFrames_ = capacity > 0 ? capacity : outBurst_ * 16;
  const int32_t initialBursts = cfg.lowEndMode ? 4 : 2;
  const int32_t initialBuffer = std::min(outBurst_ * initialBursts, maxBufferFrames_);
  if (initialBuffer > 0) out_->setBufferSizeInFrames(initialBuffer);

  // ---- input (mic) ----
  oboe::InputPreset presets[3];
  int presetCount = 0;
  if (cfg.inputIsCommunication) {
    presets[presetCount++] = oboe::InputPreset::VoiceCommunication;
  } else {
    presets[presetCount++] = oboe::InputPreset::Unprocessed;
    presets[presetCount++] = oboe::InputPreset::VoiceRecognition;
    presets[presetCount++] = oboe::InputPreset::Generic;
  }

  oboe::Result inResult = oboe::Result::ErrorInternal;
  for (int i = 0; i < presetCount; ++i) {
    oboe::AudioStreamBuilder inBuilder;
    inBuilder.setDirection(oboe::Direction::Input)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(1)
        ->setSampleRate(sampleRate_)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
        ->setFormatConversionAllowed(true)
        ->setChannelConversionAllowed(true)
        ->setInputPreset(presets[i])
        ->setDeviceId(cfg.inputDeviceId)
        ->setErrorCallback(callbacks_);
    inResult = inBuilder.openStream(in_);
    if (inResult == oboe::Result::OK) {
      inPresetUsed_ = static_cast<int32_t>(presets[i]);
      break;
    }
    log.log(LogLevel::Warn, kTag, "Open input with preset %s failed: %s", presetName(presets[i]),
            oboe::convertToText(inResult));
    in_.reset();
  }
  if (inResult != oboe::Result::OK || !in_) return failLocked(engine_error::kOpenInput, inResult, "Open input stream");

  if (in_->getFormat() != oboe::AudioFormat::Float || in_->getChannelCount() != 1) {
    return failLocked(engine_error::kOpenInput, oboe::Result::ErrorUnimplemented, "Input stream is not mono float PCM");
  }
  inBurst_ = in_->getFramesPerBurst();
  const int32_t inCapacity = in_->getBufferCapacityInFrames();
  const int32_t inInitial = std::min(inBurst_ * 2, inCapacity > 0 ? inCapacity : inBurst_ * 2);
  if (inInitial > 0) in_->setBufferSizeInFrames(inInitial);
  inRaw_ = in_.get();

  // ---- engine state ----
  core_.prepare(static_cast<float>(sampleRate_));
  drainBlocks_ = 4;
  warmupBlocks_ = 12;
  tuneFrames_ = 0;
  tuneArmed_ = false;
  loadFrames_ = 0;
  loadMax_ = 0.0;
  micLogFrames_ = 0;
  lastOutXRuns_ = 0;
  lastInXRuns_ = 0;
  outXRuns_.store(0);
  inXRuns_.store(0);
  inUnderruns_.store(0);
  inDrained_.store(0);
  callbackCount_.store(0);
  cpuLoad_.store(0.0f);

  // Input first so the very first output callback already finds mic data waiting.
  r = in_->requestStart();
  if (r != oboe::Result::OK) return failLocked(engine_error::kStartInput, r, "Start input stream");
  r = out_->requestStart();
  if (r != oboe::Result::OK) return failLocked(engine_error::kStartOutput, r, "Start output stream");

  state_.store(static_cast<int32_t>(EngineState::kRunning));
  logStreamSummaryLocked();
  return 0;
}

void AudioEngine::logStreamSummaryLocked() {
  EngineLogger& log = EngineLogger::instance();
  if (out_) {
    log.log(LogLevel::Info, kTag,
            "Output: api=%s device=%d rate=%d channels=%d burst=%d buffer=%d capacity=%d sharing=%s perf=%s",
            apiName(out_->getAudioApi()), out_->getDeviceId(), out_->getSampleRate(), out_->getChannelCount(),
            out_->getFramesPerBurst(), out_->getBufferSizeInFrames(), out_->getBufferCapacityInFrames(),
            sharingName(out_->getSharingMode()), perfName(out_->getPerformanceMode()));
  }
  if (in_) {
    log.log(LogLevel::Info, kTag,
            "Input:  api=%s device=%d rate=%d channels=%d burst=%d buffer=%d capacity=%d sharing=%s perf=%s preset=%s",
            apiName(in_->getAudioApi()), in_->getDeviceId(), in_->getSampleRate(), in_->getChannelCount(),
            in_->getFramesPerBurst(), in_->getBufferSizeInFrames(), in_->getBufferCapacityInFrames(),
            sharingName(in_->getSharingMode()), perfName(in_->getPerformanceMode()),
            presetName(in_->getInputPreset()));
  }
}

void AudioEngine::onStreamError(oboe::AudioStream* stream, oboe::Result error) {
  EngineLogger& log = EngineLogger::instance();
  log.log(LogLevel::Warn, kTag, "Stream error: %s (%d) on %s stream", oboe::convertToText(error),
          static_cast<int>(error), stream != nullptr && stream->getDirection() == oboe::Direction::Input ? "input" : "output");

  // start()/stop() hold the mutex while they own the streams; they handle their own errors.
  std::unique_lock<std::mutex> lock(lifecycleMutex_, std::try_to_lock);
  if (!lock.owns_lock()) return;
  if (state_.load() != static_cast<int32_t>(EngineState::kRunning)) return;
  if (stream != out_.get() && stream != in_.get()) return;  // stale notification from an old stream

  const int64_t now = monotonicNs();
  if (now - restartWindowStartNs_ > 10ll * 1000000000ll) {
    restartWindowStartNs_ = now;
    restartsInWindow_ = 0;
  }
  if (++restartsInWindow_ > 4) {
    log.log(LogLevel::Error, kTag, "Too many restarts in 10 s, giving up");
    setLastError("Luồng âm thanh liên tục bị ngắt. Hãy kiểm tra tai nghe / thiết bị rồi bấm Thử lại.");
    lastResult_.store(static_cast<int32_t>(error));
    closeStreamsLocked();
    state_.store(static_cast<int32_t>(EngineState::kError));
    return;
  }

  state_.store(static_cast<int32_t>(EngineState::kRestarting));
  restarts_.fetch_add(1);
  log.log(LogLevel::Info, kTag, "Restarting streams (attempt %d)", restartsInWindow_);
  closeStreamsLocked();
  const int rc = startLocked(activeConfig_);
  if (rc != 0) log.log(LogLevel::Error, kTag, "Restart failed with code %d", rc);
}

// ---------------------------------------------------------------------------------------------
// Audio thread
// ---------------------------------------------------------------------------------------------

oboe::DataCallbackResult AudioEngine::onAudioReady(oboe::AudioStream* stream, void* audioData, int32_t numFrames) {
  const int64_t startNs = monotonicNs();
  ScopedFlushDenormals flushDenormals;

  float* out = static_cast<float*>(audioData);
  const int channels = outChannels_;

  int done = 0;
  while (done < numFrames) {
    const int n = std::min<int>(numFrames - done, kMaxBlockFrames);
    readMic(micBuf_, n);

    if (channels == 2) {
      core_.process(micBuf_, out + static_cast<size_t>(done) * 2, n);
    } else {
      core_.process(micBuf_, stereoTmp_, n);
      float* dst = out + static_cast<size_t>(done) * static_cast<size_t>(channels);
      for (int i = 0; i < n; ++i) {
        if (channels == 1) {
          dst[i] = 0.5f * (stereoTmp_[2 * i] + stereoTmp_[2 * i + 1]);
        } else {
          dst[i * channels] = stereoTmp_[2 * i];
          dst[i * channels + 1] = stereoTmp_[2 * i + 1];
          for (int c = 2; c < channels; ++c) dst[i * channels + c] = 0.0f;
        }
      }
    }
    done += n;
  }

  callbackCount_.fetch_add(1, std::memory_order_relaxed);
  tuneBuffer(stream, numFrames);
  trackLoad(startNs, numFrames);
  return oboe::DataCallbackResult::Continue;
}

void AudioEngine::readMic(float* dst, int frames) {
  oboe::AudioStream* in = inRaw_;
  if (in == nullptr) {
    std::memset(dst, 0, sizeof(float) * static_cast<size_t>(frames));
    return;
  }

  // The first callbacks: throw away anything that piled up before we started consuming.
  if (drainBlocks_ > 0) {
    --drainBlocks_;
    for (int guard = 0; guard < 64; ++guard) {
      const auto r = in->read(discardBuf_, kMaxBlockFrames, 0);
      if (r.error() != oboe::Result::OK || r.value() <= 0) break;
    }
  }

  // Input and output clocks drift. If the mic queue is more than a few bursts deep, trim it back
  // so the monitoring latency does not creep up.
  const int64_t backlog = in->getFramesWritten() - in->getFramesRead();
  const int64_t limit = static_cast<int64_t>(frames) + 3 * static_cast<int64_t>(inBurst_);
  if (backlog > limit) {
    int64_t toDiscard = backlog - frames - inBurst_;
    int64_t discarded = 0;
    for (int guard = 0; guard < 32 && toDiscard > 0; ++guard) {
      const int chunk = static_cast<int>(std::min<int64_t>(toDiscard, kMaxBlockFrames));
      const auto r = in->read(discardBuf_, chunk, 0);
      if (r.error() != oboe::Result::OK || r.value() <= 0) break;
      toDiscard -= r.value();
      discarded += r.value();
    }
    if (discarded > 0) {
      inDrained_.fetch_add(discarded, std::memory_order_relaxed);
      EngineLogger::instance().logRt(RtEvent::InputDrain, discarded);
    }
  }

  int got = 0;
  const auto res = in->read(dst, frames, 0);
  if (res.error() == oboe::Result::OK) got = res.value();
  if (got < 0) got = 0;

  if (got < frames) {
    std::memset(dst + got, 0, sizeof(float) * static_cast<size_t>(frames - got));
    if (warmupBlocks_ > 0) {
      --warmupBlocks_;
    } else {
      const int64_t total = inUnderruns_.fetch_add(1, std::memory_order_relaxed) + 1;
      micLogFrames_ -= frames;
      if (micLogFrames_ <= 0) {
        micLogFrames_ = sampleRate_;  // at most one log line per second
        EngineLogger::instance().logRt(RtEvent::InputUnderrun, total);
      }
    }
  } else if (warmupBlocks_ > 0) {
    --warmupBlocks_;
  }
}

void AudioEngine::tuneBuffer(oboe::AudioStream* out, int frames) {
  tuneFrames_ += frames;
  if (tuneFrames_ < sampleRate_ / 4) return;
  tuneFrames_ = 0;

  const auto outXr = out->getXRunCount();
  if (outXr.error() != oboe::Result::OK) return;

  // Ignore the first moments: streams commonly under-run once while they spin up.
  if (!tuneArmed_) {
    tuneArmed_ = true;
    lastOutXRuns_ = outXr.value();
    if (inRaw_ != nullptr) {
      const auto inXr = inRaw_->getXRunCount();
      if (inXr.error() == oboe::Result::OK) lastInXRuns_ = inXr.value();
    }
    return;
  }

  const int32_t count = outXr.value();
  if (count > lastOutXRuns_) {
    lastOutXRuns_ = count;
    outXRuns_.store(count, std::memory_order_relaxed);
    const int32_t current = out->getBufferSizeInFrames();
    EngineLogger::instance().logRt(RtEvent::OutputXRun, count, current);

    const int32_t step = outBurst_ * (core_.lowEndMode() ? 2 : 1);
    const int32_t next = std::min(current + step, maxBufferFrames_);
    if (next > current) {
      const auto set = out->setBufferSizeInFrames(next);
      if (set.error() == oboe::Result::OK) {
        EngineLogger::instance().logRt(RtEvent::BufferGrow, current, set.value());
      }
    }
  }

  if (inRaw_ != nullptr) {
    const auto inXr = inRaw_->getXRunCount();
    if (inXr.error() == oboe::Result::OK && inXr.value() > lastInXRuns_) {
      lastInXRuns_ = inXr.value();
      inXRuns_.store(inXr.value(), std::memory_order_relaxed);
      EngineLogger::instance().logRt(RtEvent::InputXRun, inXr.value());
    }
  }
}

void AudioEngine::trackLoad(int64_t startNs, int frames) {
  const double elapsed = static_cast<double>(monotonicNs() - startNs);
  const double budget = 1e9 * static_cast<double>(frames) / static_cast<double>(sampleRate_);
  if (budget > 0.0) loadMax_ = std::max(loadMax_, elapsed / budget);

  loadFrames_ += frames;
  if (loadFrames_ >= sampleRate_) {
    loadFrames_ = 0;
    cpuLoad_.store(static_cast<float>(loadMax_), std::memory_order_relaxed);
    if (loadMax_ > 0.85) {
      EngineLogger::instance().logRt(RtEvent::CpuOverload, static_cast<int64_t>(loadMax_ * 1000.0));
    }
    loadMax_ = 0.0;
  }
}

// ---------------------------------------------------------------------------------------------
// UI-thread queries
// ---------------------------------------------------------------------------------------------

void AudioEngine::setLastError(const std::string& message) {
  std::lock_guard<std::mutex> lock(errorMutex_);
  lastError_ = message;
}

std::string AudioEngine::lastError() const {
  std::lock_guard<std::mutex> lock(errorMutex_);
  return lastError_;
}

void AudioEngine::fillInfo(double* out, int size) {
  if (out == nullptr || size < info::kCount) return;
  std::fill(out, out + size, 0.0);

  std::lock_guard<std::mutex> lock(lifecycleMutex_);
  out[info::kState] = state_.load();
  out[info::kLastResult] = lastResult_.load();
  out[info::kRestarts] = restarts_.load();
  out[info::kLowEnd] = core_.lowEndMode() ? 1.0 : 0.0;
  out[info::kProbeState] = core_.probeState();
  out[info::kMeasuredRttMs] = core_.measuredRttMs();
  out[info::kRecording] = core_.recorder().isRecording() ? 1.0 : 0.0;
  out[info::kRecordedFrames] = static_cast<double>(core_.recorder().framesWritten());
  out[info::kRecorderDropped] = static_cast<double>(core_.recorder().framesDropped());
  out[info::kBackingUnderruns] = static_cast<double>(core_.stats().backingUnderruns.load());
  out[info::kOutXRuns] = outXRuns_.load();
  out[info::kInXRuns] = inXRuns_.load();
  out[info::kInUnderruns] = static_cast<double>(inUnderruns_.load());
  out[info::kInDrained] = static_cast<double>(inDrained_.load());
  out[info::kCallbacks] = static_cast<double>(callbackCount_.load());
  out[info::kCpuLoad] = cpuLoad_.load();
  out[info::kInPreset] = inPresetUsed_;

  if (out_) {
    out[info::kSampleRate] = out_->getSampleRate();
    out[info::kOutBurst] = out_->getFramesPerBurst();
    out[info::kOutBuffer] = out_->getBufferSizeInFrames();
    out[info::kOutCapacity] = out_->getBufferCapacityInFrames();
    out[info::kOutApi] = static_cast<int>(out_->getAudioApi());
    out[info::kOutExclusive] = out_->getSharingMode() == oboe::SharingMode::Exclusive ? 1.0 : 0.0;
    out[info::kOutDeviceId] = out_->getDeviceId();
    const auto latency = out_->calculateLatencyMillis();
    if (latency.error() == oboe::Result::OK) out[info::kEstOutLatencyMs] = latency.value();
  }
  if (in_) {
    out[info::kInBurst] = in_->getFramesPerBurst();
    out[info::kInBuffer] = in_->getBufferSizeInFrames();
    out[info::kInApi] = static_cast<int>(in_->getAudioApi());
    out[info::kInExclusive] = in_->getSharingMode() == oboe::SharingMode::Exclusive ? 1.0 : 0.0;
    out[info::kInDeviceId] = in_->getDeviceId();
    out[info::kInChannels] = in_->getChannelCount();
    const auto latency = in_->calculateLatencyMillis();
    if (latency.error() == oboe::Result::OK) out[info::kEstInLatencyMs] = latency.value();
  }
}

}  // namespace cl
