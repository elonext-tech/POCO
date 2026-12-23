#pragma once
#include <stdint.h>

#include "cpu/cpu_info.h"
#include "kernels/kernels.h"

namespace poco {

enum Kernel : int { kBasic = 0, kKernelNeon = 1, kKernelDotprod = 2, kKernelI8mm = 3, kKernelCount };

// Entradas nulas = kernel não compilado neste ABI. Injetável nos testes.
struct KernelTable {
  DotFn dot[kKernelCount];
  CheckFn check[kFeatureCount];
};
const KernelTable& builtinKernels();

struct KernelReport {
  Kernel active;
  uint64_t verified;
  uint64_t mismatched;
};

// Compara `fn` com o escalar em vários tamanhos, alinhamentos, caudas e extremos.
bool dotMatchesScalar(DotFn fn);

// Pura. Preferência: DotProd > I8MM > NEON > básico. Num produto interno 1x1 o
// SMMLA desperdiça metade da matriz 2x2, logo não ganha ao SDOT.
Kernel selectDotKernel(uint64_t confirmed, uint64_t mismatched, const KernelTable& table);

// Executa apenas rotinas cuja extensão está em `confirmed`.
KernelReport verifyDotKernels(uint64_t confirmed, const KernelTable& table);
KernelReport verifyAllKernels(uint64_t confirmed, const KernelTable& table);

// Processo: ponteiro escolhido uma única vez (pthread_once).
KernelReport verifyProcessKernels();
Kernel activeDotKernel();
int32_t dotI8(const int8_t* a, const int8_t* b, size_t n);

}  // namespace poco
