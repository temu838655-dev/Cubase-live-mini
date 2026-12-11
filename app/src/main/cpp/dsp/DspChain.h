#pragma once

#include <atomic>
#include <memory>

#include "dsp/DspProcessor.h"

namespace cl {

/**
 * Fixed-order mono insert rack, like the Insert section of a Cubase channel strip.
 * Slot order is the processing order. An empty slot is skipped, so modules can be added later
 * (EQ, Auto-Tune) without touching the engine.
 */
enum SlotId : int {
  kSlotGate = 0,
  kSlotCompressor,
  kSlotEq,
  kSlotTuner,
  kSlotCount
};

class DspChain {
 public:
  void prepare(float sampleRate, int maxBlockFrames);

  /** Installs a processor into an empty or occupied slot. Call only while audio is stopped. */
  bool install(int slot, std::unique_ptr<DspProcessor> processor);

  DspProcessor* get(int slot) const;

  void setEnabled(int slot, bool enabled);
  bool isEnabled(int slot) const;

  bool setParam(int slot, int paramId, float value);
  float getParam(int slot, int paramId) const;

  /** Audio thread. Runs every enabled processor in slot order, in place. */
  void process(float* samples, int numFrames);

  int latencySamples() const;

 private:
  struct Slot {
    std::unique_ptr<DspProcessor> processor;
    std::atomic<bool> enabled{true};
    bool lastEnabled = true;  // audio thread only
  };
  Slot slots_[kSlotCount];
};

}  // namespace cl
