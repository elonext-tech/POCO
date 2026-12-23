#include <arm_neon.h>

#include "kernels/kernels.h"

namespace poco {
int32_t dotNeon(const int8_t* a, const int8_t* b, size_t n) {
  int32x4_t acc = vdupq_n_s32(0);
  size_t i = 0;
  for (; n - i >= 16; i += 16) {
    const int8x16_t va = vld1q_s8(a + i);
    const int8x16_t vb = vld1q_s8(b + i);
    // Acumula a cada vmull: 2 * (-128 * -128) já não cabe em int16.
    acc = vpadalq_s16(acc, vmull_s8(vget_low_s8(va), vget_low_s8(vb)));
    acc = vpadalq_s16(acc, vmull_s8(vget_high_s8(va), vget_high_s8(vb)));
  }
  int32x2_t half = vadd_s32(vget_low_s32(acc), vget_high_s32(acc));
  half = vpadd_s32(half, half);
  uint32_t sum = static_cast<uint32_t>(vget_lane_s32(half, 0));
  for (; i < n; ++i) sum += static_cast<uint32_t>(int32_t{a[i]} * int32_t{b[i]});
  return static_cast<int32_t>(sum);
}
}  // namespace poco
