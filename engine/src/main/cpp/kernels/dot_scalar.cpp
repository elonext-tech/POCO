#include "kernels/kernels.h"

namespace poco {
int32_t dotScalar(const int8_t* a, const int8_t* b, size_t n) {
  uint32_t sum = 0;  // unsigned: wrap definido
  for (size_t i = 0; i < n; ++i) sum += static_cast<uint32_t>(int32_t{a[i]} * int32_t{b[i]});
  return static_cast<int32_t>(sum);
}
}  // namespace poco
