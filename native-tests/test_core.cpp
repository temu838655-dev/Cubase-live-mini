// Host-side tests for the Cubase Live Mini realtime core. Plain C++17, no framework needed.

#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <functional>
#include <iterator>
#include <random>
#include <string>
#include <thread>
#include <vector>

#include "dsp/Compressor.h"
#include "dsp/DspChain.h"
#include "dsp/Limiter.h"
#include "dsp/NoiseGate.h"
#include "dsp/SfxBank.h"
#include "dsp/SpscRing.h"
#include "engine/EngineCore.h"
#include "engine/EngineLogger.h"
#include "engine/LatencyProbe.h"
#include "engine/MicFifo.h"
#include "io/Recorder.h"
#include "io/WavFormat.h"

namespace {

int g_checks = 0;
int g_failures = 0;

#define CHECK(cond)                                                      \
  do {                                                                   \
    ++g_checks;                                                          \
    if (!(cond)) {                                                       \
      ++g_failures;                                                      \
      std::fprintf(stderr, "  FAIL %s:%d  %s\n", __FILE__, __LINE__, #cond); \
    }                                                                    \
  } while (0)

#define CHECK_NEAR(a, b, tol)                                                                         \
  do {                                                                                                \
    ++g_checks;                                                                                       \
    const double va = static_cast<double>(a);                                                         \
    const double vb = static_cast<double>(b);                                                         \
    if (!(std::fabs(va - vb) <= static_cast<double>(tol))) {                                          \
      ++g_failures;                                                                                   \
      std::fprintf(stderr, "  FAIL %s:%d  %s=%g  %s=%g  (tol %g)\n", __FILE__, __LINE__, #a, va, #b, vb, \
                   static_cast<double>(tol));                                                         \
    }                                                                                                 \
  } while (0)

constexpr float kSr = 48000.0f;
constexpr float kPiF = 3.14159265358979f;

std::string tempPath(const char* name) {
  const char* dir = std::getenv("TMPDIR");
  return std::string(dir != nullptr ? dir : "/tmp") + "/cubase_live_test_" + name;
}

void readWholeFile(const std::string& path, std::vector<uint8_t>* raw) {
  std::ifstream f(path, std::ios::binary);
  raw->assign(std::istreambuf_iterator<char>(f), std::istreambuf_iterator<char>());
}

uint32_t rd32(const std::vector<uint8_t>& v, size_t o) {
  return static_cast<uint32_t>(v[o]) | (static_cast<uint32_t>(v[o + 1]) << 8) | (static_cast<uint32_t>(v[o + 2]) << 16) |
         (static_cast<uint32_t>(v[o + 3]) << 24);
}
uint16_t rd16(const std::vector<uint8_t>& v, size_t o) {
  return static_cast<uint16_t>(v[o] | (v[o + 1] << 8));
}

float peakOf(const std::vector<float>& v, size_t from, size_t to) {
  float p = 0.0f;
  for (size_t i = from; i < to && i < v.size(); ++i) p = std::max(p, std::fabs(v[i]));
  return p;
}

// Runs `process` over a generated signal in blocks, like an audio callback.
std::vector<float> runMono(cl::DspProcessor& p, const std::vector<float>& in, int block) {
  std::vector<float> out = in;
  for (size_t i = 0; i < out.size(); i += static_cast<size_t>(block)) {
    const int n = static_cast<int>(std::min<size_t>(static_cast<size_t>(block), out.size() - i));
    p.process(out.data() + i, n);
  }
  return out;
}

std::vector<float> sine(float freq, float amp, int frames) {
  std::vector<float> v(static_cast<size_t>(frames));
  for (int i = 0; i < frames; ++i) v[static_cast<size_t>(i)] = amp * std::sin(2.0f * kPiF * freq * static_cast<float>(i) / kSr);
  return v;
}

// ---------------------------------------------------------------------------------------------

void testSpscRing() {
  std::puts("SpscRing");
  cl::SpscRing<int> r(8);
  CHECK(r.capacity() == 8);

  int a[6] = {1, 2, 3, 4, 5, 6};
  CHECK(r.write(a, 6) == 6);
  int o[8] = {};
  CHECK(r.read(o, 4) == 4);
  CHECK(o[0] == 1 && o[3] == 4);

  int b[6] = {7, 8, 9, 10, 11, 12};
  CHECK(r.write(b, 6) == 6);       // wraps around the end
  CHECK(r.writeAvailable() == 0);  // 8 stored
  CHECK(r.write(b, 1) == 0);       // full
  CHECK(r.skip(1) == 1);           // drops "5"
  CHECK(r.read(o, 8) == 7);
  for (int i = 0; i < 7; ++i) CHECK(o[i] == 6 + i);

  // Two threads, strict order.
  cl::SpscRing<int> ring(1024);
  const int total = 300000;
  std::thread producer([&] {
    for (int i = 0; i < total;) {
      if (ring.write(&i, 1) == 1) ++i;
    }
  });
  int expected = 0;
  bool inOrder = true;
  while (expected < total) {
    int v;
    if (ring.read(&v, 1) == 1) {
      if (v != expected) inOrder = false;
      ++expected;
    }
  }
  producer.join();
  CHECK(inOrder);
}


// Feeds a sine through MicFifo the way the phone does: the mic callback delivers `chunk` frames on
// its own clock, the output callback asks for `block` frames on another. Returns the worst
// second-difference residual of the output sine after the warm-up, which is ~0 for clean audio and
// large for any dropout, repeat or click.
struct FifoSim {
  int64_t underruns = 0;
  int64_t relocks = 0;
  double worstResidual = 0.0;
  int target = 0;
  int silentBlocksAfterWarmup = 0;
};

FifoSim simulateFifo(int chunk, int block, double producerPpm, double seconds, int stallAtChunk = -1,
                     int stallChunks = 0) {
  cl::MicFifo fifo;
  fifo.prepare(chunk, block, false);
  const double sr = 48000.0;
  const double prodRate = sr * (1.0 + producerPpm * 1e-6);
  const double w = 2.0 * 3.14159265358979 * 440.0 / sr;

  std::vector<float> in(static_cast<size_t>(chunk));
  std::vector<float> out(static_cast<size_t>(block));
  int64_t inFrames = 0;
  double nextProd = 0.0;   // seconds
  double nextCons = 0.0;
  int64_t outFrames = 0;
  int chunkIndex = 0;
  int64_t lastOutIndex = -1;
  float prev1 = 0.0f, prev2 = 0.0f;
  int cleanRun = 0;
  FifoSim res;
  const double c2 = 2.0 * std::cos(w);

  while (nextCons < seconds) {
    if (nextProd <= nextCons) {
      const bool stalled = stallAtChunk >= 0 && chunkIndex >= stallAtChunk && chunkIndex < stallAtChunk + stallChunks;
      if (!stalled) {
        for (int i = 0; i < chunk; ++i) in[static_cast<size_t>(i)] = 0.5f * std::sin(static_cast<float>(w * static_cast<double>(inFrames + i)));
        fifo.write(in.data(), chunk);
        inFrames += chunk;
      }
      ++chunkIndex;
      nextProd += static_cast<double>(chunk) / prodRate;
    } else {
      const bool full = fifo.read(out.data(), block);
      for (int i = 0; i < block; ++i) {
        const float s = out[static_cast<size_t>(i)];
        ++outFrames;
        if (full && outFrames > 24000) {
          ++cleanRun;
          if (cleanRun > 3) {
            const double e = std::fabs(static_cast<double>(s) - c2 * prev1 + prev2);
            res.worstResidual = std::max(res.worstResidual, e);
          }
        } else {
          cleanRun = 0;
        }
        prev2 = prev1;
        prev1 = s;
      }
      if (!full && outFrames > 24000) ++res.silentBlocksAfterWarmup;
      (void)lastOutIndex;
      nextCons += static_cast<double>(block) / sr;
    }
  }
  res.underruns = fifo.underruns();
  res.relocks = fifo.relocks();
  res.target = fifo.targetFrames();
  return res;
}

void testMicFifo() {
  std::puts("MicFifo");

  // The phone from the bug report: 240-frame mic bursts, 256-frame output callbacks.
  {
    const FifoSim r = simulateFifo(240, 256, 0.0, 10.0);
    CHECK(r.underruns == 0);
    CHECK(r.relocks == 0);
    CHECK(r.worstResidual < 0.01);
  }
  // Clock drift in both directions is steered out without a single glitch.
  {
    const FifoSim fast = simulateFifo(240, 256, 400.0, 20.0);
    CHECK(fast.underruns == 0);
    CHECK(fast.relocks == 0);
    CHECK(fast.worstResidual < 0.01);
    const FifoSim slow = simulateFifo(240, 256, -400.0, 20.0);
    CHECK(slow.underruns == 0);
    CHECK(slow.relocks == 0);
    CHECK(slow.worstResidual < 0.01);
  }
  // Other burst combinations seen on phones.
  {
    const FifoSim a = simulateFifo(192, 192, 50.0, 8.0);
    CHECK(a.underruns == 0 && a.worstResidual < 0.01);
    const FifoSim b = simulateFifo(480, 128, -80.0, 8.0);
    CHECK(b.underruns == 0 && b.worstResidual < 0.01);
    const FifoSim c = simulateFifo(128, 480, 120.0, 8.0);
    CHECK(c.underruns == 0 && c.worstResidual < 0.01);
  }
  // A mic that delivers much bigger lumps than its reported burst settles after a moment.
  {
    cl::MicFifo fifo;
    fifo.prepare(240, 256, false);
    const double sr = 48000.0;
    const double w = 2.0 * 3.14159265358979 * 440.0 / sr;
    std::vector<float> in(960), out(256);
    int64_t inFrames = 0;
    double nextProd = 0.0, nextCons = 0.0;
    int64_t consumed = 0;
    int64_t underrunsAfterWarmup = 0, base = 0;
    while (nextCons < 8.0) {
      if (nextProd <= nextCons) {
        for (int i = 0; i < 960; ++i) in[static_cast<size_t>(i)] = 0.5f * std::sin(static_cast<float>(w * static_cast<double>(inFrames + i)));
        fifo.write(in.data(), 960);
        inFrames += 960;
        nextProd += 960.0 / sr;
      } else {
        fifo.read(out.data(), 256);
        consumed += 256;
        if (consumed == 3 * 48000) base = fifo.underruns();
        nextCons += 256.0 / sr;
      }
    }
    underrunsAfterWarmup = fifo.underruns() - base;
    CHECK(underrunsAfterWarmup == 0);
    CHECK(fifo.targetFrames() >= 256 + 960);
  }

  // A stalled microphone thread (about 60 ms) is absorbed once and the target grows.
  {
    const FifoSim r = simulateFifo(240, 256, 0.0, 12.0, 1000, 12);
    CHECK(r.underruns >= 1);
    CHECK(r.target > 512);
    CHECK(r.worstResidual < 0.01);  // clean again once it refilled
  }

  // The producer racing ahead is cut back to the target and counted.
  {
    cl::MicFifo fifo;
    fifo.prepare(240, 256, false);
    std::vector<float> small(240, 0.25f);
    for (int i = 0; i < 4; ++i) fifo.write(small.data(), static_cast<int>(small.size()));
    float out[256];
    CHECK(fifo.read(out, 256));
    CHECK(fifo.relocks() == 0);
    std::vector<float> big(20000, 0.25f);
    fifo.write(big.data(), static_cast<int>(big.size()));
    CHECK(fifo.read(out, 256));
    CHECK(fifo.relocks() == 1);
    CHECK(fifo.overrunFrames() > 10000);
    CHECK_NEAR(out[100], 0.25, 1e-6);
  }

  // Nothing written yet: silence, and it is not an underrun.
  {
    cl::MicFifo fifo;
    fifo.prepare(240, 256, false);
    float out[256];
    for (int i = 0; i < 256; ++i) out[i] = 1.0f;
    CHECK(!fifo.read(out, 256));
    CHECK(out[0] == 0.0f && out[255] == 0.0f);
    CHECK(fifo.underruns() == 0);
  }

  // Peak meter of the producer side.
  {
    cl::MicFifo fifo;
    fifo.prepare(240, 256, false);
    std::vector<float> a(240, 0.0f);
    a[7] = -0.6f;
    fifo.write(a.data(), 240);
    CHECK_NEAR(fifo.takePeak(), 0.6, 1e-6);
    CHECK_NEAR(fifo.takePeak(), 0.0, 1e-6);
  }

  // Two real threads: a ramp must come out in order (zeros while refilling are allowed).
  {
    cl::MicFifo fifo;
    fifo.prepare(240, 256, false);
    std::atomic<bool> stop{false};
    std::thread producer([&] {
      std::vector<float> chunk(240);
      int64_t n = 0;
      while (!stop.load()) {
        for (int i = 0; i < 240; ++i) chunk[static_cast<size_t>(i)] = 1e-6f * static_cast<float>(n + i + 1);
        fifo.write(chunk.data(), 240);
        n += 240;
        std::this_thread::sleep_for(std::chrono::microseconds(4800));
      }
    });
    float out[256];
    float last = 0.0f;
    bool ordered = true;
    int nonZero = 0;
    const auto until = std::chrono::steady_clock::now() + std::chrono::milliseconds(1500);
    while (std::chrono::steady_clock::now() < until) {
      fifo.read(out, 256);
      for (int i = 0; i < 256; ++i) {
        if (out[i] > 0.0f) {
          ++nonZero;
          if (out[i] + 1e-9f < last) ordered = false;
          last = out[i];
        }
      }
      std::this_thread::sleep_for(std::chrono::microseconds(5333));
    }
    stop.store(true);
    producer.join();
    CHECK(ordered);
    CHECK(nonZero > 20000);
  }
}

void testNoiseGate() {
  std::puts("NoiseGate");
  cl::NoiseGate gate;
  gate.prepare(kSr, 128);

  // Quiet noise-floor tone (-60 dBFS) stays closed: attenuated by the 60 dB range.
  auto quiet = runMono(gate, sine(1000.0f, 0.001f, 24000), 128);
  CHECK(peakOf(quiet, 12000, quiet.size()) < 2e-6f);

  // Loud vocal-level tone opens the gate and passes (almost) unchanged.
  gate.reset();
  auto loud = runMono(gate, sine(1000.0f, 0.3f, 24000), 128);
  CHECK_NEAR(peakOf(loud, 12000, loud.size()), 0.3f, 0.005f);
  CHECK(gate.openAmount() > 0.99f);

  // After the tone stops, the gate closes again (hold 80 ms + release 150 ms).
  std::vector<float> silence(24000, 0.0f);
  std::vector<float> tail = loud;
  tail.insert(tail.end(), 24000, 0.001f);
  gate.reset();
  auto closed = runMono(gate, tail, 128);
  CHECK(peakOf(closed, closed.size() - 4800, closed.size()) < 2e-4f);

  // Parameter clamping and unknown ids.
  CHECK(gate.setParam(cl::NoiseGate::kThresholdDb, -500.0f));
  CHECK_NEAR(gate.getParam(cl::NoiseGate::kThresholdDb), -90.0f, 1e-6);
  CHECK(!gate.setParam(99, 1.0f));
}

float steadyGainDb(cl::Compressor& comp, float amp, int block) {
  comp.reset();
  auto out = runMono(comp, sine(1000.0f, amp, 48000), block);
  const float peakOut = peakOf(out, 38400, out.size());
  return 20.0f * std::log10(peakOut / amp);
}

void testCompressor() {
  std::puts("Compressor");
  cl::Compressor comp;
  comp.prepare(kSr, 128);
  comp.setParam(cl::Compressor::kThresholdDb, -18.0f);
  comp.setParam(cl::Compressor::kRatio, 4.0f);
  comp.setParam(cl::Compressor::kKneeDb, 0.0f);
  comp.setParam(cl::Compressor::kAttackMs, 1.0f);
  comp.setParam(cl::Compressor::kReleaseMs, 60.0f);
  comp.setParam(cl::Compressor::kMakeupDb, 0.0f);
  comp.setParam(cl::Compressor::kMix, 1.0f);

  // -6 dBFS peak is 12 dB over a -18 dB threshold: 12 * (1 - 1/4) = 9 dB of reduction.
  CHECK_NEAR(steadyGainDb(comp, 0.5f, 128), -9.0f, 0.6f);
  CHECK_NEAR(comp.gainReductionDb(), 9.0f, 0.6f);

  // Below the threshold nothing happens.
  CHECK_NEAR(steadyGainDb(comp, 0.05f, 128), 0.0f, 0.1f);

  // Low-End Mode (control rate / 4) stays close to the full-rate result.
  comp.setControlRateDivisor(4);
  CHECK_NEAR(steadyGainDb(comp, 0.5f, 128), -9.0f, 1.0f);
  comp.setControlRateDivisor(1);

  // Make-up gain and parallel mix.
  comp.setParam(cl::Compressor::kMakeupDb, 6.0f);
  CHECK_NEAR(steadyGainDb(comp, 0.5f, 128), -3.0f, 0.7f);
  comp.setParam(cl::Compressor::kMakeupDb, 0.0f);
  comp.setParam(cl::Compressor::kMix, 0.0f);
  CHECK_NEAR(steadyGainDb(comp, 0.5f, 128), 0.0f, 0.05f);

  // Odd block sizes (not a multiple of the control-rate divisor) must not break anything.
  comp.setParam(cl::Compressor::kMix, 1.0f);
  comp.setControlRateDivisor(4);
  auto odd = runMono(comp, sine(1000.0f, 0.5f, 4800), 37);
  bool finite = true;
  for (float s : odd) finite = finite && std::isfinite(s);
  CHECK(finite);
}

void testLimiter() {
  std::puts("Limiter");
  cl::Limiter lim;
  lim.prepare(kSr);
  lim.setCeilingDb(-0.5f);
  std::vector<float> l = sine(300.0f, 1.8f, 9600);
  std::vector<float> r = sine(500.0f, 1.2f, 9600);
  lim.process(l.data(), r.data(), static_cast<int>(l.size()));
  const float ceiling = std::pow(10.0f, -0.5f / 20.0f);
  CHECK(peakOf(l, 0, l.size()) <= ceiling + 1e-4f);
  CHECK(peakOf(r, 0, r.size()) <= ceiling + 1e-4f);
  CHECK(lim.gainReductionDb() > 3.0f);

  // Quiet material is untouched.
  cl::Limiter quiet;
  quiet.prepare(kSr);
  std::vector<float> ql = sine(300.0f, 0.2f, 4800), qr = ql;
  const std::vector<float> ref = ql;
  quiet.process(ql.data(), qr.data(), static_cast<int>(ql.size()));
  CHECK_NEAR(peakOf(ql, 0, ql.size()), peakOf(ref, 0, ref.size()), 1e-6);
}

void testDspChain() {
  std::puts("DspChain");
  cl::DspChain chain;
  chain.install(cl::kSlotGate, std::make_unique<cl::NoiseGate>());
  chain.install(cl::kSlotCompressor, std::make_unique<cl::Compressor>());
  chain.prepare(kSr, 128);
  CHECK(chain.get(cl::kSlotEq) == nullptr);  // empty slots are skipped

  std::vector<float> x = sine(1000.0f, 0.3f, 4800);
  chain.setEnabled(cl::kSlotGate, false);
  chain.setEnabled(cl::kSlotCompressor, false);
  std::vector<float> y = x;
  chain.process(y.data(), static_cast<int>(y.size()));
  CHECK(x == y);  // all bypassed = bit exact

  chain.setEnabled(cl::kSlotCompressor, true);
  chain.setParam(cl::kSlotCompressor, cl::Compressor::kThresholdDb, -30.0f);
  chain.setParam(cl::kSlotCompressor, cl::Compressor::kRatio, 8.0f);
  chain.setParam(cl::kSlotCompressor, cl::Compressor::kMakeupDb, 0.0f);
  y = x;
  for (size_t i = 0; i < y.size(); i += 128) {
    chain.process(y.data() + i, static_cast<int>(std::min<size_t>(128, y.size() - i)));
  }
  CHECK(peakOf(y, 2400, y.size()) < 0.2f);
  CHECK(!chain.setParam(99, 0, 0.0f));
}

void testWavHeader() {
  std::puts("WavFormat");
  using cl::WavSampleFormat;
  auto h16 = cl::buildWavHeader(WavSampleFormat::kPcm16, 2, 48000, 1000);
  CHECK(h16.size() == 44);
  CHECK(std::memcmp(h16.data(), "RIFF", 4) == 0);
  CHECK(rd32(h16, 4) == 36u + 1000u);
  CHECK(rd16(h16, 20) == 1);  // PCM
  CHECK(rd32(h16, 24) == 48000u);
  CHECK(rd32(h16, 28) == 48000u * 4u);
  CHECK(rd32(h16, 40) == 1000u);

  auto hf = cl::buildWavHeader(WavSampleFormat::kFloat32, 2, 48000, 800);
  CHECK(hf.size() == 58);
  CHECK(rd16(hf, 20) == 3);  // IEEE float
  CHECK(std::memcmp(&hf[38], "fact", 4) == 0);
  CHECK(rd32(hf, 46) == 100u);  // 800 bytes / 8 bytes per frame
  CHECK(std::memcmp(&hf[50], "data", 4) == 0);
  CHECK(rd32(hf, 54) == 800u);
  CHECK(rd32(hf, 4) == hf.size() - 8 + 800);
}

// Records `frames` of a stereo test signal and returns decoded samples (interleaved).
std::vector<float> recordAndDecode(cl::WavSampleFormat fmt, const std::vector<float>& stereo, const char* name,
                                   bool* headerOk) {
  const std::string path = tempPath(name);
  cl::Recorder rec;
  CHECK(rec.start(path, 48000, fmt) == cl::Recorder::kOk);
  CHECK(rec.start(path, 48000, fmt) == cl::Recorder::kAlreadyRecording);
  const int frames = static_cast<int>(stereo.size() / 2);
  for (int i = 0; i < frames; i += 480) {
    const int n = std::min(480, frames - i);
    rec.push(stereo.data() + static_cast<size_t>(i) * 2, n);
  }
  const int64_t written = rec.stop();
  CHECK(written == frames);
  CHECK(rec.framesDropped() == 0);
  CHECK(!rec.hadWriteError());

  std::vector<uint8_t> raw;
  readWholeFile(path, &raw);
  std::remove(path.c_str());

  const size_t hdr = cl::wavHeaderSize(fmt);
  const size_t bytes = static_cast<size_t>(cl::bytesPerSample(fmt));
  bool ok = raw.size() == hdr + static_cast<size_t>(frames) * 2 * bytes;
  ok = ok && rd32(raw, 4) == raw.size() - 8;
  ok = ok && rd32(raw, hdr - 4) == static_cast<uint32_t>(frames) * 2u * static_cast<uint32_t>(bytes);
  *headerOk = ok;

  std::vector<float> out;
  for (size_t i = 0; i + bytes <= raw.size() - hdr; i += bytes) {
    const size_t o = hdr + i;
    if (fmt == cl::WavSampleFormat::kPcm16) {
      out.push_back(static_cast<float>(static_cast<int16_t>(rd16(raw, o))) / 32767.0f);
    } else if (fmt == cl::WavSampleFormat::kPcm24) {
      int32_t v = static_cast<int32_t>(raw[o] | (raw[o + 1] << 8) | (raw[o + 2] << 16));
      if (v & 0x800000) v |= ~0xFFFFFF;
      out.push_back(static_cast<float>(v) / 8388607.0f);
    } else {
      float f;
      std::memcpy(&f, &raw[o], 4);
      out.push_back(f);
    }
  }
  return out;
}

void testRecorderFormats() {
  std::puts("Recorder / WAV");
  const int frames = 24000;
  std::vector<float> st(static_cast<size_t>(frames) * 2);
  for (int i = 0; i < frames; ++i) {
    st[static_cast<size_t>(i) * 2] = 0.7f * std::sin(2.0f * kPiF * 440.0f * static_cast<float>(i) / kSr);
    st[static_cast<size_t>(i) * 2 + 1] = 0.4f * std::sin(2.0f * kPiF * 660.0f * static_cast<float>(i) / kSr);
  }

  bool ok = false;
  auto d16 = recordAndDecode(cl::WavSampleFormat::kPcm16, st, "pcm16.wav", &ok);
  CHECK(ok);
  CHECK(d16.size() == st.size());
  float worst = 0.0f;
  for (size_t i = 0; i < d16.size() && i < st.size(); ++i) worst = std::max(worst, std::fabs(d16[i] - st[i]));
  CHECK(worst < 2.5e-4f);  // 16-bit quantisation + TPDF dither

  auto d24 = recordAndDecode(cl::WavSampleFormat::kPcm24, st, "pcm24.wav", &ok);
  CHECK(ok);
  worst = 0.0f;
  for (size_t i = 0; i < d24.size() && i < st.size(); ++i) worst = std::max(worst, std::fabs(d24[i] - st[i]));
  CHECK(d24.size() == st.size());
  CHECK(worst < 2e-6f);

  auto df = recordAndDecode(cl::WavSampleFormat::kFloat32, st, "float.wav", &ok);
  CHECK(ok);
  CHECK(df == st);

  // Bad arguments and unwritable path.
  cl::Recorder rec;
  CHECK(rec.start("", 48000, cl::WavSampleFormat::kPcm16) == cl::Recorder::kBadArgs);
  CHECK(rec.start("/nonexistent_dir_for_test/x.wav", 48000, cl::WavSampleFormat::kPcm16) == cl::Recorder::kOpenFailed);
  CHECK(!rec.isRecording());
}

void testProbeAnalysis() {
  std::puts("LatencyProbe");
  std::vector<float> burst;
  cl::probe::makeBurst(&burst, kSr);
  CHECK(burst.size() == 960);

  const int starts[3] = {7200, 26400, 45600};
  const int window = 16800;
  const int total = starts[2] + 960 + window;
  std::mt19937 rng(5);
  std::uniform_real_distribution<float> noise(-0.01f, 0.01f);

  auto make = [&](const int delays[3], float gain) {
    std::vector<float> cap(static_cast<size_t>(total));
    for (float& s : cap) s = noise(rng);
    for (int k = 0; k < 3; ++k) {
      for (size_t i = 0; i < burst.size(); ++i) cap[static_cast<size_t>(starts[k] + delays[k]) + i] += gain * burst[i];
    }
    return cap;
  };

  const int same[3] = {1234, 1234, 1234};
  auto cap = make(same, 0.2f);
  auto r = cl::probe::analyze(cap.data(), total, burst, starts, 3, window, kSr);
  CHECK(r.ok);
  CHECK(r.status == 0);
  CHECK_NEAR(r.lagFrames, 1234, 1.0);
  CHECK_NEAR(r.lagMs, 1234.0 * 1000.0 / 48000.0, 0.05);
  CHECK(r.confidence > 0.3f);

  // Phase-inverted pickup (some speaker/mic paths) still locks on.
  cap = make(same, -0.2f);
  r = cl::probe::analyze(cap.data(), total, burst, starts, 3, window, kSr);
  CHECK(r.ok);
  CHECK_NEAR(r.lagFrames, 1234, 1.0);

  // Very quiet but present (-40 dB) in light noise.
  cap = make(same, 0.03f);
  r = cl::probe::analyze(cap.data(), total, burst, starts, 3, window, kSr);
  CHECK(r.ok);
  CHECK_NEAR(r.lagFrames, 1234, 1.0);

  // Only noise: nothing heard.
  std::vector<float> silent(static_cast<size_t>(total));
  for (float& s : silent) s = noise(rng);
  r = cl::probe::analyze(silent.data(), total, burst, starts, 3, window, kSr);
  CHECK(!r.ok);
  CHECK(r.status == 1);

  // Digital silence.
  std::vector<float> zeros(static_cast<size_t>(total), 0.0f);
  r = cl::probe::analyze(zeros.data(), total, burst, starts, 3, window, kSr);
  CHECK(!r.ok);

  // Bursts that disagree by more than 2 ms are rejected.
  const int jitter[3] = {1000, 1300, 1600};
  cap = make(jitter, 0.2f);
  r = cl::probe::analyze(cap.data(), total, burst, starts, 3, window, kSr);
  CHECK(!r.ok);
  CHECK(r.status == 2);

  // Capture too short.
  r = cl::probe::analyze(cap.data(), 1000, burst, starts, 3, window, kSr);
  CHECK(!r.ok);
  CHECK(r.status == 3);
}

// ---------------------------------------------------------------------------------------------
// EngineCore end to end
// ---------------------------------------------------------------------------------------------

struct Rig {
  cl::EngineCore core;
  std::vector<float> outL, outR;  // everything produced so far
  int block = 192;

  Rig() {
    core.setMixerParam(cl::EngineCore::kAgcOn, 0.0f);
    core.prepare(kSr);
    core.chain().setEnabled(cl::kSlotGate, false);
    core.chain().setEnabled(cl::kSlotCompressor, false);
  }

  void run(const std::vector<float>& mic, const std::function<void(int)>& beforeBlock = nullptr) {
    std::vector<float> out(static_cast<size_t>(block) * 2);
    for (size_t i = 0; i < mic.size(); i += static_cast<size_t>(block)) {
      const int n = static_cast<int>(std::min<size_t>(static_cast<size_t>(block), mic.size() - i));
      if (beforeBlock) beforeBlock(static_cast<int>(i));
      core.process(mic.data() + i, out.data(), n);
      for (int k = 0; k < n; ++k) {
        outL.push_back(out[static_cast<size_t>(k) * 2]);
        outR.push_back(out[static_cast<size_t>(k) * 2 + 1]);
      }
    }
  }
};

void testCoreVoicePath() {
  std::puts("EngineCore voice path");
  Rig rig;
  rig.run(sine(220.0f, 0.5f, 24000));
  CHECK(rig.outL == rig.outR);  // voice is centred
  CHECK_NEAR(peakOf(rig.outL, 12000, rig.outL.size()), 0.5f, 0.01f);

  float meters[cl::EngineCore::kMeterCount];
  rig.core.readMeters(meters);
  CHECK_NEAR(meters[0], 0.5f, 0.01f);
  CHECK_NEAR(meters[1], 0.5f, 0.01f);
  rig.core.readMeters(meters);
  CHECK(meters[0] == 0.0f);  // peaks reset after being read

  // Mic trim of +6 dB doubles the level; monitor off silences it without clicks.
  Rig trim;
  trim.core.setMixerParam(cl::EngineCore::kInputGainDb, 6.0f);
  trim.run(sine(220.0f, 0.25f, 24000));
  CHECK_NEAR(peakOf(trim.outL, 12000, trim.outL.size()), 0.25f * 1.9953f, 0.01f);

  Rig mute;
  mute.core.setMixerParam(cl::EngineCore::kMonitorOn, 0.0f);
  mute.run(sine(220.0f, 0.5f, 24000));
  CHECK(peakOf(mute.outL, 12000, mute.outL.size()) < 1e-4f);

  // Hot input is caught by the limiter and NaN from a broken driver never reaches the output.
  Rig hot;
  hot.core.setMixerParam(cl::EngineCore::kInputGainDb, 24.0f);
  std::vector<float> mic = sine(220.0f, 0.9f, 24000);
  mic[5000] = std::nanf("");
  hot.run(mic);
  bool finite = true;
  for (float s : hot.outL) finite = finite && std::isfinite(s);
  CHECK(finite);
  CHECK(peakOf(hot.outL, 0, hot.outL.size()) <= 1.0f);
}

void testCoreBacking() {
  std::puts("EngineCore backing");
  Rig rig;
  const int block = rig.block;
  rig.core.setMixerParam(cl::EngineCore::kMonitorOn, 0.0f);
  rig.core.setMixerParam(cl::EngineCore::kBackingGain, 0.5f);

  std::vector<float> chunk(static_cast<size_t>(block) * 2);
  for (int i = 0; i < block; ++i) {
    chunk[static_cast<size_t>(i) * 2] = 0.6f;
    chunk[static_cast<size_t>(i) * 2 + 1] = -0.6f;
  }
  // Lead of 4000 frames, then one chunk per block like a real capture thread.
  std::vector<float> lead(8000);
  for (size_t i = 0; i < lead.size(); i += 2) {
    lead[i] = 0.6f;
    lead[i + 1] = -0.6f;
  }
  rig.core.pushBacking(lead.data(), 4000);

  rig.run(std::vector<float>(48000, 0.0f), [&](int) { rig.core.pushBacking(chunk.data(), static_cast<size_t>(block)); });
  CHECK_NEAR(rig.outL.back(), 0.3f, 0.005f);
  CHECK_NEAR(rig.outR.back(), -0.3f, 0.005f);
  CHECK(rig.core.stats().backingUnderruns.load() == 0);

  // The producer stops: one underrun is counted, output falls silent, no garbage.
  const size_t mark = rig.outL.size();
  rig.run(std::vector<float>(48000, 0.0f));
  CHECK(rig.core.stats().backingUnderruns.load() >= 1);
  CHECK(peakOf(rig.outL, mark + 12000, rig.outL.size()) < 1e-4f);

  // A producer that runs far ahead is trimmed instead of adding seconds of delay.
  Rig ahead;
  std::vector<float> big(2 * 60000, 0.1f);
  ahead.core.pushBacking(big.data(), 60000);
  ahead.run(std::vector<float>(1920, 0.0f));
  CHECK(ahead.core.stats().backingSkippedFrames.load() > 0);
}

void testCoreSfx() {
  std::puts("EngineCore SFX");
  Rig rig;
  rig.core.setMixerParam(cl::EngineCore::kMonitorOn, 0.0f);
  rig.core.sfx().trigger(cl::SfxBank::kKick, 1.0f);
  rig.run(std::vector<float>(48000, 0.0f));
  CHECK(peakOf(rig.outL, 0, 12000) > 0.2f);
  CHECK(peakOf(rig.outL, 36000, rig.outL.size()) < 1e-3f);  // kick is over within 0.5 s
  bool finite = true;
  for (float s : rig.outL) finite = finite && std::isfinite(s) && std::fabs(s) <= 1.0f;
  CHECK(finite);

  // Every built-in sound exists and is audible; custom slots start empty.
  {
    cl::SfxBank bank;
    bank.prepare(48000.0f);
    std::vector<float> block(2 * 512);
    int builtins = 0;
    for (int slot = 0; slot < cl::SfxBank::kSlots; ++slot) {
      if (!cl::SfxBank::isBuiltin(slot)) {
        CHECK(!bank.hasSample(slot));
        continue;
      }
      ++builtins;
      CHECK(bank.hasSample(slot));
      CHECK(bank.sampleFrames(slot) > 0);
      bank.trigger(slot, 1.0f);
      float peak = 0.0f;
      for (int i = 0; i < 48; ++i) {
        bank.render(block.data(), 512);
        for (float v : block) peak = std::max(peak, std::fabs(v));
      }
      CHECK(peak > 0.05f);
      bank.stopAll();
      bank.render(block.data(), 512);
    }
    CHECK(builtins == cl::SfxBank::kBuiltinCount);
  }

  // The new live-stream pads also come out of the whole engine.
  for (int slot : {static_cast<int>(cl::SfxBank::kLaugh), static_cast<int>(cl::SfxBank::kCheer)}) {
    Rig live;
    live.core.setMixerParam(cl::EngineCore::kMonitorOn, 0.0f);
    live.core.sfx().trigger(slot, 1.0f);
    live.run(std::vector<float>(24000, 0.0f));
    CHECK(peakOf(live.outL, 0, live.outL.size()) > 0.05f);
  }

  // A user sound at another sample rate is resampled to the engine rate.
  Rig user;
  user.core.setMixerParam(cl::EngineCore::kMonitorOn, 0.0f);
  std::vector<float> pcm(2400, 0.0f);
  pcm[0] = 1.0f;
  CHECK(user.core.sfx().loadPcm(9, pcm.data(), 2400, 1, 24000));
  CHECK(!user.core.sfx().loadPcm(40, pcm.data(), 2400, 1, 24000));
  CHECK(!user.core.sfx().loadPcm(20, pcm.data(), 2400, 1, 24000));  // built-in live pads are protected
  CHECK(!user.core.sfx().loadPcm(0, pcm.data(), 2400, 1, 24000));
  user.core.sfx().trigger(9, 1.0f);
  user.run(std::vector<float>(4800, 0.0f));
  CHECK(peakOf(user.outL, 0, 200) > 0.1f);
}

std::vector<float> renderSlot(cl::SfxBank& bank, int slot) {
  const int frames = bank.sampleFrames(slot);
  std::vector<float> out(static_cast<size_t>(frames) * 2, 0.0f);
  bank.stopAll();
  std::vector<float> flush(2 * 64);
  bank.render(flush.data(), 64);
  bank.trigger(slot, 1.0f);
  int done = 0;
  while (done < frames) {
    const int n = std::min(480, frames - done);
    bank.render(out.data() + static_cast<size_t>(done) * 2, n);
    done += n;
  }
  return out;
}

int countBursts(const std::vector<float>& stereo, int sampleRate, float fraction) {
  const int hop = sampleRate / 100;
  std::vector<float> env;
  for (size_t i = 0; i + static_cast<size_t>(hop) * 2 <= stereo.size(); i += static_cast<size_t>(hop) * 2) {
    double sum = 0.0;
    for (int k = 0; k < hop; ++k) sum += static_cast<double>(stereo[i + static_cast<size_t>(k) * 2]) * stereo[i + static_cast<size_t>(k) * 2];
    env.push_back(static_cast<float>(std::sqrt(sum / hop)));
  }
  float mx = 0.0f;
  for (float e : env) mx = std::max(mx, e);
  int bursts = 0;
  bool above = false;
  for (float e : env) {
    const bool now = e > fraction * mx;
    if (now && !above) ++bursts;
    above = now;
  }
  return bursts;
}

void testLiveSfxPads() {
  std::puts("Live-stream pads");
  cl::SfxBank bank;
  bank.prepare(48000.0f);
  const int sr = 48000;

  for (int slot = cl::SfxBank::kLaugh; slot < cl::SfxBank::kSlots; ++slot) {
    CHECK(bank.hasSample(slot));
    const int frames = bank.sampleFrames(slot);
    CHECK(frames >= sr / 2 && frames <= 4 * sr);
    const std::vector<float> pcm = renderSlot(bank, slot);
    bool finite = true;
    float peak = 0.0f;
    double sum = 0.0;
    for (float v : pcm) {
      finite = finite && std::isfinite(v);
      peak = std::max(peak, std::fabs(v));
      sum += v;
    }
    CHECK(finite);
    CHECK(peak > 0.1f && peak <= 0.95f);
    CHECK(std::fabs(sum / static_cast<double>(pcm.size())) < 0.01);
    // No hard cut at the end of a sound.
    float tail = 0.0f;
    for (size_t i = pcm.size() - 96; i < pcm.size(); ++i) tail = std::max(tail, std::fabs(pcm[i]));
    CHECK(tail < 0.01f);
  }

  // A laugh is a run of separate "ha" syllables; the crowd version is a longer, denser sound.
  const std::vector<float> laugh = renderSlot(bank, cl::SfxBank::kLaugh);
  const int syllables = countBursts(laugh, sr, 0.35f);
  CHECK(syllables >= 5 && syllables <= 8);
  CHECK(bank.sampleFrames(cl::SfxBank::kCrowdLaugh) > bank.sampleFrames(cl::SfxBank::kLaugh));
  CHECK(bank.sampleFrames(cl::SfxBank::kApplause) >= 3 * sr);

  // A drum roll builds up: the last second before the crash is louder than the first.
  const std::vector<float> roll = renderSlot(bank, cl::SfxBank::kDrumRoll);
  CHECK(peakOf(roll, static_cast<size_t>(sr) * 2, static_cast<size_t>(sr) * 3 + sr / 5 * 2) >
        peakOf(roll, 0, static_cast<size_t>(sr)));

  // Same input, same sound, on every run.
  cl::SfxBank again;
  again.prepare(48000.0f);
  bool identical = true;
  for (int slot : {static_cast<int>(cl::SfxBank::kCrowdLaugh), static_cast<int>(cl::SfxBank::kSting), static_cast<int>(cl::SfxBank::kCheer)}) {
    identical = identical && renderSlot(bank, slot) == renderSlot(again, slot);
  }
  CHECK(identical);

  // Lengths follow the sample rate, so a 44.1 kHz device gets the same sounds.
  cl::SfxBank low;
  low.prepare(44100.0f);
  for (int slot = cl::SfxBank::kLaugh; slot < cl::SfxBank::kSlots; ++slot) {
    const double ratio = static_cast<double>(low.sampleFrames(slot)) / static_cast<double>(bank.sampleFrames(slot));
    CHECK(std::fabs(ratio - 44100.0 / 48000.0) < 0.01);
  }

  // Mashing a pad never overloads the voices and never leaves the valid range.
  cl::SfxBank mash;
  mash.prepare(48000.0f);
  for (int i = 0; i < 60; ++i) mash.trigger(cl::SfxBank::kLaugh + (i % 16), 2.0f);
  mash.trigger(-1, 1.0f);
  mash.trigger(cl::SfxBank::kSlots, 1.0f);
  std::vector<float> block(2 * 480);
  bool ok = true;
  for (int i = 0; i < 400; ++i) {
    mash.render(block.data(), 480);
    for (float v : block) ok = ok && std::isfinite(v);
  }
  CHECK(ok);
}

int firstAbove(const std::vector<float>& v, float threshold) {
  for (size_t i = 0; i < v.size(); ++i) {
    if (std::fabs(v[i]) > threshold) return static_cast<int>(i);
  }
  return -1;
}

void testCoreRecordingOffset() {
  std::puts("EngineCore recording + latency compensation");
  Rig rig;
  rig.core.setMixerParam(cl::EngineCore::kBackingGain, 1.0f);
  rig.core.setRecordOffsetFrames(480);

  const std::string path = tempPath("offset.wav");
  CHECK(rig.core.recorder().start(path, 48000, cl::WavSampleFormat::kFloat32) == cl::Recorder::kOk);

  // Backing = one impulse of 0.5 on both channels. Keep the queue fed so playback starts at once.
  const int impulseAt = 6000;
  std::vector<float> backing(static_cast<size_t>(rig.block) * 2, 0.0f);
  rig.core.pushBacking(std::vector<float>(2 * 4000, 0.0f).data(), 4000);
  int fedUntil = 0;
  std::vector<float> mic(24000, 0.0f);
  mic[3000] = 0.4f;  // a vocal impulse

  rig.run(mic, [&](int) {
    std::vector<float> b(static_cast<size_t>(rig.block) * 2, 0.0f);
    for (int k = 0; k < rig.block; ++k) {
      // backing frame index in the *playback* timeline = fedUntil + k - 4000 (the lead is silence)
      if (fedUntil + k - 4000 == impulseAt) b[static_cast<size_t>(k) * 2] = b[static_cast<size_t>(k) * 2 + 1] = 0.5f;
    }
    fedUntil += rig.block;
    rig.core.pushBacking(b.data(), static_cast<size_t>(rig.block));
  });
  rig.core.recorder().stop();

  std::vector<uint8_t> raw;
  readWholeFile(path, &raw);
  std::remove(path.c_str());
  const size_t hdr = cl::wavHeaderSize(cl::WavSampleFormat::kFloat32);
  std::vector<float> recL, recR;
  for (size_t o = hdr; o + 8 <= raw.size(); o += 8) {
    float l, r;
    std::memcpy(&l, &raw[o], 4);
    std::memcpy(&r, &raw[o + 4], 4);
    recL.push_back(l);
    recR.push_back(r);
  }
  CHECK(recL.size() == 24000);

  // Monitor output: voice impulse at 3000, backing impulse at m. Recording: voice at 3000 (not delayed),
  // backing at m + 480 (delayed by the offset).
  const int voiceMon = firstAbove(rig.outL, 0.3f);
  CHECK(voiceMon == 3000);

  std::vector<float> monBacking = rig.outL;
  std::vector<float> recBacking = recL;
  monBacking[3000] = 0.0f;
  recBacking[3000] = 0.0f;
  const int backingMon = firstAbove(monBacking, 0.3f);
  const int backingRec = firstAbove(recBacking, 0.3f);
  CHECK(backingMon > 0);
  CHECK(backingRec == backingMon + 480);
  CHECK_NEAR(recL[3000], 0.4f, 1e-3);
  CHECK_NEAR(recL[static_cast<size_t>(backingRec)], 0.5f, 1e-3);
  CHECK(recL == recR);
}

void testCoreProbeLoopback() {
  std::puts("EngineCore latency probe (simulated loopback)");
  Rig rig;
  CHECK(rig.core.startProbe());
  CHECK(rig.core.probeState() == cl::EngineCore::kProbeCapturing);
  CHECK(!rig.core.startProbe());  // already running

  const int delay = 1000;  // simulated hardware round trip in frames
  std::mt19937 rng(9);
  std::uniform_real_distribution<float> noise(-0.005f, 0.005f);

  std::vector<float> out(static_cast<size_t>(rig.block) * 2);
  std::vector<float> mic(static_cast<size_t>(rig.block));
  size_t t = 0;
  int guard = 0;
  while (rig.core.probeState() == cl::EngineCore::kProbeCapturing && guard++ < 2000) {
    for (int k = 0; k < rig.block; ++k) {
      const long src = static_cast<long>(t) + k - delay;
      mic[static_cast<size_t>(k)] = (src >= 0 ? 0.3f * rig.outL[static_cast<size_t>(src)] : 0.0f) + noise(rng);
    }
    rig.core.process(mic.data(), out.data(), rig.block);
    for (int k = 0; k < rig.block; ++k) rig.outL.push_back(out[static_cast<size_t>(k) * 2]);
    t += static_cast<size_t>(rig.block);
  }
  CHECK(rig.core.probeState() == cl::EngineCore::kProbeDone);
  CHECK(peakOf(rig.outL, 0, rig.outL.size()) <= 0.51f);  // the burst replaced the normal output

  cl::probe::Result res;
  CHECK(rig.core.finishProbe(&res));
  CHECK(res.ok);
  CHECK_NEAR(res.lagFrames, delay, 1.0);
  CHECK_NEAR(rig.core.measuredRttMs(), 1000.0 * delay / 48000.0, 0.05);
  CHECK(rig.core.probeState() == cl::EngineCore::kProbeIdle);
  CHECK(!rig.core.finishProbe(&res));
}

void testLogger() {
  std::puts("EngineLogger");
  const std::string path = tempPath("engine.log");
  std::remove(path.c_str());
  cl::EngineLogger& log = cl::EngineLogger::instance();
  log.init(path);
  log.log(cl::LogLevel::Info, "Test", "hello %d", 42);
  log.logRt(cl::RtEvent::OutputXRun, 3, 384);
  log.logRt(cl::RtEvent::BufferGrow, 384, 576);
  log.flush();

  std::vector<uint8_t> raw;
  readWholeFile(path, &raw);
  const std::string text(raw.begin(), raw.end());
  CHECK(text.find("[I][Test] hello 42") != std::string::npos);
  CHECK(text.find("XRUN output: total=3 bufferFrames=384") != std::string::npos);
  CHECK(text.find("Output buffer grown 384 -> 576 frames") != std::string::npos);
  log.shutdown();
  std::remove(path.c_str());
}

void testCpuBudget() {
  std::puts("CPU budget");
  Rig rig;
  rig.core.chain().setEnabled(cl::kSlotGate, true);
  rig.core.chain().setEnabled(cl::kSlotCompressor, true);
  std::vector<float> mic = sine(220.0f, 0.5f, 192);
  std::vector<float> out(384);
  const int blocks = 20000;  // ~80 s of audio at 192 frames
  const auto t0 = std::chrono::steady_clock::now();
  for (int i = 0; i < blocks; ++i) rig.core.process(mic.data(), out.data(), 192);
  const auto t1 = std::chrono::steady_clock::now();
  const double perBlockUs = std::chrono::duration<double, std::micro>(t1 - t0).count() / blocks;
  const double budgetUs = 192.0 / 48000.0 * 1e6;
  std::printf("  %.1f us per 192-frame block (%.2f%% of the %.0f us period)\n", perBlockUs,
              100.0 * perBlockUs / budgetUs, budgetUs);
  CHECK(perBlockUs < budgetUs * 0.25);
}

}  // namespace

int main() {
  testSpscRing();
  testMicFifo();
  testNoiseGate();
  testCompressor();
  testLimiter();
  testDspChain();
  testWavHeader();
  testRecorderFormats();
  testProbeAnalysis();
  testCoreVoicePath();
  testCoreBacking();
  testCoreSfx();
  testLiveSfxPads();
  testCoreRecordingOffset();
  testCoreProbeLoopback();
  testLogger();
  testCpuBudget();

  std::printf("\n%d checks, %d failures\n", g_checks, g_failures);
  return g_failures == 0 ? 0 : 1;
}
