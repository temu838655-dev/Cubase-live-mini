#include "io/Recorder.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <vector>

#include "dsp/Common.h"

namespace cl {

namespace {
constexpr size_t kRingFloats = 1u << 20;  // ~5.4 s of stereo at 48 kHz
constexpr int kChunkFrames = 4096;
}  // namespace

Recorder::Recorder() : ring_(kRingFloats) {}

Recorder::~Recorder() { stop(); }

int Recorder::start(const std::string& path, int sampleRate, WavSampleFormat format) {
  if (path.empty() || sampleRate <= 0) return kBadArgs;
  if (worker_.joinable() || accepting_.load(std::memory_order_acquire)) return kAlreadyRecording;

  FILE* f = std::fopen(path.c_str(), "wb");
  if (f == nullptr) return kOpenFailed;

  file_ = f;
  format_ = format;
  sampleRate_ = sampleRate;
  framesWritten_.store(0, std::memory_order_relaxed);
  framesDropped_.store(0, std::memory_order_relaxed);
  writeError_.store(false, std::memory_order_relaxed);
  ring_.reset();

  // Provisional header (zero data); the real sizes are patched in stop().
  const std::vector<uint8_t> header = buildWavHeader(format_, kChannels, sampleRate_, 0);
  if (std::fwrite(header.data(), 1, header.size(), file_) != header.size()) {
    std::fclose(file_);
    file_ = nullptr;
    return kOpenFailed;
  }

  stopRequested_.store(false, std::memory_order_release);
  worker_ = std::thread(&Recorder::writerLoop, this);
  accepting_.store(true, std::memory_order_release);
  return kOk;
}

int64_t Recorder::stop() {
  accepting_.store(false, std::memory_order_release);
  stopRequested_.store(true, std::memory_order_release);
  if (worker_.joinable()) worker_.join();
  if (file_ != nullptr) {
    finalizeHeader();
    std::fclose(file_);
    file_ = nullptr;
  }
  return framesWritten_.load(std::memory_order_relaxed);
}

void Recorder::push(const float* in, int frames) {
  if (!accepting_.load(std::memory_order_acquire) || frames <= 0) return;
  const size_t room = ring_.writeAvailable() / kChannels;
  const size_t canWrite = std::min(static_cast<size_t>(frames), room);
  if (canWrite > 0) ring_.write(in, canWrite * kChannels);
  if (canWrite < static_cast<size_t>(frames)) {
    framesDropped_.fetch_add(static_cast<int64_t>(frames) - static_cast<int64_t>(canWrite), std::memory_order_relaxed);
  }
}

void Recorder::writerLoop() {
  const size_t chunkFloats = static_cast<size_t>(kChunkFrames) * kChannels;
  std::vector<float> chunk(chunkFloats);
  std::vector<uint8_t> bytes(chunkFloats * 4);
  const uint64_t maxDataBytes = 0xFFFFFFFFull - wavHeaderSize(format_);
  uint64_t dataBytes = 0;

  for (;;) {
    size_t avail = ring_.readAvailable();
    if (avail == 0) {
      if (stopRequested_.load(std::memory_order_acquire)) break;
      std::this_thread::sleep_for(std::chrono::milliseconds(3));
      continue;
    }

    size_t take = std::min(avail, chunkFloats);
    take -= take % kChannels;
    if (take == 0) {
      std::this_thread::sleep_for(std::chrono::milliseconds(1));
      continue;
    }
    ring_.read(chunk.data(), take);

    size_t outBytes = 0;
    switch (format_) {
      case WavSampleFormat::kPcm16:
        for (size_t i = 0; i < take; ++i) {
          // TPDF dither (+/-1 LSB) before truncating to 16 bits.
          ditherState_ = ditherState_ * 1664525u + 1013904223u;
          const float r1 = static_cast<float>(ditherState_ >> 8) * (1.0f / 16777216.0f);
          ditherState_ = ditherState_ * 1664525u + 1013904223u;
          const float r2 = static_cast<float>(ditherState_ >> 8) * (1.0f / 16777216.0f);
          const float dither = (r1 - r2) * (1.0f / 32768.0f);
          const float s = clampf(chunk[i] + dither, -1.0f, 1.0f);
          const int16_t v = static_cast<int16_t>(std::lrintf(s * 32767.0f));
          bytes[outBytes++] = static_cast<uint8_t>(v & 0xFF);
          bytes[outBytes++] = static_cast<uint8_t>((v >> 8) & 0xFF);
        }
        break;
      case WavSampleFormat::kPcm24:
        for (size_t i = 0; i < take; ++i) {
          const float s = clampf(chunk[i], -1.0f, 1.0f);
          const int32_t v = static_cast<int32_t>(std::lrintf(s * 8388607.0f));
          bytes[outBytes++] = static_cast<uint8_t>(v & 0xFF);
          bytes[outBytes++] = static_cast<uint8_t>((v >> 8) & 0xFF);
          bytes[outBytes++] = static_cast<uint8_t>((v >> 16) & 0xFF);
        }
        break;
      case WavSampleFormat::kFloat32:
        std::memcpy(bytes.data(), chunk.data(), take * sizeof(float));
        outBytes = take * sizeof(float);
        break;
    }

    if (writeError_.load(std::memory_order_relaxed) || dataBytes + outBytes > maxDataBytes) {
      framesDropped_.fetch_add(static_cast<int64_t>(take / kChannels), std::memory_order_relaxed);
      continue;
    }
    if (std::fwrite(bytes.data(), 1, outBytes, file_) != outBytes) {
      writeError_.store(true, std::memory_order_relaxed);
      continue;
    }
    dataBytes += outBytes;
    framesWritten_.fetch_add(static_cast<int64_t>(take / kChannels), std::memory_order_relaxed);
  }

  std::fflush(file_);
}

void Recorder::finalizeHeader() {
  const uint64_t dataBytes = static_cast<uint64_t>(framesWritten_.load(std::memory_order_relaxed)) *
                             static_cast<uint64_t>(kChannels) * static_cast<uint64_t>(bytesPerSample(format_));
  const std::vector<uint8_t> header = buildWavHeader(format_, kChannels, sampleRate_, dataBytes);
  if (std::fseek(file_, 0, SEEK_SET) == 0) {
    if (std::fwrite(header.data(), 1, header.size(), file_) != header.size()) {
      writeError_.store(true, std::memory_order_relaxed);
    }
  }
  std::fflush(file_);
}

}  // namespace cl
