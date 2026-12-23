// Exercita a sonda Vulkan real no host (loader + driver, ex.: lavapipe).
#include <stdio.h>
#include <string.h>

#include "probe/probes.h"

int main() {
  poco::Text loader, full;
  poco::probeVulkan(false, loader);
  poco::probeVulkan(true, full);
  fputs(loader.data, stdout);
  fputs("---\n", stdout);
  fputs(full.data, stdout);
  return strstr(full.data, "stage=OPERATION_VERIFIED") ? 0 : 1;
}
