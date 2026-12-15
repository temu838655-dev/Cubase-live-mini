// Host-side tests for the vocal DSP blocks: EQ, pitch tracking, pitch shifting, Auto-Tune, key
// detection, harmony and reverb. Plain C++17, no framework.

#include <algorithm>
#include <chrono>
#include <cmath>
#include <complex>
#include <cstdio>
#include <random>
#include <vector>

#include "dsp/ChromaAnalyzer.h"
#include "dsp/Eq.h"
#include "dsp/Fft.h"
#include "dsp/Harmony.h"
#include "dsp/InputAgc.h"
#include "dsp/KeyEstimator.h"
#include "dsp/PitchDetector.h"
#include "dsp/PitchShifter.h"
#include "dsp/Reverb.h"
#include "dsp/Scale.h"
#include "dsp/Tuner.h"
#include "engine/EngineCore.h"

namespace {

int g_checks = 0;
int g_failures = 0;

#define CHECK(cond)                                                          \
  do {                                                                       \
    ++g_checks;                                                              \
    if (!(cond)) {                                                           \
      ++g_failures;                                                          \
      std::fprintf(stderr, "  FAIL %s:%d  %s\n", __FILE__, __LINE__, #cond); \
    }                                                                        \
  } while (0)

#define CHECK_NEAR(a, b, tol)                                                                             \
  do {                                                                                                    \
    ++g_checks;                                                                                           \
    const double va = static_cast<double>(a);                                                             \
    const double vb = static_cast<double>(b);                                                             \
    if (!(std::fabs(va - vb) <= static_cast<double>(tol))) {                                              \
      ++g_failures;                                                                                       \
      std::fprintf(stderr, "  FAIL %s:%d  %s=%g  %s=%g  (tol %g)\n", __FILE__, __LINE__, #a, va, #b, vb, \
                   static_cast<double>(tol));                                                             \
    }                                                                                                     \
  } while (0)

constexpr float kSr = 48000.0f;
constexpr double kTwoPi = 6.283185307179586;

std::vector<float> sine(double hz, float amp, int frames, double phase = 0.0) {
  std::vector<float> v(static_cast<size_t>(frames));
  for (int i = 0; i < frames; ++i) v[static_cast<size_t>(i)] = amp * static_cast<float>(std::sin(kTwoPi * hz * i / kSr + phase));
  return v;
}

/** Sung-vowel-like tone: fundamental plus a few harmonics with a falling spectrum. */
std::vector<float> voice(double hz, float amp, int frames, double vibratoCents = 0.0, double vibratoHz = 5.5) {
  std::vector<float> v(static_cast<size_t>(frames));
  double phase = 0.0;
  for (int i = 0; i < frames; ++i) {
    const double t = i / static_cast<double>(kSr);
    const double f = hz * std::pow(2.0, vibratoCents / 1200.0 * std::sin(kTwoPi * vibratoHz * t));
    phase += kTwoPi * f / kSr;
    double s = 0.0;
    for (int h = 1; h <= 6; ++h) s += std::sin(h * phase) / h;
    v[static_cast<size_t>(i)] = amp * static_cast<float>(s / 1.6);
  }
  return v;
}

float rms(const std::vector<float>& v, size_t from, size_t to) {
  double e = 0.0;
  for (size_t i = from; i < to; ++i) e += static_cast<double>(v[i]) * v[i];
  return static_cast<float>(std::sqrt(e / static_cast<double>(to - from)));
}

/** Magnitude (peak amplitude) of a single frequency in a stretch of samples, via a Goertzel-style sum. */
double toneLevel(const std::vector<float>& v, size_t from, size_t to, double hz) {
  double re = 0.0, im = 0.0;
  for (size_t i = from; i < to; ++i) {
    const double a = kTwoPi * hz * static_cast<double>(i) / kSr;
    re += v[i] * std::cos(a);
    im += v[i] * std::sin(a);
  }
  return 2.0 * std::sqrt(re * re + im * im) / static_cast<double>(to - from);
}

/** Frequency estimated from rising zero crossings (fine for a clean tone). */
double zeroCrossHz(const std::vector<float>& v, size_t from, size_t to) {
  int count = 0;
  double first = -1.0, last = -1.0;
  for (size_t i = from + 1; i < to; ++i) {
    if (v[i - 1] <= 0.0f && v[i] > 0.0f) {
      const double frac = -static_cast<double>(v[i - 1]) / (static_cast<double>(v[i]) - static_cast<double>(v[i - 1]));
      const double pos = static_cast<double>(i - 1) + frac;
      if (first < 0.0) first = pos;
      last = pos;
      ++count;
    }
  }
  return count < 2 ? 0.0 : (count - 1) * kSr / (last - first);
}

void testScale() {
  std::puts("Scale");
  using namespace cl;
  CHECK(inScale(60, 0, kScaleMajor));
  CHECK(!inScale(61, 0, kScaleMajor));
  CHECK(inScale(69, 9, kScaleMinor));    // A in A minor
  CHECK(inScale(72, 9, kScaleMinor));    // C in A minor
  CHECK(!inScale(73, 9, kScaleMinor));   // C# not in A minor
  CHECK(inScale(61, 0, kScaleChromatic));

  CHECK(nearestScaleNote(60.4f, 0, kScaleMajor) == 60);
  CHECK(nearestScaleNote(61.0f, 0, kScaleMajor) == 60 || nearestScaleNote(61.0f, 0, kScaleMajor) == 62);
  CHECK(nearestScaleNote(61.4f, 0, kScaleMajor) == 62);
  CHECK(nearestScaleNote(60.6f, 0, kScaleChromatic) == 61);
  CHECK(nearestScaleNote(-0.2f, 0, kScaleMajor) == 0);

  // Thirds and fifths in C major and A minor.
  CHECK(stepScale(60, 0, kScaleMajor, 2) == 64);  // C -> E
  CHECK(stepScale(62, 0, kScaleMajor, 2) == 65);  // D -> F
  CHECK(stepScale(60, 0, kScaleMajor, 4) == 67);  // C -> G
  CHECK(stepScale(71, 0, kScaleMajor, 4) == 77);  // B -> F
  CHECK(stepScale(69, 9, kScaleMinor, 2) == 72);  // A -> C
  CHECK(stepScale(60, 0, kScaleChromatic, 2) == 64);
  CHECK(stepScale(60, 0, kScaleChromatic, 4) == 67);
  CHECK(stepScale(64, 0, kScaleMajor, -2) == 60);

  CHECK_NEAR(hzToMidi(440.0f), 69.0f, 1e-4f);
  CHECK_NEAR(midiToHz(60.0f), 261.6256f, 1e-2f);
}

void testFft() {
  std::puts("FFT");
  const int n = 256;
  cl::Fft fft(n);
  std::vector<float> re(n), im(n, 0.0f);
  std::mt19937 rng(7);
  std::uniform_real_distribution<float> d(-1.0f, 1.0f);
  for (float& v : re) v = d(rng);
  const std::vector<float> input = re;
  fft.forward(re.data(), im.data());
  double worst = 0.0;
  for (int k = 0; k < n; k += 17) {
    std::complex<double> sum(0, 0);
    for (int t = 0; t < n; ++t) sum += static_cast<double>(input[static_cast<size_t>(t)]) * std::polar(1.0, -kTwoPi * k * t / n);
    worst = std::max(worst, std::abs(sum - std::complex<double>(re[static_cast<size_t>(k)], im[static_cast<size_t>(k)])));
  }
  CHECK(worst < 1e-3);
}

void testEq() {
  std::puts("Parametric EQ");
  cl::ParametricEq eq;
  eq.prepare(kSr, 512);

  auto gainAt = [&](double hz) {
    eq.reset();
    std::vector<float> x = sine(hz, 0.1f, 24000);
    for (size_t i = 0; i < x.size(); i += 256) eq.process(x.data() + i, static_cast<int>(std::min<size_t>(256, x.size() - i)));
    return 20.0 * std::log10(toneLevel(x, 12000, 24000, hz) / 0.1);
  };

  // Flat by default.
  CHECK_NEAR(gainAt(1000.0), 0.0, 0.05);

  // Mid bell +9 dB at 1 kHz.
  eq.setParam(2 * 3 + cl::ParametricEq::kFreq, 1000.0f);
  eq.setParam(2 * 3 + cl::ParametricEq::kGainDb, 9.0f);
  eq.setParam(2 * 3 + cl::ParametricEq::kQ, 1.0f);
  CHECK_NEAR(gainAt(1000.0), 9.0, 0.3);
  CHECK(gainAt(100.0) < 0.6);
  CHECK(gainAt(10000.0) < 0.6);

  // Low shelf -12 dB at 150 Hz, high shelf +6 dB at 6 kHz.
  eq.setParam(2 * 3 + cl::ParametricEq::kGainDb, 0.0f);
  eq.setParam(0 * 3 + cl::ParametricEq::kFreq, 150.0f);
  eq.setParam(0 * 3 + cl::ParametricEq::kGainDb, -12.0f);
  eq.setParam(4 * 3 + cl::ParametricEq::kFreq, 6000.0f);
  eq.setParam(4 * 3 + cl::ParametricEq::kGainDb, 6.0f);
  CHECK_NEAR(gainAt(30.0), -12.0, 0.8);
  CHECK_NEAR(gainAt(1000.0), 0.0, 0.8);
  CHECK_NEAR(gainAt(15000.0), 6.0, 0.8);

  // Clamping and unknown ids.
  CHECK(!eq.setParam(99, 1.0f));
  eq.setParam(1 * 3 + cl::ParametricEq::kGainDb, 99.0f);
  CHECK_NEAR(eq.getParam(1 * 3 + cl::ParametricEq::kGainDb), 18.0f, 1e-6f);
  eq.setParam(1 * 3 + cl::ParametricEq::kFreq, 1.0f);
  CHECK_NEAR(eq.getParam(1 * 3 + cl::ParametricEq::kFreq), 20.0f, 1e-6f);

  // Extreme settings stay stable.
  for (int b = 0; b < 5; ++b) {
    eq.setParam(b * 3 + cl::ParametricEq::kGainDb, 18.0f);
    eq.setParam(b * 3 + cl::ParametricEq::kQ, 8.0f);
  }
  std::vector<float> noise(48000);
  std::mt19937 rng(3);
  std::uniform_real_distribution<float> d(-0.1f, 0.1f);
  for (float& v : noise) v = d(rng);
  for (size_t i = 0; i + 256 <= noise.size(); i += 256) eq.process(noise.data() + i, 256);
  bool finite = true;
  for (float v : noise) finite = finite && std::isfinite(v);
  CHECK(finite);
}

void testPitchDetector() {
  std::puts("Pitch detector (YIN)");
  auto estimate = [&](const std::vector<float>& x, float* clarity = nullptr) {
    cl::PitchDetector det;
    det.prepare(kSr);
    cl::PitchDetector::Result last;
    for (size_t i = 0; i + 192 <= x.size(); i += 192) {
      if (det.push(x.data() + i, 192)) last = det.result();
    }
    if (clarity != nullptr) *clarity = last.clarity;
    return last;
  };

  for (double hz : {100.0, 130.81, 220.0, 440.0, 659.26, 880.0}) {
    const auto r = estimate(sine(hz, 0.3f, 48000));
    CHECK(r.voiced);
    CHECK_NEAR(r.f0Hz, hz, hz * 0.004);
  }
  for (double hz : {98.0, 196.0, 329.63, 523.25}) {
    const auto r = estimate(voice(hz, 0.3f, 48000));
    CHECK(r.voiced);
    CHECK_NEAR(r.f0Hz, hz, hz * 0.005);
  }

  // Noise, silence and a quiet hum are not voiced.
  std::vector<float> noise(48000);
  std::mt19937 rng(11);
  std::uniform_real_distribution<float> d(-0.3f, 0.3f);
  for (float& v : noise) v = d(rng);
  CHECK(!estimate(noise).voiced);
  CHECK(!estimate(std::vector<float>(48000, 0.0f)).voiced);
  CHECK(!estimate(sine(220.0, 0.0005f, 48000)).voiced);

  // DC offset does not matter; a tone in noise (about 14 dB SNR) is still found.
  std::vector<float> offset = sine(220.0, 0.2f, 48000);
  for (float& v : offset) v += 0.3f;
  CHECK_NEAR(estimate(offset).f0Hz, 220.0, 1.5);
  std::vector<float> noisy = voice(220.0, 0.3f, 48000);
  std::uniform_real_distribution<float> small(-0.05f, 0.05f);
  for (float& v : noisy) v += small(rng);
  const auto rn = estimate(noisy);
  CHECK(rn.voiced);
  CHECK_NEAR(rn.f0Hz, 220.0, 2.0);

  // Vibrato of +-50 cents: the estimate stays inside that band.
  {
    const std::vector<float> x = voice(262.0, 0.3f, 96000, 50.0);
    cl::PitchDetector det;
    det.prepare(kSr);
    double lo = 1e9, hi = 0.0;
    for (size_t i = 0; i + 192 <= x.size(); i += 192) {
      if (det.push(x.data() + i, 192) && i > 24000 && det.result().voiced) {
        lo = std::min<double>(lo, det.result().f0Hz);
        hi = std::max<double>(hi, det.result().f0Hz);
      }
    }
    CHECK(lo > 262.0 * std::pow(2.0, -60.0 / 1200.0));
    CHECK(hi < 262.0 * std::pow(2.0, 60.0 / 1200.0));
    CHECK(hi - lo > 5.0);  // the vibrato is actually tracked
  }

  // Low-end hop (20 ms) still finds the pitch.
  {
    cl::PitchDetector det;
    det.prepare(kSr);
    det.setHopMs(20.0f);
    const std::vector<float> x = sine(330.0, 0.3f, 48000);
    cl::PitchDetector::Result last;
    for (size_t i = 0; i + 192 <= x.size(); i += 192) {
      if (det.push(x.data() + i, 192)) last = det.result();
    }
    CHECK_NEAR(last.f0Hz, 330.0, 1.5);
  }
}

void testPitchShifter() {
  std::puts("Pitch shifter");
  struct Case {
    double hz, ratio;
  };
  for (Case c : {Case{220.0, 1.5}, Case{220.0, 1.2599}, Case{330.0, 0.75}, Case{150.0, 1.1}, Case{440.0, 0.9439}}) {
    cl::PitchShifter sh;
    sh.prepare(kSr);
    sh.setPeriod(static_cast<float>(kSr / c.hz));
    const std::vector<float> x = voice(c.hz, 0.3f, 48000);
    std::vector<float> y(x.size());
    for (size_t i = 0; i < x.size(); ++i) y[i] = sh.process(x[i], static_cast<float>(c.ratio));
    const double want = c.hz * c.ratio;
    const double got = zeroCrossHz(y, 12000, 36000);
    std::printf("  %.1f Hz x %.4f -> %.2f Hz (want %.2f)\n", c.hz, c.ratio, got, want);
    CHECK_NEAR(got, want, want * 0.02);
    // The shifted tone carries most of the energy at the new fundamental.
    const double fund = toneLevel(y, 12000, 36000, want);
    const double orig = toneLevel(y, 12000, 36000, c.hz);
    CHECK(fund > 0.12);
    CHECK(fund > orig * 2.0);
  }

  // Ratio 1 behaves as a clean delay: no comb filtering, steady level, original frequency.
  for (double hz : {110.0, 220.0, 440.0, 880.0}) {
    cl::PitchShifter sh;
    sh.prepare(kSr);
    sh.setPeriod(static_cast<float>(kSr / hz));
    const std::vector<float> x = sine(hz, 0.5f, 48000);
    std::vector<float> y(x.size());
    for (size_t i = 0; i < x.size(); ++i) y[i] = sh.process(x[i], 1.0f);
    CHECK_NEAR(toneLevel(y, 12000, 36000, hz), 0.5, 0.02);
    CHECK_NEAR(zeroCrossHz(y, 12000, 36000), hz, hz * 0.002);
  }

  // Slightly detuned (+0.4 semitones): level stays constant over time, no beating or phasing.
  {
    const double hz = 220.0;
    const double ratio = std::pow(2.0, 0.4 / 12.0);
    cl::PitchShifter sh;
    sh.prepare(kSr);
    sh.setPeriod(static_cast<float>(kSr / hz));
    const std::vector<float> x = voice(hz, 0.4f, 96000);
    std::vector<float> y(x.size());
    for (size_t i = 0; i < x.size(); ++i) y[i] = sh.process(x[i], static_cast<float>(ratio));
    float lo = 10.0f, hi = 0.0f;
    for (size_t at = 12000; at + 2400 <= y.size(); at += 2400) {
      const float r = rms(y, at, at + 2400);
      lo = std::min(lo, r);
      hi = std::max(hi, r);
    }
    std::printf("  detuned level range %.3f..%.3f\n", lo, hi);
    CHECK(hi / lo < 1.12f);
    bool finite = true;
    for (float v : y) finite = finite && std::isfinite(v) && std::fabs(v) < 2.0f;
    CHECK(finite);
  }

  // Wild inputs never blow up.
  {
    cl::PitchShifter sh;
    sh.prepare(kSr);
    std::mt19937 rng(5);
    std::uniform_real_distribution<float> d(-1.0f, 1.0f);
    bool ok = true;
    for (int i = 0; i < 200000; ++i) {
      if (i % 5000 == 0) sh.setPeriod(20.0f + static_cast<float>(rng() % 700));
      const float r = 0.5f + 1.1f * (0.5f + 0.5f * std::sin(i * 0.0003f));
      const float y = sh.process(d(rng), r);
      ok = ok && std::isfinite(y) && std::fabs(y) < 4.0f;
    }
    CHECK(ok);
  }
}

/** Runs the tuner like the engine would and returns the processed signal. */
std::vector<float> runTuner(cl::Tuner& t, const std::vector<float>& in, int block = 192) {
  std::vector<float> out = in;
  for (size_t i = 0; i < out.size(); i += static_cast<size_t>(block)) {
    t.process(out.data() + i, static_cast<int>(std::min<size_t>(static_cast<size_t>(block), out.size() - i)));
  }
  return out;
}

double measureHz(const std::vector<float>& y, size_t from, size_t to) {
  cl::PitchDetector det;
  det.prepare(kSr);
  std::vector<double> est;
  for (size_t i = 0; i + 192 <= y.size(); i += 192) {
    if (det.push(y.data() + i, 192) && i >= from && i + 192 <= to && det.result().voiced) est.push_back(det.result().f0Hz);
  }
  if (est.empty()) return 0.0;
  std::sort(est.begin(), est.end());
  return est[est.size() / 2];
}

void testTuner() {
  std::puts("Tuner / Auto-Tune");
  // 450 Hz is 39 cents sharp of A4 = 440 Hz; C major contains A.
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kKeyRoot, 0);
    t.setParam(cl::Tuner::kScale, cl::kScaleMajor);
    t.setParam(cl::Tuner::kRetuneMs, 0);
    t.setParam(cl::Tuner::kCorrect, 1);
    const auto y = runTuner(t, voice(450.0, 0.3f, 96000));
    const double hz = measureHz(y, 48000, 96000);
    std::printf("  450 Hz -> %.2f Hz (A4 = 440)\n", hz);
    CHECK_NEAR(hz, 440.0, 2.5);
    CHECK_NEAR(t.targetMidi(), 69.0, 0.01);
    CHECK_NEAR(t.detectedMidi(), cl::hzToMidi(450.0f), 0.1);
  }

  // Off: signal passes through untouched in level and pitch.
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kCorrect, 0);
    const std::vector<float> x = voice(450.0, 0.3f, 48000);
    const auto y = runTuner(t, x);
    CHECK(y == x);
  }

  // Out-of-scale note goes to the nearest scale note: 277.2 Hz is C#4 -> C major picks C4 or D4.
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kKeyRoot, 0);
    t.setParam(cl::Tuner::kScale, cl::kScaleMajor);
    t.setParam(cl::Tuner::kRetuneMs, 0);
    t.setParam(cl::Tuner::kCorrect, 1);
    const auto y = runTuner(t, voice(280.0, 0.3f, 96000));  // slightly above C#4, closer to D4
    const double hz = measureHz(y, 48000, 96000);
    CHECK_NEAR(hz, 293.66, 3.0);
  }

  // Chromatic scale only fixes the cents.
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kScale, cl::kScaleChromatic);
    t.setParam(cl::Tuner::kRetuneMs, 0);
    t.setParam(cl::Tuner::kCorrect, 1);
    const auto y = runTuner(t, voice(270.0, 0.3f, 96000));  // C4 = 261.63, C#4 = 277.18: 270 is ~ midway
    const double hz = measureHz(y, 48000, 96000);
    const bool nearNote = std::fabs(hz - 261.63) < 4.0 || std::fabs(hz - 277.18) < 4.0;
    CHECK(nearNote);
  }

  // Amount 0.5 corrects half-way (in semitones).
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kRetuneMs, 0);
    t.setParam(cl::Tuner::kAmount, 0.5f);
    t.setParam(cl::Tuner::kCorrect, 1);
    const auto y = runTuner(t, voice(450.0, 0.3f, 96000));
    const double hz = measureHz(y, 48000, 96000);
    const double want = 440.0 * std::pow(2.0, 0.5 * 39.0 / 1200.0);  // half of the 39 cents error removed
    const double wantHz = 450.0 * std::pow(2.0, -0.5 * 38.9 / 1200.0);
    CHECK_NEAR(hz, wantHz, 3.0);
    (void)want;
  }

  // Slow retune speed moves the pitch gradually, hard tune immediately.
  {
    auto lag = [&](float retuneMs) {
      cl::Tuner t;
      t.prepare(kSr, 512);
      t.setParam(cl::Tuner::kRetuneMs, retuneMs);
      t.setParam(cl::Tuner::kCorrect, 1);
      t.setParam(cl::Tuner::kKeyRoot, 0);
      const auto y = runTuner(t, voice(452.0, 0.3f, 48000));
      return measureHz(y, 14400, 16800);  // 300..350 ms in
    };
    const double fast = lag(0.0f);
    const double slow = lag(400.0f);
    std::printf("  retune 0 ms -> %.1f Hz, 400 ms -> %.1f Hz at 0.3 s (input 452)\n", fast, slow);
    CHECK(fast < slow);
    CHECK(slow > 445.0);
  }

  // Silence / noise: no target, readouts say unvoiced, output stays silent.
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kCorrect, 1);
    const auto y = runTuner(t, std::vector<float>(24000, 0.0f));
    CHECK(rms(y, 0, y.size()) < 1e-6f);
    CHECK(t.detectedMidi() < 0.0f);
    CHECK(t.targetMidi() < 0.0f);
  }

  // Dry input stays available for the harmony.
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kCorrect, 1);
    std::vector<float> x = voice(450.0, 0.3f, 192);
    const std::vector<float> original = x;
    t.process(x.data(), 192);
    bool same = true;
    for (int i = 0; i < 192; ++i) same = same && t.dryInput()[i] == original[static_cast<size_t>(i)];
    CHECK(same);
  }

  // Parameter ranges.
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    CHECK(t.setParam(cl::Tuner::kKeyRoot, 14.0f));
    CHECK_NEAR(t.getParam(cl::Tuner::kKeyRoot), 11.0f, 1e-6f);
    CHECK(t.setParam(cl::Tuner::kRetuneMs, -5.0f));
    CHECK_NEAR(t.getParam(cl::Tuner::kRetuneMs), 0.0f, 1e-6f);
    CHECK(!t.setParam(77, 1.0f));
  }
}

void testKeyEstimator() {
  std::puts("Key estimation");
  using cl::KeyEstimator;
  // C major scale content.
  {
    KeyEstimator k;
    for (int rep = 0; rep < 8; ++rep) {
      for (int n : {60, 62, 64, 65, 67, 69, 71, 72, 60, 64, 67, 67, 64, 60}) k.addPitch(static_cast<float>(n), 0.4f);
    }
    const auto r = k.estimate(2.0f);
    CHECK(r.valid);
    CHECK(r.root == 0 && !r.minor);
    CHECK(r.score > 0.7f);
  }
  // A minor melody: A C E A, G, F, E.
  {
    KeyEstimator k;
    for (int rep = 0; rep < 8; ++rep) {
      for (int n : {69, 72, 76, 69, 67, 65, 64, 64, 69, 69, 68, 69, 72, 71, 69}) k.addPitch(static_cast<float>(n), 0.4f);
    }
    const auto r = k.estimate(2.0f);
    CHECK(r.valid);
    CHECK(r.root == 9 && r.minor);
  }
  // Transposition: D major gets root 2.
  {
    KeyEstimator k;
    for (int rep = 0; rep < 8; ++rep) {
      for (int n : {62, 64, 66, 67, 69, 71, 73, 74, 62, 66, 69, 69, 66, 62}) k.addPitch(static_cast<float>(n), 0.4f);
    }
    const auto r = k.estimate(2.0f);
    CHECK(r.root == 2 && !r.minor);
  }
  // Not enough evidence yet / nothing at all.
  {
    KeyEstimator k;
    CHECK(!k.estimate(1.0f).valid);
    k.addPitch(60.0f, 0.2f);
    CHECK(!k.estimate(1.0f).valid);
  }
  // Decay forgets old keys.
  {
    KeyEstimator k;
    for (int rep = 0; rep < 8; ++rep) {
      for (int n : {60, 62, 64, 65, 67, 69, 71, 72}) k.addPitch(static_cast<float>(n), 0.5f);
    }
    for (int i = 0; i < 60; ++i) k.decay(0.8f);
    for (int rep = 0; rep < 8; ++rep) {
      for (int n : {62, 64, 66, 67, 69, 71, 73, 74}) k.addPitch(static_cast<float>(n), 0.5f);
    }
    CHECK(k.estimate(1.0f).root == 2);
  }
  CHECK(std::string(cl::keyName(0, false)) == "C");
  CHECK(std::string(cl::keyName(9, true)) == "Am");
  CHECK(std::string(cl::keyName(-1, false)) == "B");

  // End to end through the tuner: a sung C major melody.
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kCorrect, 0);
    std::vector<float> song;
    const int melody[] = {60, 62, 64, 65, 67, 65, 64, 62, 60, 64, 67, 72, 71, 67, 64, 60};
    for (int rep = 0; rep < 3; ++rep) {
      for (int n : melody) {
        const auto note = voice(cl::midiToHz(static_cast<float>(n)), 0.3f, 12000, 25.0);
        song.insert(song.end(), note.begin(), note.end());
      }
    }
    runTuner(t, song);
    const auto k = t.voiceKey();
    std::printf("  sung melody key: %s score %.2f mass %.1f s\n", cl::keyName(k.root, k.minor), static_cast<double>(k.score),
                static_cast<double>(k.mass));
    CHECK(k.valid);
    CHECK(k.root == 0 && !k.minor);
    t.setParam(cl::Tuner::kResetKey, 1);
    std::vector<float> tiny(192, 0.0f);
    t.process(tiny.data(), 192);
    CHECK(!t.voiceKey().valid);
  }
}

/** Sum of sines at the given MIDI notes with a per-note decay, enough for the chroma analyser. */
std::vector<float> chord(const std::vector<int>& notes, float amp, int frames, double startPhase = 0.0) {
  std::vector<float> v(static_cast<size_t>(frames), 0.0f);
  for (int n : notes) {
    const double hz = cl::midiToHz(static_cast<float>(n));
    for (int h = 1; h <= 4; ++h) {
      if (hz * h > 3000.0) break;
      for (int i = 0; i < frames; ++i) {
        v[static_cast<size_t>(i)] += amp / static_cast<float>(h) / static_cast<float>(notes.size()) *
                                     static_cast<float>(std::sin(kTwoPi * hz * h * i / kSr + startPhase + n));
      }
    }
  }
  return v;
}

void testChromaKey() {
  std::puts("Backing track key (chroma)");
  auto detect = [&](const std::vector<std::vector<int>>& progression, int secondsEach, int reps) {
    cl::ChromaAnalyzer an;
    an.prepare(kSr);
    for (int r = 0; r < reps; ++r) {
      for (const auto& c : progression) {
        const auto audio = chord(c, 0.4f, static_cast<int>(kSr) * secondsEach);
        std::vector<float> stereo(audio.size() * 2);
        for (size_t i = 0; i < audio.size(); ++i) stereo[2 * i] = stereo[2 * i + 1] = audio[i];
        for (size_t i = 0; i < audio.size(); i += 960) an.push(stereo.data() + 2 * i, std::min<size_t>(960, audio.size() - i));
      }
    }
    return an.result();
  };

  // C major: C - F - G - C - Am.
  auto r = detect({{48, 60, 64, 67}, {53, 65, 69, 72}, {55, 67, 71, 74}, {48, 60, 64, 67}, {57, 60, 64, 69}}, 2, 2);
  std::printf("  C major progression -> %s score %.2f mass %.1f s\n", cl::keyName(r.root, r.minor), static_cast<double>(r.score),
              static_cast<double>(r.mass));
  CHECK(r.valid);
  CHECK(r.root == 0 && !r.minor);

  // A minor: Am - Dm - E - Am.
  r = detect({{45, 57, 60, 64}, {50, 62, 65, 69}, {52, 64, 68, 71}, {45, 57, 60, 64}}, 2, 3);
  std::printf("  A minor progression -> %s score %.2f\n", cl::keyName(r.root, r.minor), static_cast<double>(r.score));
  CHECK(r.valid);
  CHECK(r.root == 9 && r.minor);

  // E-flat major, transposed with the same shape: Eb - Ab - Bb - Eb - Cm.
  r = detect({{51, 63, 67, 70}, {56, 68, 72, 75}, {58, 70, 74, 77}, {51, 63, 67, 70}, {48, 63, 67, 72}}, 2, 2);
  std::printf("  Eb major progression -> %s\n", cl::keyName(r.root, r.minor));
  CHECK(r.valid);
  CHECK(r.root == 3 && !r.minor);

  // Silence never produces a result.
  {
    cl::ChromaAnalyzer an;
    an.prepare(kSr);
    std::vector<float> zero(960 * 2, 0.0f);
    for (int i = 0; i < 400; ++i) an.push(zero.data(), 960);
    CHECK(!an.result().valid);
  }

  // Also works at 44.1 kHz.
  {
    cl::ChromaAnalyzer an;
    an.prepare(44100.0f);
    std::vector<float> stereo;
    for (int rep = 0; rep < 6; ++rep) {
      for (const auto& c : std::vector<std::vector<int>>{{48, 60, 64, 67}, {55, 67, 71, 74}, {53, 65, 69, 72}}) {
        std::vector<float> mono(44100 * 2, 0.0f);
        for (int n : c) {
          const double hz = cl::midiToHz(static_cast<float>(n));
          for (size_t i = 0; i < mono.size(); ++i) mono[i] += 0.1f * static_cast<float>(std::sin(kTwoPi * hz * static_cast<double>(i) / 44100.0));
        }
        stereo.assign(mono.size() * 2, 0.0f);
        for (size_t i = 0; i < mono.size(); ++i) stereo[2 * i] = stereo[2 * i + 1] = mono[i];
        an.push(stereo.data(), mono.size());
      }
    }
    CHECK(an.result().valid);
    CHECK(an.result().root == 0 && !an.result().minor);
  }
}

void testHarmony() {
  std::puts("Harmony");
  // Lead sings D4 (293.66 Hz) in C major: third = F4, fifth = A4.
  cl::Tuner t;
  t.prepare(kSr, 512);
  t.setParam(cl::Tuner::kKeyRoot, 0);
  t.setParam(cl::Tuner::kScale, cl::kScaleMajor);
  t.setParam(cl::Tuner::kCorrect, 0);
  cl::Harmony h;
  h.prepare(kSr, 512);
  h.setParam(cl::Harmony::kEnabled, 1);
  h.setParam(cl::Harmony::kThirdLevel, 1.0f);
  h.setParam(cl::Harmony::kFifthLevel, 0.0f);

  const double lead = cl::midiToHz(62.0f);
  const std::vector<float> x = voice(lead, 0.3f, 96000);
  std::vector<float> L(x.size()), R(x.size());
  std::vector<float> buf = x;
  for (size_t i = 0; i + 192 <= x.size(); i += 192) {
    t.process(buf.data() + i, 192);
    h.process(t.dryInput(), 192, t, L.data() + i, R.data() + i);
  }
  const double third = zeroCrossHz(L, 48000, 90000);
  std::printf("  third above D4 in C major: %.2f Hz (F4 = %.2f)\n", third, cl::midiToHz(65.0f));
  CHECK_NEAR(third, cl::midiToHz(65.0f), 4.0);
  CHECK(rms(L, 60000, 90000) > 0.05f);
  CHECK(rms(L, 60000, 90000) > rms(R, 60000, 90000));  // third leans left

  // Fifth only.
  h.setParam(cl::Harmony::kThirdLevel, 0.0f);
  h.setParam(cl::Harmony::kFifthLevel, 1.0f);
  for (size_t i = 0; i + 192 <= x.size(); i += 192) {
    buf.assign(x.begin() + static_cast<long>(i), x.begin() + static_cast<long>(i) + 192);
    t.process(buf.data(), 192);
    h.process(t.dryInput(), 192, t, L.data() + i, R.data() + i);
  }
  const double fifth = zeroCrossHz(R, 60000, 90000);
  std::printf("  fifth above D4 in C major: %.2f Hz (A4 = %.2f)\n", fifth, cl::midiToHz(69.0f));
  CHECK_NEAR(fifth, cl::midiToHz(69.0f), 5.0);
  CHECK(rms(R, 60000, 90000) > rms(L, 60000, 90000));

  // Disabled: exact silence. Silent lead: harmony fades out.
  h.setParam(cl::Harmony::kEnabled, 0);
  {
    std::vector<float> a(192, 0.0f), b(192, 1.0f);
    h.process(t.dryInput(), 192, t, a.data(), b.data());
    CHECK(rms(a, 0, 192) == 0.0f && rms(b, 0, 192) == 0.0f);
  }
  h.setParam(cl::Harmony::kEnabled, 1);
  std::vector<float> silence(48000, 0.0f), a(48000), b(48000);
  for (size_t i = 0; i + 192 <= silence.size(); i += 192) {
    t.process(silence.data() + i, 192);
    h.process(t.dryInput(), 192, t, a.data() + i, b.data() + i);
  }
  CHECK(rms(a, 40000, 48000) < 1e-4f);

  // Harmony follows Auto-Tune: lead 450 Hz is corrected to A4; the third above (C5) is 523.25 Hz.
  {
    cl::Tuner t2;
    t2.prepare(kSr, 512);
    t2.setParam(cl::Tuner::kRetuneMs, 0);
    t2.setParam(cl::Tuner::kCorrect, 1);
    cl::Harmony h2;
    h2.prepare(kSr, 512);
    h2.setParam(cl::Harmony::kEnabled, 1);
    h2.setParam(cl::Harmony::kThirdLevel, 1.0f);
    h2.setParam(cl::Harmony::kFifthLevel, 0.0f);
    const std::vector<float> y = voice(450.0, 0.3f, 96000);
    std::vector<float> lo(y.size()), ro(y.size());
    std::vector<float> w = y;
    for (size_t i = 0; i + 192 <= y.size(); i += 192) {
      t2.process(w.data() + i, 192);
      h2.process(t2.dryInput(), 192, t2, lo.data() + i, ro.data() + i);
    }
    const double got = zeroCrossHz(lo, 60000, 90000);
    std::printf("  third above corrected A4: %.2f Hz (C5 = 523.25)\n", got);
    CHECK_NEAR(got, 523.25, 6.0);
  }
}

void testReverb() {
  std::puts("Reverb");
  cl::Reverb rv;
  rv.prepare(kSr);

  std::vector<float> in(48000 * 4, 0.0f), l(in.size()), r(in.size());
  in[0] = 1.0f;

  // Disabled: silence.
  rv.process(in.data(), l.data(), r.data(), 1024);
  CHECK(rms(l, 0, 1024) == 0.0f);

  rv.setParam(cl::Reverb::kEnabled, 1);
  rv.setParam(cl::Reverb::kMix, 1.0f);
  rv.setParam(cl::Reverb::kSize, 0.6f);
  rv.reset();
  for (size_t i = 0; i + 256 <= in.size(); i += 256) rv.process(in.data() + i, l.data() + i, r.data() + i, 256);
  const float early = rms(l, 2000, 14000);
  const float mid = rms(l, 48000, 60000);
  const float late = rms(l, 96000, 108000);
  std::printf("  impulse response rms: early %.2e, 1 s %.2e, 2 s %.2e\n", static_cast<double>(early), static_cast<double>(mid),
              static_cast<double>(late));
  CHECK(early > 1e-4f);
  CHECK(mid < early);
  CHECK(late < mid);
  CHECK(mid > 1e-6f);  // there is a real tail, not just early reflections
  CHECK(rms(l, 0, l.size()) > 0.0f);
  // Stereo: channels differ (decorrelated), but have similar energy.
  double diff = 0.0;
  for (size_t i = 2000; i < 14000; ++i) diff += std::fabs(static_cast<double>(l[i]) - r[i]);
  CHECK(diff > 1e-3);
  CHECK_NEAR(rms(l, 2000, 24000) / rms(r, 2000, 24000), 1.0, 0.35);

  // Bigger room rings longer; more damping darkens it.
  auto tailLevel = [&](float size, float damp) {
    cl::Reverb v;
    v.prepare(kSr);
    v.setParam(cl::Reverb::kEnabled, 1);
    v.setParam(cl::Reverb::kMix, 1.0f);
    v.setParam(cl::Reverb::kSize, size);
    v.setParam(cl::Reverb::kDamp, damp);
    std::vector<float> a(in.size()), b(in.size());
    for (size_t i = 0; i + 256 <= in.size(); i += 256) v.process(in.data() + i, a.data() + i, b.data() + i, 256);
    return rms(a, 96000, 120000);
  };
  CHECK(tailLevel(0.9f, 0.2f) > tailLevel(0.3f, 0.2f));
  CHECK(tailLevel(0.7f, 0.9f) < tailLevel(0.7f, 0.1f));

  // Stability: loud noise at max size never blows up and wet level stays moderate.
  {
    cl::Reverb v;
    v.prepare(kSr);
    v.setParam(cl::Reverb::kEnabled, 1);
    v.setParam(cl::Reverb::kMix, 1.0f);
    v.setParam(cl::Reverb::kSize, 1.0f);
    v.setParam(cl::Reverb::kDamp, 0.0f);
    std::vector<float> noise(48000 * 4), a(noise.size()), b(noise.size());
    std::mt19937 rng(9);
    std::uniform_real_distribution<float> d(-1.0f, 1.0f);
    for (float& s : noise) s = d(rng);
    for (size_t i = 0; i + 256 <= noise.size(); i += 256) v.process(noise.data() + i, a.data() + i, b.data() + i, 256);
    bool ok = true;
    float peak = 0.0f;
    for (float s : a) {
      ok = ok && std::isfinite(s);
      peak = std::max(peak, std::fabs(s));
    }
    std::printf("  max-size noise wet peak %.2f\n", static_cast<double>(peak));
    CHECK(ok);
    CHECK(peak < 3.0f);
  }

  // Calibration: white noise at 0.1 rms with default room gives a wet level in a musical range.
  {
    cl::Reverb v;
    v.prepare(kSr);
    v.setParam(cl::Reverb::kEnabled, 1);
    v.setParam(cl::Reverb::kMix, 1.0f);
    std::vector<float> noise(48000 * 3), a(noise.size()), b(noise.size());
    std::mt19937 rng(21);
    std::normal_distribution<float> d(0.0f, 0.1f);
    for (float& s : noise) s = d(rng);
    for (size_t i = 0; i + 256 <= noise.size(); i += 256) v.process(noise.data() + i, a.data() + i, b.data() + i, 256);
    const float level = rms(a, 48000, 144000);
    std::printf("  wet rms for 0.1 rms noise at mix 1.0: %.3f\n", static_cast<double>(level));
    CHECK(level > 0.03f && level < 0.2f);
  }

  // Parameter handling.
  CHECK(!rv.setParam(9, 1.0f));
  rv.setParam(cl::Reverb::kMix, 3.0f);
  CHECK_NEAR(rv.getParam(cl::Reverb::kMix), 1.0f, 1e-6f);
}

void testEngineIntegration() {
  std::puts("EngineCore with the new blocks");
  cl::EngineCore core;
  core.setMixerParam(cl::EngineCore::kAgcOn, 0.0f);
  core.prepare(kSr);
  core.chain().setEnabled(cl::kSlotGate, false);
  core.chain().setEnabled(cl::kSlotCompressor, false);

  auto run = [&](const std::vector<float>& mic, std::vector<float>* l, std::vector<float>* r) {
    std::vector<float> out(192 * 2);
    for (size_t i = 0; i + 192 <= mic.size(); i += 192) {
      core.process(mic.data() + i, out.data(), 192);
      for (int k = 0; k < 192; ++k) {
        l->push_back(out[static_cast<size_t>(k) * 2]);
        r->push_back(out[static_cast<size_t>(k) * 2 + 1]);
      }
    }
  };

  // Defaults: voice only, centred and unchanged in level.
  {
    std::vector<float> l, r;
    run(sine(220.0, 0.4f, 24000), &l, &r);
    CHECK(l == r);
    CHECK_NEAR(rms(l, 12000, 24000) * std::sqrt(2.0), 0.4, 0.01);
  }

  // EQ through the rack slot.
  {
    core.chain().setParam(cl::kSlotEq, 2 * 3 + cl::ParametricEq::kFreq, 1000.0f);
    core.chain().setParam(cl::kSlotEq, 2 * 3 + cl::ParametricEq::kGainDb, 6.0f);
    std::vector<float> l, r;
    run(sine(1000.0, 0.2f, 48000), &l, &r);
    CHECK_NEAR(toneLevel(l, 30000, 48000, 1000.0), 0.2 * 1.995, 0.02);
    core.chain().setParam(cl::kSlotEq, 2 * 3 + cl::ParametricEq::kGainDb, 0.0f);
  }

  // Reverb: switching it on adds a tail to both channels, off again removes it.
  {
    core.setFxParam(cl::EngineCore::kFxReverb, cl::Reverb::kEnabled, 1.0f);
    core.setFxParam(cl::EngineCore::kFxReverb, cl::Reverb::kMix, 0.8f);
    std::vector<float> burst(48000, 0.0f);
    for (int i = 0; i < 2400; ++i) burst[static_cast<size_t>(i)] = 0.4f * static_cast<float>(std::sin(i * 0.2));
    std::vector<float> l, r;
    run(burst, &l, &r);
    CHECK(rms(l, 12000, 24000) > 1e-4f);
    CHECK(rms(r, 12000, 24000) > 1e-4f);
    core.setFxParam(cl::EngineCore::kFxReverb, cl::Reverb::kEnabled, 0.0f);
    std::vector<float> l2, r2;
    run(std::vector<float>(24000, 0.0f), &l2, &r2);
    CHECK(rms(l2, 4000, 24000) < 1e-6f);
  }

  // Harmony: becomes audible in stereo and shows up in the record bus too.
  {
    core.chain().setParam(cl::kSlotTuner, cl::Tuner::kKeyRoot, 0);
    core.chain().setParam(cl::kSlotTuner, cl::Tuner::kScale, cl::kScaleMajor);
    core.setFxParam(cl::EngineCore::kFxHarmony, cl::Harmony::kEnabled, 1.0f);
    core.setFxParam(cl::EngineCore::kFxHarmony, cl::Harmony::kThirdLevel, 1.0f);
    core.setFxParam(cl::EngineCore::kFxHarmony, cl::Harmony::kFifthLevel, 1.0f);
    std::vector<float> l, r;
    run(voice(cl::midiToHz(62.0f), 0.3f, 96000), &l, &r);
    CHECK(rms(l, 60000, 90000) > 0.0f);
    bool differ = false;
    for (size_t i = 60000; i < 90000; ++i) differ = differ || std::fabs(l[i] - r[i]) > 1e-3f;
    CHECK(differ);
    bool finite = true;
    for (size_t i = 0; i < l.size(); ++i) finite = finite && std::isfinite(l[i]) && std::fabs(l[i]) <= 1.0f;
    CHECK(finite);
    float m[cl::EngineCore::kMeterCount];
    core.readMeters(m);
    CHECK_NEAR(m[6], 62.0f, 0.2f);   // sung pitch readout
    CHECK_NEAR(m[7], 62.0f, 0.01f);  // target note
    core.setFxParam(cl::EngineCore::kFxHarmony, cl::Harmony::kEnabled, 0.0f);
  }

  // Analysis readout: sung C major melody is recognised; backing key follows pushBacking.
  {
    std::vector<float> song;
    const int melody[] = {60, 62, 64, 65, 67, 65, 64, 62, 60, 64, 67, 72, 71, 67, 64, 60};
    for (int rep = 0; rep < 3; ++rep) {
      for (int n : melody) {
        const auto note = voice(cl::midiToHz(static_cast<float>(n)), 0.3f, 12000);
        song.insert(song.end(), note.begin(), note.end());
      }
    }
    std::vector<float> l, r;
    run(song, &l, &r);

    for (int rep = 0; rep < 4; ++rep) {
      for (const auto& c : std::vector<std::vector<int>>{{57, 69, 72, 76}, {50, 62, 65, 69}, {52, 64, 68, 71}, {57, 69, 72, 76}}) {
        const auto audio = chord(c, 0.4f, 96000);
        std::vector<float> stereo(audio.size() * 2);
        for (size_t i = 0; i < audio.size(); ++i) stereo[2 * i] = stereo[2 * i + 1] = audio[i];
        for (size_t i = 0; i < audio.size(); i += 960) core.pushBacking(stereo.data() + 2 * i, 960);
      }
    }
    float a[cl::EngineCore::kAnalysisCount];
    core.readAnalysis(a);
    std::printf("  voice key %s (valid %.0f)  backing key %s (valid %.0f)\n",
                cl::keyName(static_cast<int>(a[1]), a[2] > 0.5f), static_cast<double>(a[0]),
                cl::keyName(static_cast<int>(a[6]), a[7] > 0.5f), static_cast<double>(a[5]));
    CHECK(a[0] > 0.5f);
    CHECK(static_cast<int>(a[1]) == 0 && a[2] < 0.5f);
    CHECK(a[5] > 0.5f);
    CHECK(static_cast<int>(a[6]) == 9 && a[7] > 0.5f);
  }

  // Unknown fx ids are rejected.
  CHECK(!core.setFxParam(5, 0, 1.0f));
  CHECK(!core.setFxParam(cl::EngineCore::kFxReverb, 42, 1.0f));
}

void testCpuBudgetFullRack() {
  std::puts("CPU budget with every block on");
  cl::EngineCore core;
  core.prepare(kSr);
  core.chain().setParam(cl::kSlotEq, 1 * 3 + cl::ParametricEq::kGainDb, 4.0f);
  core.chain().setParam(cl::kSlotEq, 2 * 3 + cl::ParametricEq::kGainDb, -3.0f);
  core.chain().setParam(cl::kSlotEq, 3 * 3 + cl::ParametricEq::kGainDb, 3.0f);
  core.chain().setParam(cl::kSlotTuner, cl::Tuner::kCorrect, 1.0f);
  core.chain().setParam(cl::kSlotTuner, cl::Tuner::kRetuneMs, 30.0f);
  core.setFxParam(cl::EngineCore::kFxReverb, cl::Reverb::kEnabled, 1.0f);
  core.setFxParam(cl::EngineCore::kFxHarmony, cl::Harmony::kEnabled, 1.0f);

  const std::vector<float> mic = voice(262.0, 0.3f, 48000 * 4, 30.0);
  std::vector<float> out(192 * 2);
  const int blocks = static_cast<int>(mic.size() / 192);
  const auto t0 = std::chrono::steady_clock::now();
  for (int b = 0; b < blocks; ++b) core.process(mic.data() + static_cast<size_t>(b) * 192, out.data(), 192);
  const auto t1 = std::chrono::steady_clock::now();
  const double perBlockUs = std::chrono::duration<double, std::micro>(t1 - t0).count() / blocks;
  const double budgetUs = 192.0 / 48000.0 * 1e6;
  std::printf("  %.1f us per 192-frame block (%.2f%% of the %.0f us period)\n", perBlockUs, 100.0 * perBlockUs / budgetUs, budgetUs);
  CHECK(perBlockUs < budgetUs * 0.25);
}


// ---------------------------------------------------------------------------------------------
float peakOf(const std::vector<float>& v, size_t from, size_t to) {
  float p = 0.0f;
  for (size_t i = from; i < to && i < v.size(); ++i) p = std::max(p, std::fabs(v[i]));
  return p;
}

void runAgc(cl::InputAgc& agc, std::vector<float>* x) {
  for (size_t i = 0; i < x->size(); i += 192) {
    const int n = static_cast<int>(std::min<size_t>(192, x->size() - i));
    agc.process(x->data() + i, n);
  }
}

void testInputAgc() {
  std::puts("Input AGC");
  const size_t sec = static_cast<size_t>(kSr);

  {  // A quiet singer (peaks about -40 dBFS) is brought up to about -12 dBFS.
    cl::InputAgc agc;
    agc.configure(true, 30.0f, -12.0f);
    agc.prepare(kSr);
    std::vector<float> x = voice(262.0, 0.01f, 6 * 48000, 5.0);
    runAgc(agc, &x);
    const float late = peakOf(x, 4 * sec, 6 * sec);
    std::printf("  quiet voice: late peak %.1f dBFS, gain %.1f dB\n", static_cast<double>(cl::linToDb(late)),
                static_cast<double>(agc.gainDb()));
    CHECK(late > cl::dbToLin(-16.0f));
    CHECK(late < cl::dbToLin(-8.0f));
    CHECK(agc.gainDb() <= 30.5f);
  }
  {  // A hot mic is brought down.
    cl::InputAgc agc;
    agc.configure(true, 30.0f, -12.0f);
    agc.prepare(kSr);
    std::vector<float> x = voice(262.0, 0.8f, 5 * 48000, 5.0);
    runAgc(agc, &x);
    const float late = peakOf(x, 3 * sec, 5 * sec);
    CHECK(late < cl::dbToLin(-7.0f));
    CHECK(late > cl::dbToLin(-17.0f));
    CHECK(agc.gainDb() < 0.0f);
  }
  {  // The maximum gain is respected: a very faint voice is lifted by no more than the limit.
    cl::InputAgc agc;
    agc.configure(true, 12.0f, -12.0f);
    agc.prepare(kSr);
    std::vector<float> x = voice(262.0, 0.004f, 6 * 48000, 5.0);
    runAgc(agc, &x);
    CHECK(agc.gainDb() <= 12.5f);
    CHECK(peakOf(x, 4 * sec, 6 * sec) < cl::dbToLin(-12.0f));
  }
  {  // Room noise at -70 dBFS is never pumped up: the gain stays at or below its resting value.
    cl::InputAgc agc;
    agc.configure(true, 30.0f, -12.0f);
    agc.prepare(kSr);
    std::mt19937 rng(7);
    std::uniform_real_distribution<float> d(-1.0f, 1.0f);
    std::vector<float> x(static_cast<size_t>(20 * 48000));
    for (float& v : x) v = 0.0003f * d(rng);
    runAgc(agc, &x);
    std::printf("  noise only: gain %.1f dB\n", static_cast<double>(agc.gainDb()));
    CHECK(agc.gainDb() <= 6.5f);
    CHECK(peakOf(x, 0, x.size()) < 0.01f);
  }
  {  // After a long pause the gain relaxes towards the resting value instead of staying at maximum.
    cl::InputAgc agc;
    agc.configure(true, 30.0f, -12.0f);
    agc.prepare(kSr);
    std::vector<float> talk = voice(262.0, 0.01f, 5 * 48000, 5.0);
    runAgc(agc, &talk);
    const float busy = agc.gainDb();
    std::vector<float> pause(static_cast<size_t>(20 * 48000), 0.0f);
    runAgc(agc, &pause);
    std::printf("  gain %.1f dB while singing, %.1f dB after a long pause\n", static_cast<double>(busy),
                static_cast<double>(agc.gainDb()));
    CHECK(busy > 15.0f);
    CHECK(agc.gainDb() < busy - 6.0f);
    CHECK(agc.gainDb() >= 5.0f);
  }
  {  // A sudden loud burst never clips the output.
    cl::InputAgc agc;
    agc.configure(true, 30.0f, -12.0f);
    agc.prepare(kSr);
    std::vector<float> x = voice(262.0, 0.01f, 3 * 48000, 5.0);
    for (size_t i = 2 * sec; i < 2 * sec + 4800; ++i) x[i] = 0.9f * std::sin(0.3f * static_cast<float>(i));
    runAgc(agc, &x);
    bool finite = true;
    for (float v : x) finite = finite && std::isfinite(v);
    CHECK(finite);
    CHECK(peakOf(x, 2 * sec, 2 * sec + 4800) < 0.75f);
  }
  {  // Switched off, the stage is transparent once its gain has settled.
    cl::InputAgc agc;
    agc.configure(false, 30.0f, -12.0f);
    agc.prepare(kSr);
    std::vector<float> x = voice(262.0, 0.05f, 48000, 5.0);
    const std::vector<float> ref = x;
    runAgc(agc, &x);
    bool same = true;
    for (size_t i = 0; i < x.size(); ++i) same = same && std::fabs(x[i] - ref[i]) < 1e-6f;
    CHECK(same);
    CHECK_NEAR(agc.gainDb(), 0.0f, 0.01f);
  }
  {  // Inside the engine: a quiet mic reaches the output at a healthy level, and the meters report it.
    cl::EngineCore core;
    core.prepare(kSr);
    core.chain().setEnabled(cl::kSlotGate, false);
    core.chain().setEnabled(cl::kSlotCompressor, false);
    core.setMixerParam(cl::EngineCore::kMonitorOn, 1.0f);
    const std::vector<float> mic = voice(262.0, 0.01f, 6 * 48000, 5.0);
    std::vector<float> out(192 * 2);
    std::vector<float> left;
    float m[cl::EngineCore::kMeterCount] = {};
    for (size_t i = 0; i + 192 <= mic.size(); i += 192) {
      core.process(mic.data() + i, out.data(), 192);
      for (int k = 0; k < 192; ++k) left.push_back(out[static_cast<size_t>(k) * 2]);
      if (i + 192 <= 4 * sec) core.readMeters(m);
    }
    core.readMeters(m);
    std::printf("  engine: mic peak %.1f dBFS raw, %.1f dBFS after auto level, gain %.1f dB, out peak %.1f dBFS\n",
                static_cast<double>(cl::linToDb(m[0])), static_cast<double>(cl::linToDb(m[8])), static_cast<double>(m[9]),
                static_cast<double>(cl::linToDb(peakOf(left, 4 * sec, 6 * sec))));
    CHECK(m[0] < 0.02f);
    CHECK(m[8] > 0.1f);
    CHECK(m[9] > 10.0f);
    CHECK(peakOf(left, 4 * sec, 6 * sec) > 0.12f);
    core.setMixerParam(cl::EngineCore::kAgcOn, 0.0f);
    CHECK(core.getMixerParam(cl::EngineCore::kAgcOn) == 0.0f);
    core.setMixerParam(cl::EngineCore::kAgcMaxGainDb, 99.0f);
    CHECK(core.getMixerParam(cl::EngineCore::kAgcMaxGainDb) == 36.0f);
  }
}

}  // namespace


/** Voice that glides exponentially from one pitch to another, phase-continuous. */
std::vector<float> glideVoice(double fromHz, double toHz, int frames, float amp = 0.3f) {
  std::vector<float> v(static_cast<size_t>(frames));
  double phase = 0.0;
  for (int i = 0; i < frames; ++i) {
    const double x = frames > 1 ? i / static_cast<double>(frames - 1) : 0.0;
    const double f = fromHz * std::pow(toHz / fromHz, x);
    phase += kTwoPi * f / kSr;
    double sum = 0.0;
    for (int h = 1; h <= 6; ++h) sum += std::sin(h * phase) / h;
    v[static_cast<size_t>(i)] = amp * static_cast<float>(sum / 1.6);
  }
  return v;
}

struct TunerTrace {
  int voicedBlocks = 0;
  int heldBlocks = 0;
  double sumAbsShift = 0.0;
};

/** Runs the tuner and records, per voiced block, whether a note was held and how far it was shifted. */
TunerTrace traceTuner(cl::Tuner& t, std::vector<float>& audio, size_t skipBlocks = 0) {
  TunerTrace tr;
  size_t block = 0;
  for (size_t i = 0; i + 192 <= audio.size(); i += 192, ++block) {
    t.process(audio.data() + i, 192);
    if (block < skipBlocks || !t.status().voiced) continue;
    ++tr.voicedBlocks;
    if (t.holdingNote()) ++tr.heldBlocks;
    tr.sumAbsShift += std::fabs(12.0 * std::log2(static_cast<double>(t.effectiveRatio())));
  }
  return tr;
}

void testSingingGate() {
  std::puts("Auto-Tune only acts on held notes");

  // Speech-like: short syllables that glide through a few semitones, with pauses between them.
  {
    std::mt19937 rng(11);
    std::vector<float> speech;
    for (int syl = 0; syl < 24; ++syl) {
      const double base = 105.0 + static_cast<double>(rng() % 50);
      const double span = (rng() % 2 ? 1.0 : -1.0) * (1.5 + static_cast<double>(rng() % 30) / 10.0);
      const double toHz = base * std::pow(2.0, span / 12.0);
      const auto part = glideVoice(base, toHz, static_cast<int>(0.13 * kSr));
      speech.insert(speech.end(), part.begin(), part.end());
      speech.insert(speech.end(), static_cast<size_t>(0.07 * kSr), 0.0f);
    }
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kKeyRoot, 0);
    t.setParam(cl::Tuner::kScale, cl::kScaleMajor);
    t.setParam(cl::Tuner::kRetuneMs, 0);  // the harshest setting
    t.setParam(cl::Tuner::kCorrect, 1);
    const TunerTrace tr = traceTuner(t, speech);
    const double heldPct = 100.0 * tr.heldBlocks / std::max(1, tr.voicedBlocks);
    const double meanShift = tr.sumAbsShift / std::max(1, tr.voicedBlocks);
    std::printf("  speech: note held in %.0f%% of voiced blocks, mean shift %.3f semitone\n", heldPct, meanShift);
    CHECK(tr.voicedBlocks > 100);
    CHECK(heldPct < 20.0);
    CHECK(meanShift < 0.12);
  }

  // A held, sharp A4 with vibrato is corrected.
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kKeyRoot, 0);
    t.setParam(cl::Tuner::kScale, cl::kScaleMajor);
    t.setParam(cl::Tuner::kRetuneMs, 20);
    t.setParam(cl::Tuner::kCorrect, 1);
    std::vector<float> note = voice(448.0, 0.3f, 96000, 35.0);
    const TunerTrace tr = traceTuner(t, note, 40);
    const double heldPct = 100.0 * tr.heldBlocks / std::max(1, tr.voicedBlocks);
    const double meanShift = tr.sumAbsShift / std::max(1, tr.voicedBlocks);
    std::printf("  held vibrato note: held %.0f%%, mean shift %.2f semitone (sharp by %.2f)\n", heldPct, meanShift,
                12.0 * std::log2(448.0 / 440.0));
    CHECK(heldPct > 85.0);
    CHECK(meanShift > 0.2);
  }

  // A scoop from G4 up to A4 is left alone while it moves, then the held A4 is pulled into tune.
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kKeyRoot, 0);
    t.setParam(cl::Tuner::kScale, cl::kScaleMajor);
    t.setParam(cl::Tuner::kRetuneMs, 0);
    t.setParam(cl::Tuner::kCorrect, 1);
    std::vector<float> audio = glideVoice(392.0, 449.0, 9600);  // 0.2 s glide, ends 34 cents sharp
    const auto hold = voice(449.0, 0.3f, 57600);
    audio.insert(audio.end(), hold.begin(), hold.end());
    const auto y = runTuner(t, audio);
    const double hz = measureHz(y, audio.size() - 24000, audio.size());
    std::printf("  scoop then hold 449 Hz -> %.2f Hz\n", hz);
    CHECK_NEAR(hz, 440.0, 2.5);
  }
}

void testTuningOffset() {
  std::puts("Note grid follows the backing track's tuning");
  const double sharpHz = 440.0 * std::pow(2.0, 30.0 / 1200.0);  // A4 + 30 cents
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kKeyRoot, 0);
    t.setParam(cl::Tuner::kScale, cl::kScaleMajor);
    t.setParam(cl::Tuner::kRetuneMs, 0);
    t.setParam(cl::Tuner::kCorrect, 1);
    t.setParam(cl::Tuner::kTuningCents, 30.0f);
    const auto y = runTuner(t, voice(sharpHz, 0.3f, 96000));
    const double hz = measureHz(y, 48000, 96000);
    std::printf("  grid +30 cents: %.2f Hz stays near %.2f Hz\n", hz, sharpHz);
    CHECK_NEAR(hz, sharpHz, 1.5);
  }
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    t.setParam(cl::Tuner::kKeyRoot, 0);
    t.setParam(cl::Tuner::kScale, cl::kScaleMajor);
    t.setParam(cl::Tuner::kRetuneMs, 0);
    t.setParam(cl::Tuner::kCorrect, 1);
    const auto y = runTuner(t, voice(sharpHz, 0.3f, 96000));
    const double hz = measureHz(y, 48000, 96000);
    std::printf("  grid 0 cents: %.2f Hz is pulled to 440\n", hz);
    CHECK_NEAR(hz, 440.0, 1.5);
  }
  {
    cl::Tuner t;
    t.prepare(kSr, 512);
    CHECK(t.setParam(cl::Tuner::kTuningCents, 80.0f));
    CHECK_NEAR(t.getParam(cl::Tuner::kTuningCents), 50.0f, 1e-6f);
    CHECK(t.setParam(cl::Tuner::kTuningCents, -80.0f));
    CHECK_NEAR(t.getParam(cl::Tuner::kTuningCents), -50.0f, 1e-6f);
  }
}

/** A small "song": chords as a pad, a bass line on the roots and a melody in the key, with noise hits. */
std::vector<float> synthSong(int tonic, bool minor, double tuneCents, double seconds, unsigned seed) {
  static const int kMajorSet[7] = {0, 2, 4, 5, 7, 9, 11};
  static const int kMinorSet[7] = {0, 2, 3, 5, 7, 8, 10};
  struct Chord { int off; bool minorChord; };
  const Chord majorProg[4] = {{0, false}, {7, false}, {9, true}, {5, false}};
  const Chord minorProg[4] = {{0, true}, {8, false}, {3, false}, {10, false}};
  const Chord* prog = minor ? minorProg : majorProg;
  const int* scale = minor ? kMinorSet : kMajorSet;
  const size_t total = static_cast<size_t>(seconds * kSr);
  std::vector<float> y(total, 0.0f);
  std::mt19937 rng(seed);
  const double beat = 0.7;
  const double detune = tuneCents / 100.0;

  auto tone = [&](size_t from, size_t len, double midi, double amp, double decay) {
    const double hz = 440.0 * std::pow(2.0, (midi + detune - 69.0) / 12.0);
    for (int h = 1; h <= 5; ++h) {
      const double f = hz * h;
      if (f > 3000.0) break;
      const double a = amp / h;
      const double w = kTwoPi * f / kSr;
      for (size_t i = 0; i < len && from + i < total; ++i) {
        const double env = std::exp(-decay * static_cast<double>(i) / kSr) * std::min(1.0, static_cast<double>(i) / 60.0);
        y[from + i] += static_cast<float>(a * env * std::sin(w * static_cast<double>(i) + midi + h));
      }
    }
  };

  for (int bar = 0; static_cast<double>(bar) * 4.0 * beat < seconds; ++bar) {
    const Chord c = prog[bar % 4];
    const int root = tonic + c.off;
    const size_t t0 = static_cast<size_t>(bar * 4.0 * beat * kSr);
    const size_t barLen = static_cast<size_t>(4.0 * beat * kSr);
    const int third = c.minorChord ? 3 : 4;
    for (int iv : {0, third, 7}) tone(t0, barLen, 52 + (((root + iv - 52) % 12) + 12) % 12, 0.10, 0.4);
    for (int k = 0; k < 4; ++k) {
      tone(t0 + static_cast<size_t>(k * beat * kSr), static_cast<size_t>(beat * kSr), 36 + ((root % 12) + 12) % 12, 0.22, 3.0);
    }
    for (int k = 0; k < 8; ++k) {
      if (rng() % 6 == 0) continue;
      const int deg = static_cast<int>(rng() % 7);
      const int m = 60 + (((tonic + scale[deg] - 60) % 12) + 12) % 12;
      tone(t0 + static_cast<size_t>(k * beat * 0.5 * kSr), static_cast<size_t>(beat * 0.5 * kSr), m, 0.28, 2.0);
    }
    std::uniform_real_distribution<float> noise(-1.0f, 1.0f);
    for (int k = 0; k < 8; ++k) {
      const size_t s = t0 + static_cast<size_t>(k * beat * 0.5 * kSr);
      for (size_t i = 0; i < static_cast<size_t>(0.05 * kSr) && s + i < total; ++i) {
        y[s + i] += 0.08f * std::exp(-static_cast<float>(i) / (0.01f * static_cast<float>(kSr))) * noise(rng);
      }
    }
  }
  return y;
}

cl::KeyEstimator::Result analyseSong(const std::vector<float>& mono, float* tuningCents = nullptr) {
  cl::ChromaAnalyzer an;
  an.prepare(kSr);
  std::vector<float> stereo(960 * 2);
  for (size_t i = 0; i < mono.size(); i += 960) {
    const size_t n = std::min<size_t>(960, mono.size() - i);
    for (size_t k = 0; k < n; ++k) stereo[2 * k] = stereo[2 * k + 1] = mono[i + k];
    an.push(stereo.data(), n);
  }
  if (tuningCents) *tuningCents = an.tuningCents();
  return an.result();
}

void testSongKeys() {
  std::puts("Backing track key on synthetic songs, all 24 keys");
  int correct = 0;
  int total = 0;
  int tuningOk = 0;
  float lowestScore = 1.0f;
  for (int minor = 0; minor < 2; ++minor) {
    for (int tonic = 0; tonic < 12; ++tonic) {
      const double cents = (tonic % 3 == 0) ? 0.0 : (tonic % 3 == 1 ? 28.0 : -28.0);
      const auto song = synthSong(tonic, minor == 1, cents, 20.0, static_cast<unsigned>(100 + tonic + 12 * minor));
      float tuning = 0.0f;
      const auto r = analyseSong(song, &tuning);
      ++total;
      lowestScore = std::min(lowestScore, r.score);
      const bool same = r.valid && cl::KeyEstimator::relativeMajorRoot(r.root, r.minor) ==
                                       cl::KeyEstimator::relativeMajorRoot(tonic, minor == 1);
      if (same) ++correct;
      if (std::fabs(static_cast<double>(tuning) - cents) <= 12.0) ++tuningOk;
      if (!same) {
        std::printf("  miss: %s true, got %s (score %.2f, valid %d)\n", cl::keyName(tonic, minor == 1), cl::keyName(r.root, r.minor),
                    static_cast<double>(r.score), r.valid ? 1 : 0);
      }
    }
  }
  std::printf("  right notes in %d of %d songs, tuning within 12 cents in %d, lowest score %.2f\n", correct, total, tuningOk,
              static_cast<double>(lowestScore));
  CHECK(correct >= 23);
  CHECK(tuningOk >= 22);

  // A new song: after a reset request the old key is gone and the next one is learned from scratch.
  {
    cl::ChromaAnalyzer an;
    an.prepare(kSr);
    const auto first = synthSong(0, false, 0.0, 16.0, 7);
    const auto second = synthSong(7, true, 0.0, 16.0, 8);
    std::vector<float> stereo(960 * 2);
    auto feed = [&](const std::vector<float>& mono) {
      for (size_t i = 0; i < mono.size(); i += 960) {
        const size_t n = std::min<size_t>(960, mono.size() - i);
        for (size_t k = 0; k < n; ++k) stereo[2 * k] = stereo[2 * k + 1] = mono[i + k];
        an.push(stereo.data(), n);
      }
    };
    feed(first);
    CHECK(an.result().valid);
    an.requestReset();
    CHECK(!an.result().valid);
    feed(second);
    const auto r = an.result();
    CHECK(r.valid);
    CHECK(cl::KeyEstimator::relativeMajorRoot(r.root, r.minor) == cl::KeyEstimator::relativeMajorRoot(7, true));
  }

  // Talking over silence, or plain noise, never produces a key.
  {
    std::mt19937 rng(3);
    std::uniform_real_distribution<float> d(-0.2f, 0.2f);
    std::vector<float> noise(static_cast<size_t>(20.0 * kSr));
    for (float& v : noise) v = d(rng);
    CHECK(!analyseSong(noise).valid);
  }
  // A single sustained note is not enough to call a key with confidence in the wrong place:
  // whatever comes out must at least contain that note in its scale.
  {
    std::vector<float> tone = voice(cl::midiToHz(62.0f), 0.3f, static_cast<int>(20.0 * kSr));
    const auto r = analyseSong(tone);
    if (r.valid) {
      const bool inKey = cl::inScale(62, r.root, r.minor ? cl::kScaleMinor : cl::kScaleMajor);
      CHECK(inKey);
    }
  }
}

int main() {
  testScale();
  testFft();
  testEq();
  testPitchDetector();
  testPitchShifter();
  testTuner();
  testKeyEstimator();
  testChromaKey();
  testSingingGate();
  testTuningOffset();
  testSongKeys();
  testHarmony();
  testReverb();
  testEngineIntegration();
  testCpuBudgetFullRack();
  testInputAgc();

  std::printf("\n%d checks, %d failures\n", g_checks, g_failures);
  return g_failures == 0 ? 0 : 1;
}
