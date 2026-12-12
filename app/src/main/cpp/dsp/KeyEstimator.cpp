#include "dsp/KeyEstimator.h"

#include <cmath>

namespace cl {

namespace {
constexpr float kMajorProfile[12] = {6.35f, 2.23f, 3.48f, 2.33f, 4.38f, 4.09f, 2.52f, 5.19f, 2.39f, 3.66f, 2.29f, 2.88f};
constexpr float kMinorProfile[12] = {6.33f, 2.68f, 3.52f, 5.38f, 2.60f, 3.53f, 2.54f, 4.75f, 3.98f, 2.69f, 3.34f, 3.17f};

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

void KeyEstimator::decay(float factor) {
  for (float& v : hist_) v *= factor;
}

KeyEstimator::Result KeyEstimator::estimate(float minMass) const {
  Result r;
  float total = 0.0f;
  for (float v : hist_) total += v;
  r.mass = total;
  if (total <= 1e-9f) return r;

  float best = -2.0f;
  for (int root = 0; root < 12; ++root) {
    const float maj = correlate(hist_, kMajorProfile, root);
    if (maj > best) {
      best = maj;
      r.root = root;
      r.minor = false;
    }
    const float min = correlate(hist_, kMinorProfile, root);
    if (min > best) {
      best = min;
      r.root = root;
      r.minor = true;
    }
  }
  r.score = best;
  r.valid = total >= minMass && best > 0.0f;
  return r;
}

const char* keyName(int root, bool minor) {
  static const char* const kMajorNames[12] = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
  static const char* const kMinorNames[12] = {"Cm", "C#m", "Dm", "D#m", "Em", "Fm", "F#m", "Gm", "G#m", "Am", "A#m", "Bm"};
  const int r = ((root % 12) + 12) % 12;
  return minor ? kMinorNames[r] : kMajorNames[r];
}

}  // namespace cl
