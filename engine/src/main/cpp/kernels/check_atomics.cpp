#include "kernels/kernels.h"

namespace poco {
bool checkAtomics() {
  uint32_t cell = 0xFFFFFFFEu;
  uint32_t old = 0;
  __asm__ volatile("ldaddal %w[inc], %w[old], %[cell]"
                   : [old] "=&r"(old), [cell] "+Q"(cell)
                   : [inc] "r"(5u)
                   : "memory");
  return old == 0xFFFFFFFEu && cell == 3u;
}
}  // namespace poco
