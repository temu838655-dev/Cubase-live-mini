#pragma once

#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>

#include <oboe/Oboe.h>

#include "engine/EngineCore.h"
#include "engine/MicFifo.h"

namespace cl {

struct EngineConfig {
  int32_t inputDeviceId = 0;   // AudioDeviceInfo.id, 0 = system default
  int32_t outputDeviceId = 0;  // AudioDeviceInfo.id, 0 = system default
  int32_t sampleRate = 48000;
  bool lowEndMode = false;
  /** Bluetooth SCO / BLE headset mic: needs the voice-communication input preset. */
  bool inputIsCommunication = false;
  /** Order in which input presets are tried: 0 voice-recognition first, 1 unprocessed first, 2 generic first. */
  int32_t inputPresetMode = 0;
};

enum class EngineState : int32_t {
  kStopped = 0,
  kStarting = 1,
  kRunning = 2,
  kRestarting = 3,
  kError = 4,
};

/** Return codes of AudioEngine::start() besides 0 (OK) and raw oboe::Result values (<= -900). */
namespace engine_error {
constexpr int kOpenOutput = -1001;
constexpr int kOpenInput = -1002;
constexpr int kStartInput = -1003;
constexpr int kStartOutput = -1004;
}  // namespace engine_error

/** Indices of the array filled by AudioEngine::fillInfo(). Mirrored by InfoIndex in Kotlin. */
namespace info {
enum Index : int {
  kState = 0,
  kSampleRate,
  kOutBurst,
  kOutBuffer,
  kOutCapacity,
  kInBurst,
  kInBuffer,
  kOutApi,  // 0 unspecified, 1 OpenSL ES, 2 AAudio
  kInApi,
  kOutExclusive,  // 1 = exclusive (MMAP) stream, 0 = shared
  kInExclusive,
  kOutDeviceId,
  kInDeviceId,
  kOutXRuns,
  kInXRuns,
  kInUnderruns,
  kInDrained,
  kBackingUnderruns,
  kRecorderDropped,
  kEstOutLatencyMs,
  kEstInLatencyMs,
  kMeasuredRttMs,
  kCpuLoad,  // 0..1+, worst callback over the last second
  kLastResult,
  kCallbacks,
  kRecording,
  kRecordedFrames,
  kLowEnd,
  kInPreset,  // oboe::InputPreset value that was accepted
  kProbeState,
  kRestarts,
  kInChannels,
  kCount  // = 32
};
}  // namespace info

/**
 * Owns the two Oboe streams and drives EngineCore from the output callback (full duplex):
 *
 *   input stream  (mono, callback) --> MicFifo (elastic) -->  \
 *                                                              > output callback -> EngineCore -> output
 *   output stream (stereo, low latency)  <----- master clock  /
 *
 * The output callback is the clock. The microphone has its own callback that only writes into MicFifo;
 * the FIFO hides the burst-size mismatch and the clock drift between the streams, so the voice path
 * always gets complete blocks. The output buffer is grown one burst at a time whenever an XRun is seen.
 */
class AudioEngine {
 public:
  AudioEngine();
  ~AudioEngine();

  AudioEngine(const AudioEngine&) = delete;
  AudioEngine& operator=(const AudioEngine&) = delete;

  /** Returns 0 on success, otherwise an engine_error / oboe::Result code (see lastError()). */
  int start(const EngineConfig& config);
  void stop();

  bool isRunning() const { return state_.load(std::memory_order_acquire) == static_cast<int32_t>(EngineState::kRunning); }

  EngineCore& core() { return core_; }

  /** Fills `size` doubles (>= info::kCount) with the current engine / stream state. */
  void fillInfo(double* out, int size);

  std::string lastError() const;

 private:
  class Callbacks;

  oboe::DataCallbackResult onAudioReady(oboe::AudioStream* stream, void* audioData, int32_t numFrames);
  oboe::DataCallbackResult onInputReady(const float* audioData, int32_t numFrames);
  void onStreamError(oboe::AudioStream* stream, oboe::Result error);

  int startLocked(const EngineConfig& config);
  void closeStreamsLocked();
  int failLocked(int code, oboe::Result result, const char* what);
  void logStreamSummaryLocked();

  void readMic(float* dst, int frames);
  void logMicEvents();
  void tuneBuffer(oboe::AudioStream* out, int frames);
  void trackLoad(int64_t startNs, int frames);
  void setLastError(const std::string& message);

  EngineCore core_;

  mutable std::mutex lifecycleMutex_;
  std::shared_ptr<Callbacks> callbacks_;
  std::shared_ptr<oboe::AudioStream> out_;
  std::shared_ptr<oboe::AudioStream> in_;
  oboe::AudioStream* inRaw_ = nullptr;  // valid while out_ is running
  EngineConfig activeConfig_;

  std::atomic<int32_t> state_{static_cast<int32_t>(EngineState::kStopped)};
  std::atomic<int32_t> lastResult_{0};
  std::atomic<int32_t> restarts_{0};
  int restartsInWindow_ = 0;
  int64_t restartWindowStartNs_ = 0;

  mutable std::mutex errorMutex_;
  std::string lastError_;

  // Stream properties captured at start.
  int32_t sampleRate_ = 48000;
  int32_t outChannels_ = 2;
  int32_t outBurst_ = 0;
  int32_t inBurst_ = 0;
  int32_t maxBufferFrames_ = 0;
  int32_t inPresetUsed_ = 0;

  // Audio-thread state.
  float micBuf_[kMaxBlockFrames] = {};
  float stereoTmp_[kMaxBlockFrames * 2] = {};
  MicFifo micFifo_;
  int64_t loggedUnderruns_ = 0;
  int64_t loggedOverrunFrames_ = 0;
  int32_t micLogCooldown_ = 0;
  int32_t tuneFrames_ = 0;
  bool tuneArmed_ = false;
  int32_t lastOutXRuns_ = 0;
  int32_t lastInXRuns_ = 0;
  int32_t loadFrames_ = 0;
  double loadMax_ = 0.0;

  // Counters read by the UI thread.
  std::atomic<int32_t> outXRuns_{0};
  std::atomic<int32_t> inXRuns_{0};
  std::atomic<int64_t> callbackCount_{0};
  std::atomic<float> cpuLoad_{0.0f};
};

}  // namespace cl
