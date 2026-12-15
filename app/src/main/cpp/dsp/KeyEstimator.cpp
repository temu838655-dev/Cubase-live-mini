#include "dsp/KeyEstimator.h"

#include <cmath>

namespace cl {

namespace {
// Temperley (2005) profiles: they cope better than Krumhansl-Schmuckler with the strong fifths and
// thirds that the overtones of real instruments add.
constexpr float kMajorProfile[12] = {5.0f, 2.0f, 3.5f, 2.0f, 4.5f, 4.0f, 2.0f, 4.5f, 2.0f, 3.5f, 1.5f, 4.0f};
constexpr float kMinorProfile[12] = {5.0f, 2.0f, 3.5f, 4.5f, 2.0f, 4.0f, 2.0f, 4.5f, 3.5f, 2.0f, 1.5f, 4.0f};
constexpr float kBassWeight = 0.5f;
constexpr float kMinScore = 0.40f;

float correlate(const float* hist, const float* profile, int root) {
  float meanH = 0.0f, meanP = 0.0f;
  for (int i = 0; i < 12; ++i) {
    meanH += hist[i];
    meanP += profile[i];
  }
  meanH /= 12.0f;
  meanP /= 12.0f;
  float num = 0.0f, dh = 0.0f, dp = 0.0f;
  for (int i = 0; i < 12; ++i) {
    const float h = hist[i] - meanH;
    const float p = profile[(i - root + 12) % 12] - meanP;
    num += h * p;
    dh += h * h;
    dp += p * p;
  }
  const float den = std::sqrt(dh * dp);
  return den > 1e-12f ? num / den : 0.0f;
}
}  // namespace

void KeyEstimator::reset() {
  for (float& v : hist_) v = 0.0f;
  for (float& v : bass_) v = 0.0f;
}

void KeyEstimator::addPitch(float midi, float weight) {
  if (!(weight > 0.0f) || !std::isfinite(midi)) return;
  const float fl = std::floor(midi);
  const float frac = midi - fl;
  int lo = static_cast<int>(fl) % 12;
  if (lo < 0) lo += 12;
  const int hi = (lo + 1) % 12;
  hist_[lo] += weight * (1.0f - frac);
  hist_[hi] += weight * frac;
}

void KeyEstimator::addChroma(const float* chroma12, float weight) {
  for (int i = 0; i < 12; ++i) hist_[i] += chroma12[i] * weight;
}

void KeyEstimator::addBass(const float* bass12, float weight) {
  for (int i = 0; i < 12; ++i) bass_[i] += bass12[i] * weight;
}

void KeyEstimator::decay(float factor) {
  for (float& v : hist_) v *= factor;
  for (float& v : bass_) v *= factor;
}

KeyEstimator::Result KeyEstimator::estimate(float minMass) const {
  Result r;
  float total = 0.0f;
  for (float v : hist_) total += v;
  r.mass = total;
  if (total <= 1e-9f) return r;

  float bassTotal = 0.0f;
  for (float v : bass_) bassTotal += v;
  const bool useBass = bassTotal > 1e-6f;
  const float norm = useBass ? 1.0f / (1.0f + kBassWeight) : 1.0f;

  float best = -2.0f;
  for (int root = 0; root < 12; ++root) {
    float maj = correlate(hist_, kMajorProfile, root);
    if (useBass) maj = (maj + kBassWeight * correlate(bass_, kMajorProfile, root)) * norm;
    if (maj > best) {
      best = maj;
      r.root = root;
      r.minor = false;
    }
    float min = correlate(hist_, kMinorProfile, root);
    if (useBass) min = (min + kBassWeight * correlate(bass_, kMinorProfile, root)) * norm;
    if (min > best) {
      best = min;
      r.root = root;
      r.minor = true;
    }
  }
  r.score = best;
  r.valid = total >= minMass && best > kMinScore;
  return r;
}

const char* keyName(int root, bool minor) {
  static const char* const kMajorNames[12] = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
  static const char* const kMinorNames[12] = {"Cm", "C#m", "Dm", "D#m", "Em", "Fm", "F#m", "Gm", "G#m", "Am", "A#m", "Bm"};
  const int r = ((root % 12) + 12) % 12;
  return minor ? kMinorNames[r] : kMajorNames[r];
}

}  // namespace cl
