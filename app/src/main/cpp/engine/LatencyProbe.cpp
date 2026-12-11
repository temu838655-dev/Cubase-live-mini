#include "engine/LatencyProbe.h"

#include <algorithm>
#include <cmath>

#include "dsp/Common.h"

namespace cl {
namespace probe {

void makeBurst(std::vector<float>* out, float sampleRate) {
  const int n = static_cast<int>(0.020f * sampleRate);
  out->assign(static_cast<size_t>(n), 0.0f);
  const float f0 = 1000.0f;
  const float f1 = 6000.0f;
  const float duration = static_cast<float>(n) / sampleRate;
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sampleRate;
    // Phase of a linear chirp: 2*pi*(f0*t + (f1-f0)/(2*T)*t^2)
    const float phase = 2.0f * kPi * (f0 * t + 0.5f * (f1 - f0) / duration * t * t);
    const float hann = 0.5f - 0.5f * std::cos(2.0f * kPi * static_cast<float>(i) / static_cast<float>(n - 1));
    (*out)[static_cast<size_t>(i)] = std::sin(phase) * hann;
  }
}

namespace {

struct BurstHit {
  bool valid = false;
  bool clear = false;
  int lag = 0;
  float confidence = 0.0f;
};

BurstHit findBurst(const float* capture, int captureFrames, const std::vector<float>& burst, int start,
                   int windowFrames, float sampleRate) {
  BurstHit hit;
  const int len = static_cast<int>(burst.size());
  const int maxLag = std::min(windowFrames, captureFrames - start - len);
  if (start < 0 || maxLag <= 0 || len <= 0) return hit;
  hit.valid = true;

  double burstEnergy = 0.0;
  for (float s : burst) burstEnergy += static_cast<double>(s) * s;

  // Prefix sums of squares so the window energy is O(1) per lag.
  const int span = maxLag + len;
  std::vector<double> prefix(static_cast<size_t>(span) + 1, 0.0);
  for (int i = 0; i < span; ++i) {
    const double v = capture[start + i];
    prefix[static_cast<size_t>(i) + 1] = prefix[static_cast<size_t>(i)] + v * v;
  }

  std::vector<float> ncc(static_cast<size_t>(maxLag), 0.0f);
  float best = 0.0f;
  int bestLag = 0;
  for (int lag = 0; lag < maxLag; ++lag) {
    const float* seg = capture + start + lag;
    float dot = 0.0f;
    for (int i = 0; i < len; ++i) dot += seg[i] * burst[static_cast<size_t>(i)];
    const double windowEnergy = prefix[static_cast<size_t>(lag + len)] - prefix[static_cast<size_t>(lag)];
    const double denom = std::sqrt(burstEnergy * windowEnergy) + 1e-12;
    const float v = static_cast<float>(std::fabs(static_cast<double>(dot)) / denom);
    // Ignore windows that are essentially digital silence (RMS below about -74 dBFS).
    const bool audible = windowEnergy / static_cast<double>(len) > 2.5e-8;
    ncc[static_cast<size_t>(lag)] = audible ? v : 0.0f;
    if (ncc[static_cast<size_t>(lag)] > best) {
      best = ncc[static_cast<size_t>(lag)];
      bestLag = lag;
    }
  }

  // Largest correlation outside +/-2 ms of the winner: the peak must stand out from the rest.
  const int exclusion = static_cast<int>(0.002f * sampleRate);
  float second = 0.0f;
  for (int lag = 0; lag < maxLag; ++lag) {
    if (std::abs(lag - bestLag) <= exclusion) continue;
    second = std::max(second, ncc[static_cast<size_t>(lag)]);
  }

  hit.lag = bestLag;
  hit.confidence = best;
  hit.clear = best >= 0.10f && best >= 1.4f * second;
  return hit;
}

}  // namespace

Result analyze(const float* capture, int captureFrames, const std::vector<float>& burst, const int* starts,
               int numStarts, int windowFrames, float sampleRate) {
  Result result;
  std::vector<int> lags;
  bool anyValid = false;

  for (int k = 0; k < numStarts; ++k) {
    const BurstHit hit = findBurst(capture, captureFrames, burst, starts[k], windowFrames, sampleRate);
    if (!hit.valid) continue;
    anyValid = true;
    result.confidence = std::max(result.confidence, hit.confidence);
    if (hit.clear) lags.push_back(hit.lag);
  }

  if (!anyValid) {
    result.status = 3;
    return result;
  }
  if (lags.size() < 2) {
    result.status = 1;
    return result;
  }

  std::sort(lags.begin(), lags.end());
  const int median = lags[lags.size() / 2];
  const int tolerance = static_cast<int>(0.002f * sampleRate);
  if (lags.back() - lags.front() > tolerance) {
    result.status = 2;
    result.lagFrames = static_cast<float>(median);
    result.lagMs = 1000.0f * static_cast<float>(median) / sampleRate;
    return result;
  }

  result.ok = true;
  result.status = 0;
  result.lagFrames = static_cast<float>(median);
  result.lagMs = 1000.0f * static_cast<float>(median) / sampleRate;
  return result;
}

}  // namespace probe
}  // namespace cl
