#pragma once

#include <atomic>
#include <memory>
#include <mutex>
#include <vector>

#include "dsp/SpscRing.h"

namespace cl {

/**
 * Sound-effect pad bank. Slots 0..7 (drums, horns, clap) and 16..31 (live-stream pads: laughs,
 * crowd reactions, game-show stings) hold built-in sounds synthesised at the engine sample rate
 * (no asset files needed); slots 8..15 are free for sounds loaded from the app.
 *
 * Threading: loadPcm() and prepare() are non-realtime. trigger() must always be called from the
 * same thread (the UI thread). render() runs on the audio thread and never allocates or locks.
 */
class SfxBank {
 public:
  static constexpr int kSlots = 32;
  static constexpr int kCustomFirst = 8;
  static constexpr int kCustomLast = 15;
  static constexpr int kBuiltinCount = 24;
  static constexpr int kVoices = 16;

  static constexpr bool isCustom(int slot) { return slot >= kCustomFirst && slot <= kCustomLast; }
  static constexpr bool isBuiltin(int slot) { return slot >= 0 && slot < kSlots && !isCustom(slot); }

  enum Builtin : int {
    kClap = 0,
    kApplause,
    kKick,
    kSnare,
    kAirHorn,
    kWhistle,
    kBell,
    kLaser,
    kLaugh = 16,
    kCrowdLaugh,
    kCheer,
    kOoh,
    kAww,
    kBoo,
    kRimshot,
    kSadTrombone,
    kDing,
    kBuzzer,
    kTaDa,
    kSlideWhistle,
    kDrumRoll,
    kSting,
    kSiren,
    kBoing,
  };

  SfxBank();

  /** (Re)synthesises the built-in sounds when the sample rate changed. */
  void prepare(float sampleRate);

  /** Stores a sound (any channel count / rate) in a custom slot 8..15, converted to stereo at the engine rate. */
  bool loadPcm(int slot, const float* interleaved, int frames, int channels, int sourceRate);

  bool hasSample(int slot) const;

  /** Length of the sound in a slot in frames at the engine rate, 0 when the slot is empty. */
  int sampleFrames(int slot) const;

  void trigger(int slot, float gain);
  void stopAll();

  /** Audio thread. Overwrites out[0 .. 2*frames) with the sum of all playing voices. */
  void render(float* stereoOut, int frames);

 private:
  struct Sample {
    std::vector<float> data;  // stereo interleaved
    int frames = 0;
  };
  struct Voice {
    const Sample* sample = nullptr;
    int pos = 0;
    float gain = 0.0f;
  };
  struct Command {
    int32_t slot;
    float gain;
  };

  bool storeStereo(int slot, std::vector<float>&& stereo);

  std::atomic<const Sample*> slots_[kSlots];
  std::vector<std::unique_ptr<Sample>> owned_;  // keeps replaced samples alive for the audio thread
  std::mutex loadMutex_;
  SpscRing<Command> commands_;
  std::atomic<bool> stopRequested_{false};
  Voice voices_[kVoices];
  int nextVoice_ = 0;
  float sampleRate_ = 0.0f;
};

}  // namespace cl
