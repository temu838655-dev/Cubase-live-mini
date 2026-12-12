#pragma once

#include <cmath>

namespace cl {

enum ScaleType : int { kScaleChromatic = 0, kScaleMajor = 1, kScaleMinor = 2, kScaleTypeCount };

inline int pitchClass(int midi) {
  const int m = midi % 12;
  return m < 0 ? m + 12 : m;
}

inline bool inScale(int midi, int root, int scale) {
  static constexpr bool kMajor[12] = {true, false, true, false, true, true, false, true, false, true, false, true};
  static constexpr bool kMinor[12] = {true, false, true, true, false, true, false, true, true, false, true, false};
  const int rel = pitchClass(midi - root);
  switch (scale) {
    case kScaleMajor: return kMajor[rel];
    case kScaleMinor: return kMinor[rel];
    default: return true;
  }
}

/** Closest note of the scale to a (fractional) MIDI pitch. */
inline int nearestScaleNote(float midi, int root, int scale) {
  const int base = static_cast<int>(std::floor(midi + 0.5f));
  if (scale == kScaleChromatic) return base;
  int best = base;
  float bestDist = 1e9f;
  for (int k = -2; k <= 2; ++k) {
    const int c = base + k;
    if (!inScale(c, root, scale)) continue;
    const float d = std::fabs(midi - static_cast<float>(c));
    if (d < bestDist) {
      bestDist = d;
      best = c;
    }
  }
  return best;
}

/**
 * Moves `degrees` steps along the scale (+2 = a third above, +4 = a fifth above). In the chromatic
 * "scale" there are no degrees, so a major third (4) / perfect fifth (7) in semitones is used.
 */
inline int stepScale(int midi, int root, int scale, int degrees) {
  if (scale == kScaleChromatic) {
    if (degrees == 2) return midi + 4;
    if (degrees == 4) return midi + 7;
    return midi + degrees;
  }
  const int dir = degrees >= 0 ? 1 : -1;
  int left = degrees >= 0 ? degrees : -degrees;
  int m = midi;
  while (left > 0) {
    m += dir;
    if (inScale(m, root, scale)) --left;
  }
  return m;
}

inline float midiToHz(float midi) { return 440.0f * std::exp2((midi - 69.0f) / 12.0f); }
inline float hzToMidi(float hz) { return 69.0f + 12.0f * std::log2(hz / 440.0f); }

}  // namespace cl
