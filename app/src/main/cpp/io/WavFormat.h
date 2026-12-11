#pragma once

#include <cstdint>
#include <vector>

namespace cl {

/** Sample encodings the recorder can write. */
enum class WavSampleFormat : int {
  kPcm16 = 16,
  kPcm24 = 24,
  kFloat32 = 32,
};

inline int bytesPerSample(WavSampleFormat f) { return static_cast<int>(f) / 8; }

/**
 * Builds a canonical RIFF/WAVE header. PCM gets a 44-byte header; float32 gets the 58-byte
 * header with the 18-byte fmt chunk and the `fact` chunk that the format requires.
 * The header length depends only on the format, so a finished file can be patched in place
 * by re-writing the header with the final sizes.
 */
std::vector<uint8_t> buildWavHeader(WavSampleFormat format, int channels, int sampleRate, uint64_t dataBytes);

size_t wavHeaderSize(WavSampleFormat format);

}  // namespace cl
