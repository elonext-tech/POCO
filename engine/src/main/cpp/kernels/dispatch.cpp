#include "kernels/dispatch.h"

#include <pthread.h>

namespace poco {
namespace {

struct DotFeature { Kernel kernel; Feature feature; };
// Por ordem de preferência.
constexpr DotFeature kDotOrder[] = {
    {kKernelDotprod, kDotprod}, {kKernelI8mm, kI8mm}, {kKernelNeon, kNeon}};

constexpr KernelTable makeBuiltin() {
  KernelTable t{};
  t.dot[kBasic] = dotScalar;
#if defined(__aarch64__) || defined(__arm__)
  t.dot[kKernelNeon] = dotNeon;
  t.dot[kKernelDotprod] = dotDotprod;
  t.dot[kKernelI8mm] = dotI8mm;
  t.check[kFp16] = checkFp16;
  t.check[kBf16] = checkBf16;
  t.check[kCrc32] = checkCrc32;
  t.check[kAes] = checkAes;
  t.check[kPmull] = checkPmull;
  t.check[kSha2] = checkSha2;
#endif
#if defined(__aarch64__)
  t.check[kAtomics] = checkAtomics;
#endif
  return t;
}
constexpr KernelTable kBuiltin = makeBuiltin();

pthread_once_t gOnce = PTHREAD_ONCE_INIT;
uint64_t gConfirmed = 0;
KernelReport gDotReport{};
DotFn gDot = dotScalar;

void initDispatch() {
  gConfirmed = confirmedFeatures(detectCpu());
  gDotReport = verifyDotKernels(gConfirmed, kBuiltin);
  gDot = kBuiltin.dot[gDotReport.active];
}

}  // namespace

const KernelTable& builtinKernels() { return kBuiltin; }

bool dotMatchesScalar(DotFn fn) {
  constexpr size_t kMax = 259;
  constexpr size_t kPad = 16;
  static constexpr size_t kSizes[] = {0,  1,  7,  8,  15, 16, 17, 31,  32,  33,
                                      47, 48, 63, 64, 65, 96, 127, 128, 255, kMax};
  int8_t a[kMax + kPad], b[kMax + kPad];
  // 0: extremos -128*-128; 1: -128*127; 2: pseudo-aleatório; 3: alternado.
  for (int pattern = 0; pattern < 4; ++pattern) {
    uint32_t seed = 0x9E3779B9u;
    for (size_t i = 0; i < kMax + kPad; ++i) {
      seed = seed * 1664525u + 1013904223u;
      switch (pattern) {
        case 0: a[i] = b[i] = -128; break;
        case 1: a[i] = -128; b[i] = 127; break;
        case 2: a[i] = static_cast<int8_t>(seed >> 24); b[i] = static_cast<int8_t>(seed >> 16); break;
        default: a[i] = i & 1 ? 127 : -128; b[i] = i % 3 ? -128 : 127; break;
      }
    }
    for (size_t n : kSizes) {
      for (size_t off = 0; off < 4; ++off) {
        const int8_t* pa = a + off;
        const int8_t* pb = b + (off * 5) % kPad;
        if (fn(pa, pb, n) != dotScalar(pa, pb, n)) return false;
      }
    }
  }
  return true;
}

Kernel selectDotKernel(uint64_t confirmed, uint64_t mismatched, const KernelTable& table) {
  const uint64_t usable = confirmed & ~mismatched;
  for (const DotFeature& d : kDotOrder) {
    if ((usable & bit(d.feature)) && table.dot[d.kernel]) return d.kernel;
  }
  return kBasic;
}

KernelReport verifyDotKernels(uint64_t confirmed, const KernelTable& table) {
  KernelReport r{kBasic, 0, 0};
  for (const DotFeature& d : kDotOrder) {
    if (!(confirmed & bit(d.feature)) || !table.dot[d.kernel]) continue;
    (dotMatchesScalar(table.dot[d.kernel]) ? r.verified : r.mismatched) |= bit(d.feature);
  }
  r.active = selectDotKernel(confirmed, r.mismatched, table);
  return r;
}

static void runChecks(uint64_t confirmed, const KernelTable& table, KernelReport& r) {
  for (int f = 0; f < kFeatureCount; ++f) {
    const uint64_t m = uint64_t{1} << f;
    if (!(confirmed & m) || !table.check[f]) continue;
    (table.check[f]() ? r.verified : r.mismatched) |= m;
  }
}

KernelReport verifyAllKernels(uint64_t confirmed, const KernelTable& table) {
  KernelReport r = verifyDotKernels(confirmed, table);
  runChecks(confirmed, table, r);
  return r;
}

KernelReport verifyProcessKernels() {
  pthread_once(&gOnce, initDispatch);
  KernelReport r = gDotReport;
  runChecks(gConfirmed, kBuiltin, r);
  return r;
}

Kernel activeDotKernel() {
  pthread_once(&gOnce, initDispatch);
  return gDotReport.active;
}

int32_t dotI8(const int8_t* a, const int8_t* b, size_t n) {
  pthread_once(&gOnce, initDispatch);
  return gDot(a, b, n);
}

}  // namespace poco
