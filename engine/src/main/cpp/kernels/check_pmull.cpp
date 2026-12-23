#include <arm_neon.h>

#include "kernels/kernels.h"

namespace poco {
bool checkPmull() {
  uint64_t in[2] = {0xFFFFFFFFFFFFFFFFull, 0x87654321DEADBEEFull};
  POCO_LAUNDER(in);
  // Referência: multiplicação sem transporte bit a bit.
  uint64_t lo = 0, hi = 0;
  for (int i = 0; i < 64; ++i) {
    if ((in[1] >> i) & 1) {
      lo ^= in[0] << i;
      if (i) hi ^= in[0] >> (64 - i);
    }
  }
#if defined(__aarch64__)
  const uint64x2_t r = vreinterpretq_u64_p128(
      vmull_p64(static_cast<poly64_t>(in[0]), static_cast<poly64_t>(in[1])));
#else
  // O clang não expõe vmull_p64 em AArch32.
  uint64x2_t r;
  __asm__("vmull.p64 %q0, %P1, %P2" : "=w"(r) : "w"(vcreate_u64(in[0])), "w"(vcreate_u64(in[1])));
#endif
  return vgetq_lane_u64(r, 0) == lo && vgetq_lane_u64(r, 1) == hi;
}
}  // namespace poco
