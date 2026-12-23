// Exercita a sonda Vulkan no host. Sem argumentos usa o driver encontrado (ex.: lavapipe);
// com --failures usa a biblioteca simulada e confere que cada caminho de erro libera tudo.
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "probe/probes.h"

namespace {
int failures() {
  void* mock = dlopen("libvulkan.so", RTLD_NOW);
  auto* live = mock ? reinterpret_cast<int (*)()>(dlsym(mock, "mockLive")) : nullptr;
  if (!live) return puts("vulkan mock ausente"), 1;
  int bad = 0, cases = 0;
  const auto expect = [&](const char* step, const char* stage, const char* detail, int leaked) {
    setenv("MOCK_VK", step, 1);
    const int before = live();
    poco::Text out;
    poco::probeVulkan(true, out);
    ++cases;
    if (!strstr(out.data, stage) || !strstr(out.data, detail) || live() - before != leaked) {
      ++bad;
      printf("%s: vivos=%d saida=%s", step, live() - before, out.data);
    }
  };
  expect("", "stage=OPERATION_VERIFIED", "fill_buffer_ok", 0);
  const char* const steps[][2] = {
      {"CreateInstance", "create_instance"}, {"Missing:vkCreateDevice", "instance_symbols"},
      {"EnumeratePhysicalDevices", "enumerate_devices"}, {"CreateDevice", "create_device"},
      {"Missing:vkQueueSubmit", "device_symbols"}, {"CreateBuffer", "create_buffer"},
      {"AllocateMemory", "allocate_memory"}, {"BindBufferMemory", "bind_memory"}, {"MapMemory", "map_memory"},
      {"UnmappedMemory", "map_memory_invalid_address"}, {"HalfMappedMemory", "map_memory_invalid_address"},
      {"FlushMappedMemoryRanges", "flush_memory"}, {"CreateCommandPool", "create_command_pool"},
      {"AllocateCommandBuffers", "allocate_command_buffer"}, {"BeginCommandBuffer", "begin_command_buffer"},
      {"EndCommandBuffer", "end_command_buffer"}, {"CreateFence", "create_fence"}, {"QueueSubmit", "queue_submit"},
      {"DeviceLost", "wait_fence"}, {"InvalidateMappedMemoryRanges", "invalidate_memory"},
      {"WrongContents", "wrong_contents"}};
  for (const auto& s : steps) expect(s[0], "stage=DRIVER_FAILURE", s[1], 0);
  expect("NoDevice", "stage=UNAVAILABLE", "no_physical_device", 0);
  expect("NoQueue", "stage=AVAILABLE", "no_compute_queue", 0);
  expect("NoMemory", "stage=INITIALIZED", "no_host_visible_memory", 0);
  // GPU travada: destruir seria inválido. Seis objetos ficam com o driver uma única vez; nunca se repete.
  expect("Timeout", "stage=DRIVER_FAILURE", "fence_timeout", 6);
  expect("Timeout", "stage=DRIVER_FAILURE", "previous_timeout_not_repeated", 0);
  expect("", "stage=DRIVER_FAILURE", "previous_timeout_not_repeated", 0);
  printf("vulkan mock cases=%d failures=%d\n", cases, bad);
  return bad != 0;
}
}  // namespace

int main(int argc, char** argv) {
  if (argc > 1 && strcmp(argv[1], "--failures") == 0) return failures();
  poco::Text loader, full;
  poco::probeVulkan(false, loader);
  poco::probeVulkan(true, full);
  fputs(loader.data, stdout);
  fputs("---\n", stdout);
  fputs(full.data, stdout);
  return strstr(full.data, "stage=OPERATION_VERIFIED") ? 0 : 1;
}
