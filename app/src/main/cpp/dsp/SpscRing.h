#pragma once

#include <algorithm>
#include <atomic>
#include <cstddef>
#include <cstring>
#include <type_traits>
#include <vector>

namespace cl {

/**
 * Wait-free single-producer / single-consumer ring buffer.
 * Exactly one thread may call the producer methods and exactly one thread the consumer methods.
 * Capacity is rounded up to a power of two. Indices are monotonic and wrap with size_t.
 */
template <typename T>
class SpscRing {
  static_assert(std::is_trivially_copyable<T>::value, "SpscRing needs a trivially copyable T");

 public:
  explicit SpscRing(size_t minCapacity = 1024) { resize(minCapacity); }

  /** Not thread-safe: call only while neither the producer nor the consumer is running. */
  void resize(size_t minCapacity) {
    size_t cap = 2;
    while (cap < minCapacity) cap <<= 1;
    buf_.assign(cap, T());
    mask_ = cap - 1;
    head_.store(0, std::memory_order_relaxed);
    tail_.store(0, std::memory_order_relaxed);
  }

  /** Not thread-safe: empties the ring while both sides are idle. */
  void reset() {
    head_.store(0, std::memory_order_relaxed);
    tail_.store(0, std::memory_order_relaxed);
  }

  size_t capacity() const { return mask_ + 1; }

  // ---- producer side ----
  size_t writeAvailable() const {
    const size_t head = head_.load(std::memory_order_relaxed);
    const size_t tail = tail_.load(std::memory_order_acquire);
    return capacity() - (head - tail);
  }

  /** Writes up to n elements and returns how many were stored. */
  size_t write(const T* src, size_t n) {
    const size_t head = head_.load(std::memory_order_relaxed);
    const size_t tail = tail_.load(std::memory_order_acquire);
    const size_t space = capacity() - (head - tail);
    n = std::min(n, space);
    if (n == 0) return 0;
    const size_t idx = head & mask_;
    const size_t first = std::min(n, capacity() - idx);
    std::memcpy(&buf_[idx], src, first * sizeof(T));
    if (n > first) std::memcpy(&buf_[0], src + first, (n - first) * sizeof(T));
    head_.store(head + n, std::memory_order_release);
    return n;
  }

  // ---- consumer side ----
  size_t readAvailable() const {
    const size_t tail = tail_.load(std::memory_order_relaxed);
    const size_t head = head_.load(std::memory_order_acquire);
    return head - tail;
  }

  /** Reads up to n elements and returns how many were copied out. */
  size_t read(T* dst, size_t n) {
    const size_t tail = tail_.load(std::memory_order_relaxed);
    const size_t head = head_.load(std::memory_order_acquire);
    n = std::min(n, head - tail);
    if (n == 0) return 0;
    const size_t idx = tail & mask_;
    const size_t first = std::min(n, capacity() - idx);
    std::memcpy(dst, &buf_[idx], first * sizeof(T));
    if (n > first) std::memcpy(dst + first, &buf_[0], (n - first) * sizeof(T));
    tail_.store(tail + n, std::memory_order_release);
    return n;
  }

  /** Drops up to n elements without copying. Consumer side. */
  size_t skip(size_t n) {
    const size_t tail = tail_.load(std::memory_order_relaxed);
    const size_t head = head_.load(std::memory_order_acquire);
    n = std::min(n, head - tail);
    tail_.store(tail + n, std::memory_order_release);
    return n;
  }

 private:
  std::vector<T> buf_;
  size_t mask_ = 1;
  alignas(64) std::atomic<size_t> head_{0};
  alignas(64) std::atomic<size_t> tail_{0};
};

}  // namespace cl
