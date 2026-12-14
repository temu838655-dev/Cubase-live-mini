#include "dsp/SfxLive.h"

#include <cmath>

#include "dsp/Biquad.h"
#include "dsp/Common.h"
#include "dsp/SfxBank.h"
#include "dsp/SfxSynth.h"

namespace cl {

namespace {

using synth::Rng;
using synth::StereoBus;
using synth::Vowel;
using synth::VowelVoice;

constexpr float kTwoPi = 2.0f * kPi;
constexpr int kCoefStep = 24;

int secToFrames(float seconds, float sr) { return std::max(1, static_cast<int>(seconds * sr)); }

// ---------------------------------------------------------------------------------------------
// Laughter
// ---------------------------------------------------------------------------------------------

struct LaughSpec {
  float f0;
  int syllables;
  float period;
  float level;
  float pan;
  float decay;
  float start;
  uint32_t seed;
};

/** "ha-ha-ha": aspirated /a/ syllables, pitch falling both inside a syllable and across the laugh. */
void addLaugh(StereoBus& bus, float sr, const LaughSpec& p) {
  constexpr int kMaxSyllables = 12;
  const int n = std::min(p.syllables, kMaxSyllables);
  float t0[kMaxSyllables];
  float dur[kMaxSyllables];
  float amp[kMaxSyllables];
  float acc = 0.0f;
  for (int k = 0; k < n; ++k) {
    const float per = p.period * (1.0f + 0.06f * static_cast<float>(k));
    t0[k] = acc;
    dur[k] = per * 0.6f;
    amp[k] = p.level * std::pow(p.decay, static_cast<float>(k));
    acc += per;
  }

  const int start = static_cast<int>(p.start * sr);
  const int total = static_cast<int>((acc + 0.2f) * sr);
  float gl, gr;
  synth::panGains(p.pan, &gl, &gr);

  VowelVoice voice(sr, p.seed, 0.37f);
  voice.setVowel(synth::kVowelA, synth::formantScale(p.f0));

  int k = 0;
  float voiced = 0.0f;
  float breath = 0.0f;
  float f0 = p.f0;
  for (int i = 0; i < total; ++i) {
    if (i % kCoefStep == 0) {
      const float t = static_cast<float>(i) / sr;
      while (k + 1 < n && t >= t0[k + 1]) ++k;
      const float tau = t - t0[k];
      voiced = 0.0f;
      breath = 0.0f;
      if (tau < dur[k]) {
        const float a = std::min(tau / 0.012f, 1.0f);
        const float rel = clampf((dur[k] - tau) / 0.02f, 0.0f, 1.0f);
        voiced = amp[k] * a * rel * std::exp(-tau / (2.2f * dur[k]));
        breath = amp[k] * (1.0f * std::exp(-tau / 0.02f) + 0.12f * a * rel);
      }
      const float glide = 1.0f + 0.1f * std::exp(-tau / 0.035f) - 0.06f * clampf(tau / dur[k], 0.0f, 1.0f);
      f0 = p.f0 * (1.0f - 0.03f * static_cast<float>(k)) * glide;
    }
    bus.add(start + i, voice.process(f0, voiced, breath), gl, gr);
  }
}

std::vector<float> synthLaugh(float sr) {
  StereoBus bus(secToFrames(1.6f, sr));
  addLaugh(bus, sr, LaughSpec{235.0f, 6, 0.19f, 1.0f, 0.0f, 0.86f, 0.02f, 3});
  std::vector<float> out = std::move(bus.data());
  synth::setLevel(out, 0.16f, 0.9f);
  return out;
}

std::vector<float> synthCrowdLaugh(float sr) {
  StereoBus bus(secToFrames(2.9f, sr));
  Rng rng(77);
  const float pitches[8] = {120.0f, 140.0f, 165.0f, 190.0f, 215.0f, 245.0f, 280.0f, 320.0f};
  for (int v = 0; v < 8; ++v) {
    LaughSpec s;
    s.f0 = pitches[v] * rng.range(0.97f, 1.03f);
    s.syllables = 5 + static_cast<int>(rng.unipolar() * 3.99f);
    s.period = rng.range(0.16f, 0.23f);
    s.level = rng.range(0.5f, 1.0f);
    s.pan = rng.range(-0.9f, 0.9f);
    s.decay = 0.9f;
    s.start = rng.range(0.0f, 0.22f);
    s.seed = 100u + static_cast<uint32_t>(v);
    addLaugh(bus, sr, s);
  }
  std::vector<float> out = std::move(bus.data());
  synth::setLevel(out, 0.15f, 0.9f);
  return out;
}

// ---------------------------------------------------------------------------------------------
// Applause
// ---------------------------------------------------------------------------------------------

/** A crowd of hands: bursts of band-passed noise, density swelling in and fading out. */
void addClapping(StereoBus& bus, float sr, float startSec, float durSec, float peakDensity, uint32_t seed) {
  const int start = static_cast<int>(startSec * sr);
  const int total = static_cast<int>(durSec * sr);
  const float fade = std::min(0.8f, durSec * 0.4f);
  const float swell = std::min(0.35f, durSec * 0.25f);
  const float decay = std::exp(-1.0f / (0.0035f * sr));

  for (int ch = 0; ch < 2; ++ch) {
    Rng rng(seed + static_cast<uint32_t>(ch) * 977u);
    Biquad low;
    Biquad high;
    low.setBandpass(1100.0f, 0.8f, sr);
    high.setBandpass(2900.0f, 0.8f, sr);
    float envLow = 0.0f;
    float envHigh = 0.0f;
    for (int i = 0; i < total; ++i) {
      const float t = static_cast<float>(i) / sr;
      const float shape = synth::smoothstep(t / swell) * (1.0f - synth::smoothstep((t - (durSec - fade)) / fade));
      if (rng.unipolar() < peakDensity * (0.15f + 0.85f * shape) / sr) {
        const float amp = rng.range(0.3f, 1.0f);
        const float w = rng.unipolar();
        envLow += amp * (1.0f - w);
        envHigh += amp * w;
      }
      envLow *= decay;
      envHigh *= decay;
      const float s = low.process(rng.bipolar()) * envLow + high.process(rng.bipolar()) * envHigh +
                      0.02f * shape * low.process(rng.bipolar());
      bus.add(start + i, s, ch == 0 ? 1.0f : 0.0f, ch == 0 ? 0.0f : 1.0f);
    }
  }
}

// ---------------------------------------------------------------------------------------------
// Crowd vowels (cheer, ooh, aww, boo)
// ---------------------------------------------------------------------------------------------

struct CrowdSpec {
  int voices;
  float f0Lo;
  float f0Hi;
  Vowel a;
  Vowel b;
  float morph;
  float pitchStart;
  float pitchPeak;
  float pitchEnd;
  float peakAt;
  float attack;
  float hold;
  float duration;
  float breath;
  float spread;
  float vibDepth;
  uint32_t seed;
};

void addCrowd(StereoBus& bus, float sr, const CrowdSpec& c, float startSec) {
  Rng rng(c.seed);
  const int voiceFrames = static_cast<int>((c.duration + 0.1f) * sr);
  for (int v = 0; v < c.voices; ++v) {
    const float u = c.voices > 1 ? static_cast<float>(v) / static_cast<float>(c.voices - 1) : 0.5f;
    const float f0Base = c.f0Lo * std::pow(c.f0Hi / c.f0Lo, clampf(u + rng.range(-0.08f, 0.08f), 0.0f, 1.0f));
    const int onset = static_cast<int>((startSec + rng.range(0.0f, c.spread)) * sr);
    const float level = rng.range(0.55f, 1.0f);
    float gl, gr;
    synth::panGains(rng.range(-0.85f, 0.85f), &gl, &gr);
    const float vibRate = rng.range(4.8f, 6.2f);
    const float vibPhase = rng.range(0.0f, kTwoPi);
    const float tune = rng.range(0.985f, 1.015f);
    const float scale = synth::formantScale(f0Base) * rng.range(0.96f, 1.04f);

    VowelVoice voice(sr, c.seed * 31u + static_cast<uint32_t>(v) * 7u + 1u, rng.unipolar());
    voice.setVowel(c.a, scale);

    float env = 0.0f;
    float f0 = f0Base;
    for (int j = 0; j < voiceFrames; ++j) {
      if (j % kCoefStep == 0) {
        const float tau = static_cast<float>(j) / sr;
        const float m = synth::smoothstep(tau / c.morph);
        Vowel cur;
        for (int k = 0; k < 3; ++k) cur.f[k] = synth::lerp(c.a.f[k], c.b.f[k], m);
        voice.setVowel(cur, scale);

        env = synth::smoothstep(tau / c.attack);
        if (tau > c.hold) env *= 1.0f - synth::smoothstep((tau - c.hold) / std::max(c.duration - c.hold, 0.05f));
        if (tau >= c.duration) env = 0.0f;

        float contour;
        if (tau < c.peakAt) {
          contour = synth::lerp(c.pitchStart, c.pitchPeak, synth::smoothstep(tau / c.peakAt));
        } else {
          contour = synth::lerp(c.pitchPeak, c.pitchEnd, clampf((tau - c.peakAt) / (c.duration - c.peakAt), 0.0f, 1.0f));
        }
        const float vib = 1.0f + c.vibDepth * std::sin(vibPhase + kTwoPi * vibRate * tau) * synth::smoothstep(tau / 0.3f);
        f0 = f0Base * tune * contour * vib;
      }
      bus.add(onset + j, voice.process(f0, env * level, c.breath * env * level), gl, gr);
    }
  }
}

std::vector<float> renderCrowd(float sr, const CrowdSpec& spec, float rms) {
  StereoBus bus(secToFrames(spec.spread + spec.duration + 0.15f, sr));
  addCrowd(bus, sr, spec, 0.0f);
  std::vector<float> out = std::move(bus.data());
  synth::setLevel(out, rms, 0.9f);
  return out;
}

std::vector<float> synthCheer(float sr) {
  CrowdSpec c{};
  c.voices = 9;
  c.f0Lo = 140.0f;
  c.f0Hi = 430.0f;
  c.a = synth::kVowelU;
  c.b = Vowel{{620.0f, 1000.0f, 2600.0f}};
  c.morph = 0.28f;
  c.pitchStart = 0.8f;
  c.pitchPeak = 1.15f;
  c.pitchEnd = 1.0f;
  c.peakAt = 0.3f;
  c.attack = 0.07f;
  c.hold = 1.0f;
  c.duration = 1.7f;
  c.breath = 0.3f;
  c.spread = 0.18f;
  c.vibDepth = 0.008f;
  c.seed = 18;
  std::vector<float> voices = renderCrowd(sr, c, 0.13f);

  StereoBus clap(secToFrames(2.5f, sr));
  addClapping(clap, sr, 0.05f, 2.3f, 300.0f, 5150u);
  std::vector<float> hands = std::move(clap.data());
  synth::setLevel(hands, 0.07f, 1.0f);

  std::vector<float> out(std::max(voices.size(), hands.size()), 0.0f);
  for (size_t i = 0; i < voices.size(); ++i) out[i] += voices[i];
  for (size_t i = 0; i < hands.size(); ++i) out[i] += hands[i];
  synth::setLevel(out, 0.15f, 0.9f);
  return out;
}

std::vector<float> synthOoh(float sr) {
  CrowdSpec c{};
  c.voices = 7;
  c.f0Lo = 150.0f;
  c.f0Hi = 380.0f;
  c.a = Vowel{{420.0f, 850.0f, 2400.0f}};
  c.b = Vowel{{480.0f, 900.0f, 2500.0f}};
  c.morph = 0.3f;
  c.pitchStart = 0.88f;
  c.pitchPeak = 1.12f;
  c.pitchEnd = 0.96f;
  c.peakAt = 0.18f;
  c.attack = 0.06f;
  c.hold = 0.55f;
  c.duration = 1.15f;
  c.breath = 0.2f;
  c.spread = 0.09f;
  c.vibDepth = 0.008f;
  c.seed = 19;
  return renderCrowd(sr, c, 0.14f);
}

std::vector<float> synthAww(float sr) {
  CrowdSpec c{};
  c.voices = 7;
  c.f0Lo = 170.0f;
  c.f0Hi = 400.0f;
  c.a = synth::kVowelAw;
  c.b = Vowel{{520.0f, 900.0f, 2450.0f}};
  c.morph = 1.0f;
  c.pitchStart = 1.0f;
  c.pitchPeak = 1.12f;
  c.pitchEnd = 0.78f;
  c.peakAt = 0.2f;
  c.attack = 0.08f;
  c.hold = 0.9f;
  c.duration = 1.7f;
  c.breath = 0.18f;
  c.spread = 0.12f;
  c.vibDepth = 0.012f;
  c.seed = 20;
  return renderCrowd(sr, c, 0.14f);
}

std::vector<float> synthBoo(float sr) {
  CrowdSpec c{};
  c.voices = 8;
  c.f0Lo = 85.0f;
  c.f0Hi = 170.0f;
  c.a = synth::kVowelU;
  c.b = Vowel{{300.0f, 700.0f, 2200.0f}};
  c.morph = 1.0f;
  c.pitchStart = 1.0f;
  c.pitchPeak = 1.0f;
  c.pitchEnd = 0.86f;
  c.peakAt = 0.2f;
  c.attack = 0.15f;
  c.hold = 1.1f;
  c.duration = 1.7f;
  c.breath = 0.35f;
  c.spread = 0.18f;
  c.vibDepth = 0.01f;
  c.seed = 21;
  return renderCrowd(sr, c, 0.14f);
}

// ---------------------------------------------------------------------------------------------
// Drums and cymbals
// ---------------------------------------------------------------------------------------------

/** Pitched drum body: a sine falling from f0 to f1. */
void addThump(StereoBus& bus, float sr, float startSec, float f0, float f1, float tau, float level, float length) {
  const int start = static_cast<int>(startSec * sr);
  const int n = static_cast<int>(length * sr);
  float phase = 0.0f;
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    const float f = f1 + (f0 - f1) * std::exp(-t / (tau * 0.4f));
    phase += kTwoPi * f / sr;
    bus.addMono(start + i, std::sin(phase) * std::exp(-t / tau) * level);
  }
}

void addSnare(StereoBus& bus, float sr, float startSec, float level, float toneHz, float decay, uint32_t seed) {
  const int start = static_cast<int>(startSec * sr);
  const int n = static_cast<int>(decay * 5.0f * sr);
  Rng rng(seed);
  Biquad hp;
  hp.setHighpass(1800.0f, 0.7f, sr);
  float phase = 0.0f;
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    phase += kTwoPi * toneHz / sr;
    const float noise = hp.process(rng.bipolar()) * std::exp(-t / decay);
    const float tone = std::sin(phase) * std::exp(-t / (decay * 0.6f)) * 0.5f;
    bus.addMono(start + i, (noise + tone) * level);
  }
}

void addCymbal(StereoBus& bus, float sr, float startSec, float level, float decay, uint32_t seed) {
  static const float kMetal[6] = {205.3f, 304.4f, 369.6f, 522.7f, 540.0f, 800.0f};
  const int start = static_cast<int>(startSec * sr);
  const int n = static_cast<int>(decay * 6.0f * sr);
  Rng rng(seed);
  Biquad hp;
  Biquad lp;
  hp.setHighpass(4200.0f, 0.7f, sr);
  lp.setLowpass(12000.0f, 0.7f, sr);
  float phase[6] = {0, 0, 0, 0, 0, 0};
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    float metal = 0.0f;
    for (int k = 0; k < 6; ++k) {
      phase[k] += kMetal[k] / sr;
      if (phase[k] >= 1.0f) phase[k] -= 1.0f;
      metal += phase[k] < 0.5f ? 1.0f : -1.0f;
    }
    const float s = lp.process(hp.process(0.5f * rng.bipolar() + 0.12f * metal));
    const float env = std::min(1.0f, t / 0.002f) * std::exp(-t / decay);
    bus.addMono(start + i, s * env * level);
  }
}

std::vector<float> synthRimshot(float sr) {
  StereoBus bus(secToFrames(1.8f, sr));
  addThump(bus, sr, 0.0f, 210.0f, 120.0f, 0.1f, 0.9f, 0.35f);
  addSnare(bus, sr, 0.0f, 0.8f, 220.0f, 0.05f, 31);
  addThump(bus, sr, 0.17f, 150.0f, 80.0f, 0.12f, 1.0f, 0.4f);
  addSnare(bus, sr, 0.17f, 0.7f, 180.0f, 0.05f, 32);
  addCymbal(bus, sr, 0.46f, 0.9f, 0.3f, 33);
  std::vector<float> out = std::move(bus.data());
  synth::setLevel(out, 0.12f, 0.88f);
  return out;
}

std::vector<float> synthDrumRoll(float sr) {
  StereoBus bus(secToFrames(3.1f, sr));
  Rng rng(41);
  float t = 0.0f;
  int hit = 0;
  const float rollEnd = 1.65f;
  while (t < rollEnd) {
    const float x = t / rollEnd;
    const float level = (0.18f + 0.82f * x * x) * rng.range(0.75f, 1.0f);
    addSnare(bus, sr, t, level, 200.0f, 0.022f, 500u + static_cast<uint32_t>(hit));
    t += (0.05f - 0.027f * x) * rng.range(0.9f, 1.1f);
    ++hit;
  }
  addThump(bus, sr, rollEnd, 120.0f, 48.0f, 0.2f, 0.6f, 0.6f);
  addSnare(bus, sr, rollEnd, 0.9f, 200.0f, 0.06f, 600);
  addCymbal(bus, sr, rollEnd, 1.0f, 0.7f, 601);
  std::vector<float> out = std::move(bus.data());
  synth::setLevel(out, 0.11f, 0.88f);
  return out;
}

// ---------------------------------------------------------------------------------------------
// Brass
// ---------------------------------------------------------------------------------------------

struct BrassNote {
  float f;
  float start;
  float len;
  float level;
  float attack;
  float decayTau;
  float cutLo;
  float cutHi;
  bool wah;
  float glideEnd;
  float vibRate;
  float vibDepth;
};

/** Three detuned PolyBLEP saws through a low-pass whose cutoff follows the note's brightness. */
void addBrass(StereoBus& bus, float sr, const BrassNote& b) {
  const int start = static_cast<int>(b.start * sr);
  const int n = static_cast<int>(b.len * sr);
  const float detune[3] = {1.0f, std::pow(2.0f, 9.0f / 1200.0f), std::pow(2.0f, -9.0f / 1200.0f)};
  synth::Saw osc[3] = {synth::Saw(0.0f), synth::Saw(0.31f), synth::Saw(0.67f)};
  const float release = std::min(0.12f, b.len * 0.3f);
  Biquad lp;
  float env = 0.0f;
  float f = b.f;
  for (int i = 0; i < n; ++i) {
    if (i % 32 == 0) {
      const float tau = static_cast<float>(i) / sr;
      const float x = tau / b.len;
      env = std::min(tau / b.attack, 1.0f) * std::exp(-tau / b.decayTau) * clampf((b.len - tau) / release, 0.0f, 1.0f);
      const float bright = b.wah ? std::pow(std::sin(kPi * clampf(x, 0.0f, 1.0f)), 0.6f) : env;
      lp.setLowpass(synth::lerp(b.cutLo, b.cutHi, bright), 0.9f, sr);
      const float glideT = x > 0.45f ? synth::smoothstep((x - 0.45f) / 0.55f) : 0.0f;
      const float vib = 1.0f + b.vibDepth * std::sin(kTwoPi * b.vibRate * tau) * synth::smoothstep(tau / 0.3f);
      f = b.f * std::pow(b.glideEnd, glideT) * vib;
    }
    float s = 0.0f;
    for (int k = 0; k < 3; ++k) s += osc[k].next(f * detune[k], sr);
    bus.addMono(start + i, lp.process(s * (1.0f / 3.0f)) * env * b.level);
  }
}

BrassNote brass(float f, float start, float len, float level) {
  BrassNote b{};
  b.f = f;
  b.start = start;
  b.len = len;
  b.level = level;
  b.attack = 0.03f;
  b.decayTau = 10.0f;
  b.cutLo = 350.0f;
  b.cutHi = 2400.0f;
  b.wah = false;
  b.glideEnd = 1.0f;
  b.vibRate = 5.0f;
  b.vibDepth = 0.0f;
  return b;
}

std::vector<float> synthSadTrombone(float sr) {
  StereoBus bus(secToFrames(3.2f, sr));
  const float notes[4] = {233.1f, 220.0f, 207.7f, 196.0f};
  const float starts[4] = {0.0f, 0.42f, 0.84f, 1.26f};
  const float lens[4] = {0.36f, 0.36f, 0.36f, 1.7f};
  for (int i = 0; i < 4; ++i) {
    BrassNote b = brass(notes[i], starts[i], lens[i], 1.0f);
    b.wah = true;
    b.cutLo = 260.0f;
    b.cutHi = 1500.0f;
    b.attack = 0.05f;
    if (i == 3) {
      b.glideEnd = 0.84f;
      b.vibDepth = 0.02f;
      b.decayTau = 2.5f;
    }
    addBrass(bus, sr, b);
  }
  std::vector<float> out = std::move(bus.data());
  synth::setLevel(out, 0.14f, 0.9f);
  return out;
}

std::vector<float> synthTaDa(float sr) {
  StereoBus bus(secToFrames(1.8f, sr));
  const float ta[3] = {392.0f, 523.3f, 659.3f};
  for (float f : ta) {
    BrassNote b = brass(f, 0.0f, 0.17f, 0.8f);
    b.attack = 0.012f;
    b.cutLo = 900.0f;
    b.cutHi = 4200.0f;
    addBrass(bus, sr, b);
  }
  const float da[4] = {523.3f, 659.3f, 784.0f, 1046.5f};
  for (float f : da) {
    BrassNote b = brass(f, 0.21f, 1.4f, 1.0f);
    b.attack = 0.012f;
    b.decayTau = 0.9f;
    b.cutLo = 1100.0f;
    b.cutHi = 4800.0f;
    b.vibRate = 5.5f;
    b.vibDepth = 0.004f;
    addBrass(bus, sr, b);
  }
  std::vector<float> out = std::move(bus.data());
  synth::setLevel(out, 0.13f, 0.9f);
  return out;
}

std::vector<float> synthSting(float sr) {
  StereoBus bus(secToFrames(3.0f, sr));
  const float f[3] = {164.8f, 164.8f, 123.5f};
  const float start[3] = {0.0f, 0.48f, 0.96f};
  const float len[3] = {0.42f, 0.42f, 2.0f};
  for (int i = 0; i < 3; ++i) {
    BrassNote b = brass(f[i], start[i], len[i], 1.0f);
    b.attack = 0.012f;
    b.cutLo = 300.0f;
    b.cutHi = 2600.0f;
    b.decayTau = i == 2 ? 0.8f : 0.22f;
    addBrass(bus, sr, b);
    BrassNote sub = brass(f[i] * 0.5f, start[i], len[i], 0.45f);
    sub.attack = 0.012f;
    sub.cutLo = 200.0f;
    sub.cutHi = 600.0f;
    sub.decayTau = b.decayTau;
    addBrass(bus, sr, sub);
    addThump(bus, sr, start[i], 95.0f, 48.0f, 0.18f, 0.55f, 0.5f);
  }
  addCymbal(bus, sr, 0.96f, 0.4f, 0.9f, 91);
  std::vector<float> out = std::move(bus.data());
  synth::setLevel(out, 0.14f, 0.9f);
  return out;
}

// ---------------------------------------------------------------------------------------------
// Game-show and cartoon sounds
// ---------------------------------------------------------------------------------------------

void addBell(StereoBus& bus, float sr, float startSec, float f, float level, float decay) {
  static const float ratios[4] = {1.0f, 2.0f, 3.0f, 4.2f};
  static const float amps[4] = {1.0f, 0.4f, 0.18f, 0.08f};
  static const float decays[4] = {1.0f, 0.6f, 0.35f, 0.2f};
  const int start = static_cast<int>(startSec * sr);
  const int n = static_cast<int>(decay * 4.0f * sr);
  for (int p = 0; p < 4; ++p) {
    const float fp = f * ratios[p];
    if (fp > sr * 0.45f) continue;
    for (int i = 0; i < n; ++i) {
      const float t = static_cast<float>(i) / sr;
      const float env = std::min(1.0f, t / 0.004f) * std::exp(-t / (decay * decays[p]));
      bus.addMono(start + i, amps[p] * std::sin(kTwoPi * fp * t) * env * level);
    }
  }
}

std::vector<float> synthDing(float sr) {
  StereoBus bus(secToFrames(1.9f, sr));
  addBell(bus, sr, 0.0f, 1568.0f, 0.8f, 0.45f);
  addBell(bus, sr, 0.17f, 2093.0f, 1.0f, 0.55f);
  std::vector<float> out = std::move(bus.data());
  synth::setLevel(out, 0.12f, 0.85f);
  return out;
}

std::vector<float> synthBuzzer(float sr) {
  const int n = secToFrames(0.95f, sr);
  std::vector<float> out(static_cast<size_t>(n), 0.0f);
  synth::Saw a(0.0f);
  synth::Saw b(0.5f);
  Biquad lp;
  lp.setLowpass(2200.0f, 0.8f, sr);
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    const float trem = 1.0f - 0.18f * (0.5f + 0.5f * std::sin(kTwoPi * 38.0f * t));
    const float env = std::min(1.0f, t / 0.006f) * clampf((0.95f - t) / 0.06f, 0.0f, 1.0f);
    const float s = a.next(110.0f, sr) + 0.8f * b.next(113.5f, sr);
    out[static_cast<size_t>(i)] = lp.process(s) * trem * env;
  }
  std::vector<float> st = synth::toStereo(out);
  synth::setLevel(st, 0.14f, 0.85f);
  return st;
}

std::vector<float> synthSlideWhistle(float sr) {
  const float rise = 0.55f;
  const float hold = 0.07f;
  const float fall = 0.32f;
  const float total = rise + hold + fall + 0.05f;
  const int n = secToFrames(total, sr);
  std::vector<float> out(static_cast<size_t>(n), 0.0f);
  Rng rng(61);
  Biquad air;
  air.setBandpass(2400.0f, 1.0f, sr);
  float phase = 0.0f;
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    float f;
    if (t < rise) {
      f = 350.0f * std::pow(5.5f, t / rise);
    } else if (t < rise + hold) {
      f = 1925.0f;
    } else {
      f = 1925.0f * std::pow(600.0f / 1925.0f, clampf((t - rise - hold) / fall, 0.0f, 1.0f));
    }
    f *= 1.0f + 0.012f * std::sin(kTwoPi * 6.0f * t) * synth::smoothstep(t / 0.3f);
    phase += kTwoPi * f / sr;
    const float env = std::min(1.0f, t / 0.02f) * clampf((total - 0.05f - t) / 0.06f, 0.0f, 1.0f);
    out[static_cast<size_t>(i)] = (std::sin(phase) + 0.12f * std::sin(2.0f * phase) + 0.05f * air.process(rng.bipolar())) * env;
  }
  std::vector<float> st = synth::toStereo(out);
  synth::setLevel(st, 0.1f, 0.8f);
  return st;
}

std::vector<float> synthSiren(float sr) {
  const float total = 2.3f;
  const int n = secToFrames(total, sr);
  std::vector<float> out(static_cast<size_t>(n), 0.0f);
  float phase = 0.0f;
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    const float f = 800.0f + 450.0f * (0.5f - 0.5f * std::cos(kTwoPi * t / 1.1f));
    phase += kTwoPi * f / sr;
    const float env = synth::smoothstep(t / 0.15f) * (1.0f - synth::smoothstep((t - (total - 0.3f)) / 0.3f));
    out[static_cast<size_t>(i)] = (std::sin(phase) + 0.33f * std::sin(3.0f * phase) + 0.2f * std::sin(5.0f * phase)) * env;
  }
  std::vector<float> st = synth::toStereo(out);
  synth::setLevel(st, 0.1f, 0.8f);
  return st;
}

std::vector<float> synthBoing(float sr) {
  const float total = 1.0f;
  const int n = secToFrames(total, sr);
  std::vector<float> out(static_cast<size_t>(n), 0.0f);
  Biquad lp;
  lp.setLowpass(3200.0f, 0.7f, sr);
  float phase = 0.0f;
  for (int i = 0; i < n; ++i) {
    const float t = static_cast<float>(i) / sr;
    float f = 300.0f + 300.0f * std::exp(-t / 0.28f) * std::sin(kTwoPi * 11.0f * t);
    f = std::max(f, 60.0f);
    phase += kTwoPi * f / sr;
    const float env = std::min(1.0f, t / 0.003f) * std::exp(-t / 0.4f) * clampf((total - t) / 0.05f, 0.0f, 1.0f);
    const float s = std::sin(phase) + 0.4f * std::sin(2.0f * phase) + 0.2f * std::sin(3.0f * phase);
    out[static_cast<size_t>(i)] = lp.process(s) * env;
  }
  std::vector<float> st = synth::toStereo(out);
  synth::setLevel(st, 0.14f, 0.85f);
  return st;
}

std::vector<float> renderLive(int slot, float sr) {
  switch (slot) {
    case SfxBank::kLaugh: return synthLaugh(sr);
    case SfxBank::kCrowdLaugh: return synthCrowdLaugh(sr);
    case SfxBank::kCheer: return synthCheer(sr);
    case SfxBank::kOoh: return synthOoh(sr);
    case SfxBank::kAww: return synthAww(sr);
    case SfxBank::kBoo: return synthBoo(sr);
    case SfxBank::kRimshot: return synthRimshot(sr);
    case SfxBank::kSadTrombone: return synthSadTrombone(sr);
    case SfxBank::kDing: return synthDing(sr);
    case SfxBank::kBuzzer: return synthBuzzer(sr);
    case SfxBank::kTaDa: return synthTaDa(sr);
    case SfxBank::kSlideWhistle: return synthSlideWhistle(sr);
    case SfxBank::kDrumRoll: return synthDrumRoll(sr);
    case SfxBank::kSting: return synthSting(sr);
    case SfxBank::kSiren: return synthSiren(sr);
    case SfxBank::kBoing: return synthBoing(sr);
    default: return {};
  }
}

}  // namespace

std::vector<float> synthApplauseSfx(float sr) {
  StereoBus bus(secToFrames(3.6f, sr));
  addClapping(bus, sr, 0.0f, 3.5f, 330.0f, 101u);
  std::vector<float> out = std::move(bus.data());
  synth::setLevel(out, 0.13f, 0.85f);
  synth::fadeTail(out, secToFrames(0.012f, sr));
  return out;
}

std::vector<float> synthLiveSfx(int slot, float sr) {
  std::vector<float> out = renderLive(slot, sr);
  synth::fadeTail(out, secToFrames(0.012f, sr));
  return out;
}

}  // namespace cl
