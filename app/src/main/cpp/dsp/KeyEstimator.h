#pragma once

namespace cl {

/**
 * Musical key from a pitch-class histogram (Krumhansl-Schmuckler profiles).
 * Used twice: once on the sung pitch, once on the backing track's chroma.
 */
class KeyEstimator {
 public:
  struct Result {
    bool valid = false;
    int root = 0;        // 0 = C ... 11 = B
    bool minor = false;
    float score = 0.0f;  // Pearson correlation with the winning profile, -1..1
    float mass = 0.0f;   // accumulated evidence (seconds of material)
  };

  void reset();

  /** Adds a (fractional) MIDI pitch, split between its two neighbouring semitones. */
  void addPitch(float midi, float weight);

  /** Adds a 12-bin chroma vector, scaled by `weight`. */
  void addChroma(const float* chroma12, float weight);

  /** Multiplies all bins; call once per analysis step for a slow memory. */
  void decay(float factor);

  /** minMass: evidence required before a result is marked valid. */
  Result estimate(float minMass) const;

 private:
  float hist_[12] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
};

const char* keyName(int root, bool minor);

}  // namespace cl
