#pragma once

#include <cmath>
#include <vector>

#include "dsp/Common.h"

namespace cl {

/** In-place radix-2 complex FFT. Allocates in the constructor only. */
class Fft {
 public:
  explicit Fft(int sizePow2) : n_(sizePow2), cos_(static_cast<size_t>(sizePow2 / 2)), sin_(static_cast<size_t>(sizePow2 / 2)),
                               rev_(static_cast<size_t>(sizePow2)) {
    int bits = 0;
    while ((1 << bits) < n_) ++bits;
    for (int i = 0; i < n_; ++i) {
      int r = 0;
      for (int b = 0; b < bits; ++b) {
        if (i & (1 << b)) r |= 1 << (bits - 1 - b);
      }
      rev_[static_cast<size_t>(i)] = r;
    }
    for (int i = 0; i < n_ / 2; ++i) {
      const double a = 2.0 * 3.14159265358979323846 * i / n_;
      cos_[static_cast<size_t>(i)] = static_cast<float>(std::cos(a));
      sin_[static_cast<size_t>(i)] = static_cast<float>(std::sin(a));
    }
  }

  int size() const { return n_; }

  void forward(float* re, float* im) const {
    for (int i = 0; i < n_; ++i) {
      const int j = rev_[static_cast<size_t>(i)];
      if (j > i) {
        std::swap(re[i], re[j]);
        std::swap(im[i], im[j]);
      }
    }
    for (int len = 2; len <= n_; len <<= 1) {
      const int half = len >> 1;
      const int step = n_ / len;
      for (int base = 0; base < n_; base += len) {
        for (int k = 0; k < half; ++k) {
          const float wr = cos_[static_cast<size_t>(k * step)];
          const float wi = -sin_[static_cast<size_t>(k * step)];
          const int a = base + k;
          const int b = a + half;
          const float tr = re[b] * wr - im[b] * wi;
          const float ti = re[b] * wi + im[b] * wr;
          re[b] = re[a] - tr;
          im[b] = im[a] - ti;
          re[a] += tr;
          im[a] += ti;
        }
      }
    }
  }

 private:
  int n_;
  std::vector<float> cos_, sin_;
  std::vector<int> rev_;
};

}  // namespace cl
