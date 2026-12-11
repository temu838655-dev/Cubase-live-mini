#include "io/WavFormat.h"

#include <algorithm>
#include <cstring>

namespace cl {

namespace {

void put32(std::vector<uint8_t>& v, uint32_t x) {
  for (int i = 0; i < 4; ++i) v.push_back(static_cast<uint8_t>((x >> (8 * i)) & 0xFFu));
}

void put16(std::vector<uint8_t>& v, uint16_t x) {
  v.push_back(static_cast<uint8_t>(x & 0xFFu));
  v.push_back(static_cast<uint8_t>((x >> 8) & 0xFFu));
}

void putTag(std::vector<uint8_t>& v, const char* tag) {
  for (int i = 0; i < 4; ++i) v.push_back(static_cast<uint8_t>(tag[i]));
}

}  // namespace

size_t wavHeaderSize(WavSampleFormat format) { return format == WavSampleFormat::kFloat32 ? 58u : 44u; }

std::vector<uint8_t> buildWavHeader(WavSampleFormat format, int channels, int sampleRate, uint64_t dataBytes) {
  const bool isFloat = format == WavSampleFormat::kFloat32;
  const uint32_t bytesPer = static_cast<uint32_t>(bytesPerSample(format));
  const uint32_t blockAlign = bytesPer * static_cast<uint32_t>(channels);
  const uint32_t byteRate = blockAlign * static_cast<uint32_t>(sampleRate);

  // RIFF sizes are 32-bit; clamp so a (very) long take still yields a readable file.
  const uint64_t maxData = 0xFFFFFFFFull - wavHeaderSize(format);
  const uint32_t data32 = static_cast<uint32_t>(std::min(dataBytes, maxData));
  const uint32_t riffSize = static_cast<uint32_t>(wavHeaderSize(format) - 8u) + data32;

  std::vector<uint8_t> h;
  h.reserve(wavHeaderSize(format));
  putTag(h, "RIFF");
  put32(h, riffSize);
  putTag(h, "WAVE");

  putTag(h, "fmt ");
  put32(h, isFloat ? 18u : 16u);
  put16(h, isFloat ? 3u : 1u);  // 3 = IEEE float, 1 = PCM
  put16(h, static_cast<uint16_t>(channels));
  put32(h, static_cast<uint32_t>(sampleRate));
  put32(h, byteRate);
  put16(h, static_cast<uint16_t>(blockAlign));
  put16(h, static_cast<uint16_t>(bytesPer * 8u));
  if (isFloat) put16(h, 0u);  // cbSize

  if (isFloat) {
    putTag(h, "fact");
    put32(h, 4u);
    put32(h, blockAlign == 0 ? 0u : data32 / blockAlign);  // frames per channel
  }

  putTag(h, "data");
  put32(h, data32);
  return h;
}

}  // namespace cl
