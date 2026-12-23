// Runner mínimo: sem argumentos opcionais corre tudo; "--ungated-dotprod" é o controlo negativo.
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "cpu/cpu_info.h"
#include "kernels/dispatch.h"
#include "probe/text.h"

using namespace poco;

namespace {
int gChecks = 0;
int gFailures = 0;
#define CHECK(cond)                                                  \
  do {                                                               \
    ++gChecks;                                                       \
    if (!(cond)) {                                                   \
      ++gFailures;                                                   \
      fprintf(stderr, "FAIL %s:%d %s\n", __FILE__, __LINE__, #cond); \
    }                                                                \
  } while (0)

int32_t fakeGood(const int8_t* a, const int8_t* b, size_t n) { return dotScalar(a, b, n); }
// Falha só na cauda: erro típico de kernel vetorial.
int32_t fakeBadTail(const int8_t* a, const int8_t* b, size_t n) {
  return dotScalar(a, b, n & ~size_t{15});
}
// Satura em int16: só falha com -128 * -128.
int32_t fakeSaturating(const int8_t* a, const int8_t* b, size_t n) {
  uint32_t s = 0;
  for (size_t i = 0; i < n; ++i) {
    const int32_t p = a[i] * b[i];
    s += static_cast<uint32_t>(p == 16384 ? 16383 : p);
  }
  return static_cast<int32_t>(s);
}
int gForbidden = 0;
int32_t forbiddenDot(const int8_t*, const int8_t*, size_t) { ++gForbidden; return 0; }
bool forbiddenCheck() { ++gForbidden; return true; }
bool passCheck() { return true; }
bool failCheck() { return false; }

void testDecode() {
  // arm64, valores crus da ABI.
  CHECK(decodeHwcap(kArm64, 0, 0) == 0);
  CHECK(decodeHwcap(kArm64, 1u << 1, 0) == bit(kNeon));
  CHECK(decodeHwcap(kArm64, 1u << 10, 0) == 0);  // asimdhp sem fphp não é FP16
  CHECK(decodeHwcap(kArm64, 1u << 9, 0) == 0);
  CHECK(decodeHwcap(kArm64, 3u << 9, 0) == bit(kFp16));
  CHECK(decodeHwcap(kArm64, 1u << 20, 0) == bit(kDotprod));
  CHECK(decodeHwcap(kArm64, 0, 1u << 20) == 0);  // palavra errada
  CHECK(decodeHwcap(kArm64, 0, 1u << 13) == bit(kI8mm));
  CHECK(decodeHwcap(kArm64, 0, 1u << 14) == bit(kBf16));
  CHECK(decodeHwcap(kArm64, 0, 1u << 23) == bit(kSme));
  CHECK(decodeHwcap(kArm64, ~0ull, ~0ull) == (1u << kFeatureCount) - 1);
  // arm32
  CHECK(decodeHwcap(kArm32, 1u << 12, 0) == bit(kNeon));
  CHECK(decodeHwcap(kArm32, 1u << 24, 0) == bit(kDotprod));
  CHECK(decodeHwcap(kArm32, 1u << 20, 0) == 0);  // LPAE, não DotProd
  CHECK(decodeHwcap(kArm32, 0, 0x1F) ==
        (bit(kAes) | bit(kPmull) | bit(kSha1) | bit(kSha2) | bit(kCrc32)));
  CHECK((decodeHwcap(kArm32, ~0ull, ~0ull) & (bit(kSve) | bit(kSme) | bit(kAtomics))) == 0);
  // Outras arquiteturas nunca recebem bits ARM.
  CHECK(decodeHwcap(kX86_64, ~0ull, ~0ull) == 0);
  CHECK(decodeHwcap(kArchUnknown, ~0ull, ~0ull) == 0);
}

void testReconcile() {
  const uint64_t hw = bit(kNeon) | bit(kDotprod) | bit(kI8mm) | bit(kAes);
  CHECK(reconcileLibraryMask(kArm32, bit(kNeon), hw) == (bit(kNeon) | bit(kDotprod) | bit(kI8mm)));
  CHECK(reconcileLibraryMask(kArm64, bit(kNeon), hw) == bit(kNeon));  // contradição real mantém-se
  CpuInfo i{};
  i.libraryMask = i.hwcapMask = ~0ull;
  CHECK(confirmedFeatures(i) == 0);  // máscaras desconhecidas => nada confirmado
  i.masksKnown = true;
  i.libraryMask = bit(kNeon) | bit(kDotprod);
  i.hwcapMask = bit(kNeon) | bit(kI8mm);
  CHECK(confirmedFeatures(i) == bit(kNeon));
}

Kernel chosen(uint64_t hwcap, uint64_t hwcap2, const KernelTable& t, Arch arch = kArm64) {
  return verifyDotKernels(decodeHwcap(arch, hwcap, hwcap2), t).active;
}

void testHostileMasks() {
  KernelTable t{};
  t.dot[kBasic] = dotScalar;
  t.dot[kKernelNeon] = t.dot[kKernelDotprod] = t.dot[kKernelI8mm] = fakeGood;
  constexpr uint64_t neon = 1u << 1, dp = 1u << 20, i8 = 1u << 13;
  CHECK(chosen(0, 0, t) == kBasic);
  CHECK(chosen(neon, 0, t) == kKernelNeon);
  CHECK(chosen(neon | dp, 0, t) == kKernelDotprod);
  CHECK(chosen(neon, i8, t) == kKernelI8mm);
  CHECK(chosen(neon | dp, i8, t) == kKernelDotprod);
  CHECK(chosen(~0ull, ~0ull, t) == kKernelDotprod);
  CHECK(chosen(1u << 12, 0, t, kArm32) == kKernelNeon);
  CHECK(chosen(~0ull, ~0ull, t, kX86_64) == kBasic);

  // Kernel incorreto nunca é escolhido; recua um nível de cada vez.
  t.dot[kKernelDotprod] = fakeBadTail;
  KernelReport r = verifyDotKernels(bit(kNeon) | bit(kDotprod) | bit(kI8mm), t);
  CHECK(r.active == kKernelI8mm && r.mismatched == bit(kDotprod));
  t.dot[kKernelI8mm] = fakeSaturating;
  CHECK(chosen(neon | dp, i8, t) == kKernelNeon);
  t.dot[kKernelNeon] = fakeBadTail;
  r = verifyDotKernels(bit(kNeon) | bit(kDotprod) | bit(kI8mm), t);
  CHECK(r.active == kBasic && r.verified == 0);

  // Sem confirmação nenhuma rotina opcional pode ser chamada.
  KernelTable trap{};
  trap.dot[kBasic] = dotScalar;
  for (int k = kKernelNeon; k < kKernelCount; ++k) trap.dot[k] = forbiddenDot;
  for (auto& c : trap.check) c = forbiddenCheck;
  r = verifyAllKernels(0, trap);
  CHECK(gForbidden == 0 && r.active == kBasic && r.verified == 0 && r.mismatched == 0);

  KernelTable mixed{};
  mixed.dot[kBasic] = dotScalar;
  mixed.check[kAes] = passCheck;
  mixed.check[kCrc32] = failCheck;
  r = verifyAllKernels(~0ull, mixed);  // dot nulos: não compilados
  CHECK(r.active == kBasic && r.verified == bit(kAes) && r.mismatched == bit(kCrc32));
}

void testScalar() {
  int8_t a[300], b[300];
  memset(a, -128, sizeof a);
  memset(b, -128, sizeof b);
  CHECK(dotScalar(a, b, 300) == 300 * 16384);
  CHECK(dotScalar(a, b, 0) == 0);
  CHECK(dotMatchesScalar(dotScalar));
  CHECK(!dotMatchesScalar(fakeBadTail));
  CHECK(!dotMatchesScalar(fakeSaturating));
  CHECK(dotI8(a, b, 300) == 300 * 16384);
  // Overflow de int32: wrap idêntico ao Int do Kotlin.
  constexpr size_t kBig = 131072 + 5;
  auto* big = static_cast<int8_t*>(malloc(kBig));
  CHECK(big != nullptr);
  if (big) {
    memset(big, -128, kBig);
    const auto wrapped = static_cast<int32_t>(static_cast<uint32_t>(kBig * uint64_t{16384}));
    CHECK(dotScalar(big, big, kBig) == wrapped);
    CHECK(dotI8(big, big, kBig) == wrapped);
    free(big);
  }
}

void testText() {
  Text t;
  t.kv("k", "a\nb=\x01|z\xff");
  CHECK(strcmp(t.data, "k=a?b=??z?\n") == 0);
  t = Text{};
  t.appendSigned(INT64_MIN);
  CHECK(strcmp(t.data, "-9223372036854775808") == 0);
  t = Text{};
  for (int i = 0; i < 5000; ++i) t.append("x");
  CHECK(t.size == Text::kCapacity - 1 && t.data[t.size] == 0);
  t.append(nullptr);
  uint16_t u[8];
  CHECK(utf8ToUtf16("a\xc3\xa9", 3, u, 8) == 2 && u[1] == 0xE9);
  CHECK(utf8ToUtf16("\xf0\x9f\x98\x80", 4, u, 8) == 2 && u[0] == 0xD83D && u[1] == 0xDE00);
  CHECK(utf8ToUtf16("\xf0\x9f\x98\x80", 4, u, 1) == 0);
  CHECK(utf8ToUtf16("\xe2\x82", 2, u, 8) == 2 && u[0] == 0xFFFD);       // truncado
  CHECK(utf8ToUtf16("\xc0\x80", 2, u, 8) == 2 && u[0] == 0xFFFD);       // forma longa
  CHECK(utf8ToUtf16("\xed\xa0\x80", 3, u, 8) == 3 && u[0] == 0xFFFD);   // substituto
}

void* threadBody(void* out) {
  static const int8_t a[17] = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17};
  *static_cast<int32_t*>(out) = dotI8(a, a, 17);
  return nullptr;
}
void testThreads() {  // primeira utilização concorrente do despachante
  pthread_t threads[8];
  int32_t results[8] = {};
  int started = 0;
  for (; started < 8; ++started) {
    if (pthread_create(&threads[started], nullptr, threadBody, &results[started]) != 0) break;
  }
  CHECK(started == 8);
  for (int i = 0; i < started; ++i) {
    pthread_join(threads[i], nullptr);
    CHECK(results[i] == 1785);
  }
}

}  // namespace

int main(int argc, char** argv) {
  if (argc > 1 && strcmp(argv[1], "--ungated-dotprod") == 0) {
#if defined(__aarch64__) || defined(__arm__)
    int8_t v[64];
    memset(v, 3, sizeof v);
    const int32_t r = dotDotprod(v, v, sizeof v);  // de propósito, sem verificar
    printf("ungated dotprod=%d\n", r);
    return r == 576 ? 0 : 1;
#else
    return 2;
#endif
  }
  testThreads();
  testDecode();
  testReconcile();
  testHostileMasks();
  testScalar();
  testText();

  const CpuInfo cpu = detectCpu();
  const KernelReport r = verifyProcessKernels();
  const uint64_t confirmed = confirmedFeatures(cpu);
  CHECK(cpu.coresOnline > 0 && cpu.pageSize >= 4096);
  CHECK(cpu.libraryMask == cpu.hwcapMask);
  CHECK(r.mismatched == 0);
  CHECK((r.verified & ~confirmed) == 0);
  // Tudo o que está confirmado e tem rotina foi mesmo executado.
  uint64_t runnable = 0;
  const KernelTable& t = builtinKernels();
  if (t.dot[kKernelNeon]) runnable |= bit(kNeon);
  if (t.dot[kKernelDotprod]) runnable |= bit(kDotprod);
  if (t.dot[kKernelI8mm]) runnable |= bit(kI8mm);
  for (int f = 0; f < kFeatureCount; ++f) if (t.check[f]) runnable |= uint64_t{1} << f;
  CHECK(r.verified == (confirmed & runnable));

  // --expect <máscara hex> <kernel>
  if (argc > 3 && strcmp(argv[1], "--expect") == 0) {
    CHECK(confirmed == strtoull(argv[2], nullptr, 16));
    CHECK(r.active == atoi(argv[3]));
  }
  printf("arch=%d library=0x%llx hwcap=0x%llx active=%d verified=0x%llx mismatched=0x%llx "
         "checks=%d failures=%d\n",
         cpu.arch, static_cast<unsigned long long>(cpu.libraryMask),
         static_cast<unsigned long long>(cpu.hwcapMask), r.active,
         static_cast<unsigned long long>(r.verified),
         static_cast<unsigned long long>(r.mismatched), gChecks, gFailures);
  return gFailures ? 1 : 0;
}
