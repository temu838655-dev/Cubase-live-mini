#pragma once

#include <atomic>
#include <cstdint>
#include <memory>
#include <vector>

#include "dsp/ChromaAnalyzer.h"
#include "dsp/Common.h"
#include "dsp/Compressor.h"
#include "dsp/DspChain.h"
#include "dsp/Eq.h"
#include "dsp/Harmony.h"
#include "dsp/InputAgc.h"
#include "dsp/Limiter.h"
#include "dsp/NoiseGate.h"
#include "dsp/Reverb.h"
#include "dsp/SfxBank.h"
#include "dsp/SpscRing.h"
#include "dsp/Tuner.h"
#include "engine/LatencyProbe.h"
#include "io/Recorder.h"

namespace cl {

/**
 * Everything that happens to a block of audio, with no dependency on Oboe or Android:
 *
 *   mic (mono) -> input gain -> auto level (AGC) -> [Gate -> Compressor -> EQ -> Tuner/Auto-Tune] -> voice
 *   voice bus = voice + harmony (3rd, 5th) + reverb
 *   backing (stereo, pushed from the YouTube capture) + SFX pads
 *   monitor mix -> master -> limiter -> output (stereo)
 *   record mix  (voice bus + backing delayed by the latency offset + SFX) -> WAV recorder
 *
 * Keeping it Oboe-free means the whole signal path is unit-tested on the host (native-tests/).
 */
class EngineCore {
 public:
  enum MixerParam : int {
    kInputGainDb = 0,    // mic trim, dB
    kVoiceGain,          // voice level in the monitor mix, linear
    kBackingGain,        // backing level in the monitor mix, linear (0 when the beat plays natively)
    kSfxGain,            // sound-effect pads level, linear
    kMasterGain,         // monitor master, linear
    kMonitorOn,          // 1 = hear yourself, 0 = mute the voice monitor (use on speakers to avoid feedback)
    kRecordBackingGain,  // backing level inside the recording, linear
    kRecordVoiceGain,    // voice level inside the recording, linear
    kAgcOn,              // 1 = automatic mic level on
    kAgcMaxGainDb,       // most gain the automatic level may add, dB
    kMixerParamCount
  };

  enum FxId : int { kFxReverb = 0, kFxHarmony = 1, kFxBackingKey = 2, kFxCount };

  enum ProbeState : int { kProbeIdle = 0, kProbeCapturing = 1, kProbeDone = 2 };

  static constexpr int kMeterCount = 10;
  static constexpr int kAnalysisCount = 11;

  struct Stats {
    std::atomic<int64_t> backingUnderruns{0};
    std::atomic<int64_t> backingSkippedFrames{0};
    std::atomic<int64_t> backingOverflowFrames{0};
  };

  EngineCore();

  /** Non-realtime, streams stopped. Call before the first process() and when the sample rate changes. */
  void prepare(float sampleRate);
  float sampleRate() const { return sampleRate_; }

  /**
   * Audio thread. mic: `frames` mono samples. out: `frames` interleaved stereo frames.
   * Any frame count is accepted; it is processed in blocks of at most kMaxBlockFrames.
   */
  void process(const float* mic, float* out, int frames);

  // ---- parameters (any thread) ----
  void setMixerParam(int id, float value);
  float getMixerParam(int id) const;
  void setLowEndMode(bool on);
  bool lowEndMode() const { return lowEnd_.load(std::memory_order_relaxed); }

  /** Reverb (fxId 0) and harmony (fxId 1) parameters; see Reverb::Param / Harmony::Param. */
  bool setFxParam(int fxId, int paramId, float value);
  float getFxParam(int fxId, int paramId) const;

  DspChain& chain() { return chain_; }
  SfxBank& sfx() { return sfx_; }
  Recorder& recorder() { return recorder_; }
  const Stats& stats() const { return stats_; }

  // ---- backing track (single producer: the capture thread) ----
  /** Queues interleaved stereo frames from the YouTube capture. Returns frames accepted. */
  size_t pushBacking(const float* interleavedStereo, size_t frames);

  /** Delay applied to the backing inside the recording so the vocal lines up with it. */
  void setRecordOffsetFrames(int frames);
  int recordOffsetFrames() const { return recordOffsetFrames_.load(std::memory_order_relaxed); }

  // ---- round-trip latency probe (control: any thread; playback / capture: audio thread) ----
  bool startProbe();
  int probeState() const { return probeState_.load(std::memory_order_acquire); }
  /** Returns false while the probe is still running. Runs the analysis on the calling thread. */
  bool finishProbe(probe::Result* result);
  float measuredRttMs() const { return measuredRttMs_.load(std::memory_order_relaxed); }

  // ---- meters ----
  /**
   * out[0]=mic peak, out[1]=out L peak, out[2]=out R peak (peaks since the previous call),
   * out[3]=compressor gain reduction dB, out[4]=gate openness 0..1, out[5]=limiter reduction dB,
   * out[6]=sung pitch as MIDI note (-1 when unvoiced), out[7]=tuner target note (-1 when unvoiced),
   * out[8]=mic peak after input gain and the automatic level (what the rack hears),
   * out[9]=gain of the automatic level in dB.
   */
  void readMeters(float* out);

  /**
   * Key detection, slow-changing. out[0..4] = sung voice {valid, root 0..11, minor, score, seconds of
   * evidence}, out[5..9] = backing track, same layout, out[10] = tuning of the backing track in cents
   * relative to A = 440 Hz (0 while unknown).
   */
  void readAnalysis(float* out11) const;

 private:
  /** Lets an event be reported at most once per period (counted in audio frames). */
  struct Cooldown {
    int remaining = 0;
    bool ready(int frames, int period) {
      remaining -= frames;
      if (remaining > 0) return false;
      remaining = period;
      return true;
    }
  };

  void processChunk(const float* mic, float* out, int n);
  bool probeStep(const float* mic, int n);
  void readBacking(int n);
  static void raisePeak(std::atomic<float>& peak, float value);

  float sampleRate_ = 48000.0f;
  float smoothCoef_ = 0.99f;
  bool prepared_ = false;

  DspChain chain_;
  NoiseGate* gate_ = nullptr;
  Compressor* compressor_ = nullptr;
  ParametricEq* eq_ = nullptr;
  Tuner* tuner_ = nullptr;
  InputAgc agc_;
  Harmony harmony_;
  Reverb reverb_;
  ChromaAnalyzer chroma_;
  Limiter limiter_;
  SfxBank sfx_;
  Recorder recorder_;

  AtomicParam mix_[kMixerParamCount];
  std::atomic<bool> lowEnd_{false};

  SmoothedValue inGain_, voiceGain_, backingGain_, sfxGain_, masterGain_;

  // Backing queue: stereo interleaved floats. Allocated once; never resized while streaming.
  SpscRing<float> backing_;
  std::atomic<uint32_t> backingPushSeq_{0};
  uint32_t backingSeenSeq_ = 0;
  int backingIdleFrames_ = 1 << 30;
  bool backingPlaying_ = false;
  Cooldown backingUnderrunLog_;

  std::atomic<int> recordOffsetFrames_{0};
  std::vector<float> backingDelay_;  // stereo frames ring for the record-offset delay
  size_t backingDelayMask_ = 0;
  size_t backingDelayWrite_ = 0;
  Cooldown recorderLog_;

  Stats stats_;

  // Round-trip probe
  std::atomic<int> probeState_{kProbeIdle};
  std::vector<float> probeBurst_;
  std::vector<float> probeCapture_;
  int probeStarts_[probe::kNumBursts] = {0, 0, 0};
  int probeTotalFrames_ = 0;
  int probeWindowFrames_ = 0;
  int probeIndex_ = 0;  // audio thread
  std::atomic<float> measuredRttMs_{0.0f};

  // Scratch buffers (sized once, kMaxBlockFrames)
  std::vector<float> voice_;
  std::vector<float> backingBuf_;  // stereo
  std::vector<float> sfxBuf_;      // stereo
  std::vector<float> recBuf_;      // stereo
  std::vector<float> probeOut_;
  std::vector<float> left_, right_;
  std::vector<float> harmL_, harmR_, wetL_, wetR_, send_;

  // Meters (peak since last read)
  std::atomic<float> inPeak_{0.0f};
  std::atomic<float> micPostPeak_{0.0f};
  std::atomic<float> outPeakL_{0.0f};
  std::atomic<float> outPeakR_{0.0f};
};

}  // namespace cl
