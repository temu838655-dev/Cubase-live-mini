#pragma once

namespace cl {

/**
 * Musical key from pitch-class histograms (Temperley profiles). A second, optional "bass"
 * histogram breaks the tie between a major key and its relative minor, which share all their notes.
 * Used on the sung pitch and on the backing track's chroma.
 */
class KeyEstimator {
 public:
  struct Result {
    bool valid = false;
    int root = 0;        // 0 = C ... 11 = B
    bool minor = false;
    float score = 0.0f;  // correlation with the winning profile, -1..1
    float mass = 0.0f;   // accumulated evidence (seconds of material)
  };

  void reset();

  /** Adds a (fractional) MIDI pitch, split between its two neighbouring semitones. */
  void addPitch(float midi, float weight);

  /** Adds a 12-bin chroma vector, scaled by `weight`. */
  void addChroma(const float* chroma12, float weight);

  /** Adds a 12-bin chroma vector of the low register (bass line), scaled by `weight`. */
  void addBass(const float* bass12, float weight);

  /** Multiplies all bins; call once per analysis step for a slow memory. */
  void decay(float factor);

  /** minMass: evidence required before a result is marked valid. */
  Result estimate(float minMass) const;

  /** Root of the major key that has the same notes (the relative major for a minor key). */
  static int relativeMajorRoot(int root, bool minor) { return minor ? (root + 3) % 12 : root; }

 private:
  float hist_[12] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
  float bass_[12] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
};

const char* keyName(int root, bool minor);

}  // namespace cl
