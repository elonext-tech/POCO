#include <arm_neon.h>

#include "kernels/kernels.h"

namespace poco {
bool checkFp16() {
  // Valores exatos em binary16, incluindo extremos e um subnormal.
  float16_t a[8] = {1.0f, -2.5f, 0.125f, 1024.0f, -0.0f, 32752.0f, 3.0f, 5.9604644775390625e-8f};
  float16_t c[8] = {2.0f, 4.0f, -8.0f, 0.5f, 7.0f, 2.0f, -3.0f, 1.0f};
  const float sums[8] = {3.0f, 1.5f, -7.875f, 1024.0f, 7.0f, 32752.0f, 0.0f, 1.0f};
  const float products[8] = {2.0f, -10.0f, -1.0f, 512.0f, -0.0f, 65504.0f, -9.0f,
                             5.9604644775390625e-8f};
  POCO_LAUNDER(a);
  POCO_LAUNDER(c);
  float16_t s[8], p[8];
  vst1q_f16(s, vaddq_f16(vld1q_f16(a), vld1q_f16(c)));
  vst1q_f16(p, vmulq_f16(vld1q_f16(a), vld1q_f16(c)));
  // FPHP: aritmética escalar em meia precisão.
  _Float16 x = static_cast<_Float16>(a[1]);
  _Float16 y = static_cast<_Float16>(c[1]);
  const _Float16 scalar = x * y + x;
  bool ok = static_cast<float>(scalar) == -12.5f;
  for (int i = 0; i < 8; ++i) {
    // 32752+2 e 2^-24+1 arredondam (empate/abaixo de meio ulp) para o valor esperado.
    ok &= static_cast<float>(s[i]) == sums[i] && static_cast<float>(p[i]) == products[i];
  }
  return ok;
}
}  // namespace poco
