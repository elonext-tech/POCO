#include <arm_neon.h>

#include "kernels/kernels.h"

namespace poco {
bool checkBf16() {
  // Bits bfloat16 de valores exatos: 1, 2, 0.5, -3, 4, 1, -1, 8.
  uint16_t a[8] = {0x3F80, 0x4000, 0x3F00, 0xC040, 0x4080, 0x3F80, 0xBF80, 0x4100};
  // 2, 2, 4, 1, 0.5, -1, 1, 0.5
  uint16_t c[8] = {0x4000, 0x4000, 0x4080, 0x3F80, 0x3F00, 0xBF80, 0x3F80, 0x3F00};
  const float expected[4] = {106.0f, 99.0f, 101.0f, 103.0f};  // 100 + par
  POCO_LAUNDER(a);
  POCO_LAUNDER(c);
  float out[4];
  vst1q_f32(out, vbfdotq_f32(vdupq_n_f32(100.0f), vreinterpretq_bf16_u16(vld1q_u16(a)),
                             vreinterpretq_bf16_u16(vld1q_u16(c))));
  bool ok = true;
  for (int i = 0; i < 4; ++i) ok &= out[i] == expected[i];
  return ok;
}
}  // namespace poco
