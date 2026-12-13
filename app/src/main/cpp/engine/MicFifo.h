#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <vector>

namespace cl {

/**
 * Elastic mono FIFO between the microphone callback (producer) and the output callback (consumer).
 *
 * The two audio streams run on independent clocks and the input arrives in lumps (for example 240
 * frames at a time) while the output asks for another size (for example 256). Reading the input
 * stream directly from the output callback therefore comes up short almost every time.
 * This FIFO absorbs both problems:
 *
 *  - the producer never blocks: it writes into a power-of-two ring and publishes a counter;
 *  - the consumer keeps the read head `target` frames behind the write head and always returns the
 *    full block it was asked for;
 *  - clock drift is cancelled by reading at a speed within +-0.4 % of real time (linear
 *    interpolation), steered by a smoothed fill level, so there is no dropped or repeated audio;
 *  - if the fill still runs dry (scheduling hiccup) the read side outputs silence while it refills
 *    and raises the target by one input chunk, so the next hiccup is absorbed.
 *
 * Producer methods: write(). Consumer methods: read(), plus the counters. prepare()/reset() are for
 * the control thread while both streams are stopped.
 */
class MicFifo {
 public:
  /** Not real-time. `chunkFrames` = input callback size, `blockFrames` = output callback size. */
  void prepare(int chunkFrames, int blockFrames, bool roomy) {
    chunk_ = std::max(chunkFrames, 32);
    block_ = std::max(blockFrames, 32);
    initialTarget_ = block_ + chunk_ + (roomy ? 2 * chunk_ : 16);
    maxTarget_ = initialTarget_ + 12 * chunk_;

    size_t cap = 8192;
    const size_t need = static_cast<size_t>(maxTarget_) * 4 + 1024;
    while (cap < need) cap <<= 1;
    buf_.assign(cap, 0.0f);
    mask_ = cap - 1;
    reset();
  }

  /** Not real-time. Both threads must be idle. */
  void reset() {
    written_.store(0, std::memory_order_relaxed);
    peak_.store(0.0f, std::memory_order_relaxed);
    seenChunk_.store(0, std::memory_order_relaxed);
    rpos_ = 0.0;
    primed_ = false;
    smoothLevel_ = 0.0;
    target_ = initialTarget_;
    cleanFrames_ = 0;
    lastSample_ = 0.0f;
    underruns_.store(0, std::memory_order_relaxed);
    overrunFrames_.store(0, std::memory_order_relaxed);
    relocks_.store(0, std::memory_order_relaxed);
    targetPublished_.store(target_, std::memory_order_relaxed);
  }

  // ---- producer (microphone callback) ----

  void write(const float* src, int frames) {
    if (frames <= 0 || buf_.empty()) return;
    const int64_t w = written_.load(std::memory_order_relaxed);
    float peak = 0.0f;
    for (int i = 0; i < frames; ++i) {
      const float s = src[i];
      buf_[static_cast<size_t>(w + i) & mask_] = s;
      const float a = std::fabs(s);
      if (a > peak) peak = a;
    }
    written_.store(w + frames, std::memory_order_release);
    if (peak > peak_.load(std::memory_order_relaxed)) peak_.store(peak, std::memory_order_relaxed);
    if (frames > seenChunk_.load(std::memory_order_relaxed)) seenChunk_.store(frames, std::memory_order_relaxed);
  }

  // ---- consumer (output callback) ----

  /** Always fills `frames` samples. Returns false when the block had to be (partly) silence. */
  bool read(float* dst, int frames) {
    if (frames <= 0) return true;
    if (buf_.empty()) {
      std::fill(dst, dst + frames, 0.0f);
      return false;
    }
    const int64_t w = written_.load(std::memory_order_acquire);
    double level = static_cast<double>(w) - rpos_;

    // The mic may deliver bigger lumps than its reported burst; make room for the largest one seen.
    const int chunk = std::max(chunk_, std::min(seenChunk_.load(std::memory_order_relaxed), 1024));
    const int minTarget = block_ + chunk + 16;
    if (target_ < minTarget) {
      target_ = std::min(minTarget, maxTarget_);
      targetPublished_.store(target_, std::memory_order_relaxed);
    }

    if (!primed_) {
      if (level < static_cast<double>(target_)) {
        std::fill(dst, dst + frames, 0.0f);
        return false;
      }
      rpos_ = static_cast<double>(w - target_);
      level = target_;
      smoothLevel_ = target_;
      primed_ = true;
    }

    // The producer ran far ahead (or we were stalled): jump back to the target instead of drifting.
    const double hardMax = static_cast<double>(target_) + 6.0 * chunk;
    if (level > hardMax) {
      overrunFrames_.fetch_add(static_cast<int64_t>(level - target_), std::memory_order_relaxed);
      relocks_.fetch_add(1, std::memory_order_relaxed);
      rpos_ = static_cast<double>(w - target_);
      level = target_;
      smoothLevel_ = target_;
    }

    smoothLevel_ += 0.02 * (level - smoothLevel_);
    const double err = smoothLevel_ - static_cast<double>(target_);
    const double adjust = std::clamp(err * kGain, -kMaxAdjust, kMaxAdjust);
    const double ratio = 1.0 + adjust;

    // The last frame needs sample idx and idx + 1 to exist.
    const double need = static_cast<double>(frames - 1) * ratio + 2.0;
    if (level < need) {
      // Play what is there, fade out, then refill before speaking again.
      const int avail = std::max(0, static_cast<int>((level - 2.0) / ratio));
      const int n = std::min(avail, frames);
      double pos = rpos_;
      for (int i = 0; i < n; ++i) {
        dst[i] = sampleAt(pos);
        pos += ratio;
      }
      float last = n > 0 ? dst[n - 1] : lastSample_;
      const int fade = std::min(frames - n, 64);
      for (int i = 0; i < fade; ++i) {
        dst[n + i] = last * (1.0f - static_cast<float>(i + 1) / static_cast<float>(fade));
      }
      std::fill(dst + n + fade, dst + frames, 0.0f);
      lastSample_ = 0.0f;
      rpos_ = pos;
      primed_ = false;
      underruns_.fetch_add(1, std::memory_order_relaxed);
      target_ = std::min(target_ + chunk, maxTarget_);
      targetPublished_.store(target_, std::memory_order_relaxed);
      cleanFrames_ = 0;
      return false;
    }

    double pos = rpos_;
    for (int i = 0; i < frames; ++i) {
      dst[i] = sampleAt(pos);
      pos += ratio;
    }
    rpos_ = pos;
    lastSample_ = dst[frames - 1];

    // After a long clean stretch give back some of the latency that earlier hiccups cost.
    cleanFrames_ += frames;
    if (cleanFrames_ > kCleanFramesBeforeShrink) {
      cleanFrames_ = 0;
      if (target_ > initialTarget_) {
        target_ = std::max(std::max(initialTarget_, minTarget), target_ - chunk / 4);
        targetPublished_.store(target_, std::memory_order_relaxed);
      }
    }
    return true;
  }

  // ---- counters (any thread) ----

  int64_t underruns() const { return underruns_.load(std::memory_order_relaxed); }
  int64_t overrunFrames() const { return overrunFrames_.load(std::memory_order_relaxed); }
  int64_t relocks() const { return relocks_.load(std::memory_order_relaxed); }
  int targetFrames() const { return targetPublished_.load(std::memory_order_relaxed); }
  int64_t framesWritten() const { return written_.load(std::memory_order_relaxed); }

  /** Largest mic sample since the previous call. */
  float takePeak() { return peak_.exchange(0.0f, std::memory_order_relaxed); }

 private:
  static constexpr double kGain = 1.5e-5;          // speed change per frame of level error
  static constexpr double kMaxAdjust = 0.004;      // +-0.4 % = about 7 cents
  static constexpr int kCleanFramesBeforeShrink = 48000 * 20;

  float sampleAt(double pos) const {
    const int64_t i = static_cast<int64_t>(pos);
    const float f = static_cast<float>(pos - static_cast<double>(i));
    const float a = buf_[static_cast<size_t>(i) & mask_];
    const float b = buf_[static_cast<size_t>(i + 1) & mask_];
    return a + (b - a) * f;
  }

  std::vector<float> buf_;
  size_t mask_ = 0;
  int chunk_ = 240;
  int block_ = 256;
  int initialTarget_ = 512;
  int maxTarget_ = 2500;

  alignas(64) std::atomic<int64_t> written_{0};
  std::atomic<float> peak_{0.0f};
  std::atomic<int> seenChunk_{0};

  // Consumer state.
  double rpos_ = 0.0;
  double smoothLevel_ = 0.0;
  bool primed_ = false;
  int target_ = 512;
  int64_t cleanFrames_ = 0;
  float lastSample_ = 0.0f;

  std::atomic<int64_t> underruns_{0};
  std::atomic<int64_t> overrunFrames_{0};
  std::atomic<int64_t> relocks_{0};
  std::atomic<int> targetPublished_{512};
};

}  // namespace cl
