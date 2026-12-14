#pragma once

#include <vector>

namespace cl {

/**
 * Synthesises one live-stream pad (SfxBank slots 16..31) as interleaved stereo at sampleRate.
 * Returns an empty vector for a slot that is not a live-stream pad. Non-realtime.
 */
std::vector<float> synthLiveSfx(int slot, float sampleRate);

/** Built-in applause pad (slot 1): a dense crowd of hands, about 3.5 s, interleaved stereo. */
std::vector<float> synthApplauseSfx(float sampleRate);

}  // namespace cl
