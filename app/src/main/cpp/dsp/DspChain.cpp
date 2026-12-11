#include "dsp/DspChain.h"

namespace cl {

void DspChain::prepare(float sampleRate, int maxBlockFrames) {
  for (auto& s : slots_) {
    if (s.processor) s.processor->prepare(sampleRate, maxBlockFrames);
    s.lastEnabled = s.enabled.load(std::memory_order_relaxed);
  }
}

bool DspChain::install(int slot, std::unique_ptr<DspProcessor> processor) {
  if (slot < 0 || slot >= kSlotCount) return false;
  slots_[slot].processor = std::move(processor);
  return true;
}

DspProcessor* DspChain::get(int slot) const {
  if (slot < 0 || slot >= kSlotCount) return nullptr;
  return slots_[slot].processor.get();
}

void DspChain::setEnabled(int slot, bool enabled) {
  if (slot < 0 || slot >= kSlotCount) return;
  slots_[slot].enabled.store(enabled, std::memory_order_relaxed);
}

bool DspChain::isEnabled(int slot) const {
  if (slot < 0 || slot >= kSlotCount) return false;
  return slots_[slot].enabled.load(std::memory_order_relaxed);
}

bool DspChain::setParam(int slot, int paramId, float value) {
  DspProcessor* p = get(slot);
  return p != nullptr && p->setParam(paramId, value);
}

float DspChain::getParam(int slot, int paramId) const {
  const DspProcessor* p = get(slot);
  return p != nullptr ? p->getParam(paramId) : 0.0f;
}

void DspChain::process(float* samples, int numFrames) {
  for (auto& s : slots_) {
    if (!s.processor) continue;
    const bool enabled = s.enabled.load(std::memory_order_relaxed);
    if (enabled != s.lastEnabled) {
      // Re-enabling starts from a clean state instead of a stale envelope.
      if (enabled) s.processor->reset();
      s.lastEnabled = enabled;
    }
    if (enabled) s.processor->process(samples, numFrames);
  }
}

int DspChain::latencySamples() const {
  int total = 0;
  for (const auto& s : slots_) {
    if (s.processor && s.enabled.load(std::memory_order_relaxed)) total += s.processor->latencySamples();
  }
  return total;
}

}  // namespace cl
