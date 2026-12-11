#pragma once

namespace cl {

/**
 * One insert effect in the vocal chain (mono, processed in place, one block at a time).
 *
 * Threading contract:
 *  - prepare() / reset() run while the audio stream is stopped, or on the audio thread.
 *  - process() runs on the audio thread only and must not allocate, lock or block.
 *  - setParam() / getParam() may be called from any thread; implementations store parameters
 *    in atomics and read them once per block.
 */
class DspProcessor {
 public:
  virtual ~DspProcessor() = default;

  virtual void prepare(float sampleRate, int maxBlockFrames) = 0;
  virtual void reset() = 0;
  virtual void process(float* samples, int numFrames) = 0;

  /** Returns false when paramId is unknown. Values are clamped to the parameter range. */
  virtual bool setParam(int paramId, float value) = 0;
  virtual float getParam(int paramId) const = 0;

  /** Algorithmic latency added by this processor, in samples. */
  virtual int latencySamples() const { return 0; }
};

}  // namespace cl
