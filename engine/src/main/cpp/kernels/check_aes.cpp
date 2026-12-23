#include <arm_neon.h>

#include "kernels/kernels.h"

namespace poco {
bool checkAes() {
  // FIPS-197, Apêndice B, ronda 1 (estado já com AddRoundKey; chave zero no AESE).
  uint8_t state[16] = {0x19, 0x3d, 0xe3, 0xbe, 0xa0, 0xf4, 0xe2, 0x2b,
                       0x9a, 0xc6, 0x8d, 0x2a, 0xe9, 0xf8, 0x48, 0x08};
  const uint8_t expected[16] = {0x04, 0x66, 0x81, 0xe5, 0xe0, 0xcb, 0x19, 0x9a,
                                0x48, 0xf8, 0xd3, 0x7a, 0x28, 0x06, 0x26, 0x4c};
  POCO_LAUNDER(state);
  uint8_t out[16];
  vst1q_u8(out, vaesmcq_u8(vaeseq_u8(vld1q_u8(state), vdupq_n_u8(0))));
  return __builtin_memcmp(out, expected, 16) == 0;
}
}  // namespace poco
