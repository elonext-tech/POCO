// Fluxo NNAPI contra a biblioteca simulada (não substitui um aparelho real).
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "probe/probes.h"

int main() {
  void* keep = dlopen("libneuralnetworks.so", RTLD_NOW);
  auto* live = keep ? reinterpret_cast<int (*)()>(dlsym(keep, "mockLive")) : nullptr;
  if (!live) return 2;
  int failures = 0;
  const auto expect = [&](const char* fail, const char* device, const char* wanted) {
    setenv("MOCK_FAIL", fail, 1);
    poco::Text t;
    poco::verifyNeuralDevice(device, t);
    if (strcmp(t.data, wanted) != 0 || live() != 0) {
      ++failures;
      printf("FAIL [%s] %s != %s vivos=%d\n", fail, t.data, wanted, live());
    }
  };
  poco::Text entry;
  if (poco::neuralDeviceCount() != 2 || !poco::neuralDevice(0, entry) ||
      strcmp(entry.data, "mock?npu?|4|1.0|30") != 0 || poco::neuralDevice(9, entry)) {
    ++failures;
    printf("FAIL lista: %s\n", entry.data);
  }
  const char* const name = "mock?npu?";
  expect("", name, "OK");
  expect("", "mock-empty", "FAIL:unsupported_operation");
  expect("", "outro", "FAIL:device_not_found");
  expect("", nullptr, "FAIL:null_name");
  expect("finish", name, "FAIL:model_build");
  expect("compile", name, "FAIL:compilation_finish");
  expect("compute", name, "FAIL:compute");
  expect("wrong", name, "FAIL:wrong_result");
  setenv("MOCK_FAIL", "count", 1);
  if (poco::neuralDeviceCount() != -1) ++failures;
  dlclose(keep);
  printf("nnapi mock failures=%d\n", failures);
  return failures ? 1 : 0;
}
