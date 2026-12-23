#include "cpu/cpu_info.h"

#include <sys/auxv.h>
#include <unistd.h>

#if defined(__aarch64__)
#include "cpuinfo_aarch64.h"
#elif defined(__arm__)
#include "cpuinfo_arm.h"
#endif

namespace poco {
namespace {

struct Rule {
  Feature feature;
  uint8_t word;    // 0 = HWCAP, 1 = HWCAP2
  uint64_t bits;   // todos obrigatórios
};
constexpr uint64_t b(int n) { return uint64_t{1} << n; }

// ABI estável do kernel (arch/arm64/include/uapi/asm/hwcap.h).
constexpr Rule kArm64Rules[] = {
    {kNeon, 0, b(1)},    {kFp16, 0, b(9) | b(10)}, {kDotprod, 0, b(20)}, {kI8mm, 1, b(13)},
    {kBf16, 1, b(14)},   {kAtomics, 0, b(8)},      {kSve, 0, b(22)},     {kSve2, 1, b(1)},
    {kSme, 1, b(23)},    {kAes, 0, b(3)},          {kPmull, 0, b(4)},    {kSha1, 0, b(5)},
    {kSha2, 0, b(6)},    {kSha3, 0, b(17)},        {kSha512, 0, b(21)},  {kCrc32, 0, b(7)},
};
// arch/arm/include/uapi/asm/hwcap.h
constexpr Rule kArm32Rules[] = {
    {kNeon, 0, b(12)},  {kFp16, 0, b(22) | b(23)}, {kDotprod, 0, b(24)}, {kI8mm, 0, b(27)},
    {kBf16, 0, b(26)},  {kAes, 1, b(0)},           {kPmull, 1, b(1)},    {kSha1, 1, b(2)},
    {kSha2, 1, b(3)},   {kCrc32, 1, b(4)},
};

#if defined(__aarch64__)
uint64_t libraryFeatures() {
  const cpu_features::Aarch64Features f = cpu_features::GetAarch64Info().features;
  uint64_t m = 0;
  const auto set = [&m](Feature x, bool on) { if (on) m |= bit(x); };
  set(kNeon, f.asimd);     set(kFp16, f.asimdhp && f.fphp);
  set(kDotprod, f.asimddp); set(kI8mm, f.i8mm);
  set(kBf16, f.bf16);      set(kAtomics, f.atomics);
  set(kSve, f.sve);        set(kSve2, f.sve2);
  set(kSme, f.sme);        set(kAes, f.aes);
  set(kPmull, f.pmull);    set(kSha1, f.sha1);
  set(kSha2, f.sha2);      set(kSha3, f.sha3);
  set(kSha512, f.sha512);  set(kCrc32, f.crc32);
  return m;
}
#elif defined(__arm__)
uint64_t libraryFeatures() {
  const cpu_features::ArmFeatures f = cpu_features::GetArmInfo().features;
  uint64_t m = 0;
  const auto set = [&m](Feature x, bool on) { if (on) m |= bit(x); };
  set(kNeon, f.neon);   set(kAes, f.aes);   set(kPmull, f.pmull);
  set(kSha1, f.sha1);   set(kSha2, f.sha2); set(kCrc32, f.crc32);
  return m;
}
#else
uint64_t libraryFeatures() { return 0; }
#endif

constexpr Arch currentArch() {
#if defined(__aarch64__)
  return kArm64;
#elif defined(__arm__)
  return kArm32;
#elif defined(__x86_64__)
  return kX86_64;
#elif defined(__i386__)
  return kX86;
#else
  return kArchUnknown;
#endif
}

}  // namespace

uint64_t decodeHwcap(Arch arch, uint64_t hwcap, uint64_t hwcap2) {
  const uint64_t words[2] = {hwcap, hwcap2};
  uint64_t mask = 0;
  const auto apply = [&](const Rule& r) {
    if ((words[r.word] & r.bits) == r.bits) mask |= bit(r.feature);
  };
  if (arch == kArm64) {
    for (const Rule& r : kArm64Rules) apply(r);
  } else if (arch == kArm32) {
    for (const Rule& r : kArm32Rules) apply(r);
  }
  return mask;
}

uint64_t reconcileLibraryMask(Arch arch, uint64_t libraryMask, uint64_t hwcapMask) {
  // ArmFeatures v0.9.0 não tem campos para FP16/DotProd/I8MM/BF16: herda o bit do
  // HWCAP para não criar contradição falsa. Em arm64 a v0.9.0 exprime tudo.
  constexpr uint64_t kArm32Missing = bit(kFp16) | bit(kDotprod) | bit(kI8mm) | bit(kBf16);
  return arch == kArm32 ? libraryMask | (hwcapMask & kArm32Missing) : libraryMask;
}

uint64_t confirmedFeatures(const CpuInfo& info) {
  return info.masksKnown ? info.libraryMask & info.hwcapMask : 0;
}

CpuInfo detectCpu() {
  CpuInfo info{};
  info.hwcap = getauxval(AT_HWCAP);
  info.hwcap2 = getauxval(AT_HWCAP2);
  info.coresConfigured = sysconf(_SC_NPROCESSORS_CONF);
  info.coresOnline = sysconf(_SC_NPROCESSORS_ONLN);
  info.pageSize = sysconf(_SC_PAGESIZE);
  info.arch = currentArch();
  info.masksKnown = info.arch == kArm32 || info.arch == kArm64;
  if (info.masksKnown) {
    info.hwcapMask = decodeHwcap(info.arch, info.hwcap, info.hwcap2);
    info.libraryMask = reconcileLibraryMask(info.arch, libraryFeatures(), info.hwcapMask);
  }
  return info;
}

}  // namespace poco
