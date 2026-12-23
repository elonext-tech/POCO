#pragma once
#include <stdint.h>

namespace poco {

// Ordem = contrato com o Kotlin (bit = ordinal).
enum Feature : int {
  kNeon = 0, kFp16, kDotprod, kI8mm, kBf16, kAtomics, kSve, kSve2, kSme,
  kAes, kPmull, kSha1, kSha2, kSha3, kSha512, kCrc32, kFeatureCount
};
constexpr uint64_t bit(Feature f) { return uint64_t{1} << f; }

enum Arch : int { kArchUnknown = 0, kArm32 = 1, kArm64 = 2, kX86 = 3, kX86_64 = 4 };

struct CpuInfo {
  uint64_t hwcap;
  uint64_t hwcap2;
  long coresConfigured;
  long coresOnline;
  long pageSize;
  Arch arch;
  bool masksKnown;        // false em x86: o JNI devolve -1
  uint64_t libraryMask;   // google/cpu_features
  uint64_t hwcapMask;     // decodificação própria
};

// Pura: decodifica HWCAP/HWCAP2 para a máscara do contrato.
uint64_t decodeHwcap(Arch arch, uint64_t hwcap, uint64_t hwcap2);

// Copia de `hwcapMask` os bits que a cpu_features não sabe exprimir em `arch`.
uint64_t reconcileLibraryMask(Arch arch, uint64_t libraryMask, uint64_t hwcapMask);

// Só o que ambas as fontes confirmam pode ser executado.
uint64_t confirmedFeatures(const CpuInfo& info);

CpuInfo detectCpu();

}  // namespace poco
