#include <arm_neon.h>

#include "kernels/kernels.h"

namespace poco {
int32_t dotI8mm(const int8_t* a, const int8_t* b, size_t n) {
  int32x4_t acc = vdupq_n_s32(0);
  size_t i = 0;
  for (; n - i >= 16; i += 16) {
    const int8x16_t va = vld1q_s8(a + i);
    const int8x16_t vb = vld1q_s8(b + i);
    acc = vmmlaq_s32(acc, va, vb);  // [a0.b0, a0.b1, a1.b0, a1.b1]
  }
  // O produto interno é a diagonal da matriz 2x2; as linhas cruzadas são descartadas.
  uint32_t sum = static_cast<uint32_t>(vgetq_lane_s32(acc, 0)) +
                 static_cast<uint32_t>(vgetq_lane_s32(acc, 3));
  for (; i < n; ++i) sum += static_cast<uint32_t>(int32_t{a[i]} * int32_t{b[i]});
  return static_cast<int32_t>(sum);
}
}  // namespace poco
