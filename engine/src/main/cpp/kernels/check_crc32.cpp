#include <arm_acle.h>

#include "kernels/kernels.h"

namespace poco {
bool checkCrc32() {
  // Vetor canónico: CRC-32("123456789") = CBF43926.
  uint8_t text[9] = {'1', '2', '3', '4', '5', '6', '7', '8', '9'};
  POCO_LAUNDER(text);
  uint32_t bytes = 0xFFFFFFFFu;
  for (uint8_t v : text) bytes = __crc32b(bytes, v);
  uint32_t lo, hi;
  __builtin_memcpy(&lo, text, 4);
  __builtin_memcpy(&hi, text + 4, 4);
  const uint32_t words = __crc32b(__crc32w(__crc32w(0xFFFFFFFFu, lo), hi), text[8]);
  return ~bytes == 0xCBF43926u && ~words == 0xCBF43926u;
}
}  // namespace poco
