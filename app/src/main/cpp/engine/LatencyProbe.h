#pragma once

#include <vector>

namespace cl {
namespace probe {

constexpr int kNumBursts = 3;

struct Result {
  bool ok = false;
  /** 0 = ok, 1 = no usable signal heard, 2 = bursts disagree, 3 = capture too short. */
  int status = 3;
  float lagFrames = 0.0f;
  float lagMs = 0.0f;
  /** Best normalised cross-correlation among the bursts (0..1). */
  float confidence = 0.0f;
};

/** 20 ms Hann-windowed linear chirp (1 kHz -> 6 kHz). Sharp autocorrelation, survives speakers. */
void makeBurst(std::vector<float>* out, float sampleRate);

/**
 * Round-trip latency from a capture that contains the burst played at known frame positions.
 *
 * For every start position the capture is searched (matched filter, normalised) for the burst in
 * [start, start + windowFrames). The reported lag is the median over the bursts that were heard
 * clearly, and the bursts must agree within ~2 ms.
 * Runs on a worker thread: cost is windowFrames * burstLength * kNumBursts multiply-adds.
 */
Result analyze(const float* capture, int captureFrames, const std::vector<float>& burst, const int* starts,
               int numStarts, int windowFrames, float sampleRate);

}  // namespace probe
}  // namespace cl
