#include <dlfcn.h>
#include <string.h>
#include <sys/system_properties.h>

#include "probe/probes.h"

namespace poco {

bool readProperty(const char* name, Text& out) {
  if (!name || !*name) return false;
  const prop_info* info = __system_property_find(name);
  if (!info) return false;
  __system_property_read_callback(
      info,
      [](void* cookie, const char*, const char* value, uint32_t) {
        static_cast<Text*>(cookie)->append(value);
      },
      &out);
  return out.size > 0;
}

bool isLoadable(const char* soname) {
  static const char* const kAllowed[] = {"libcdsprpc.so", "libQnnHtp.so",
                                         "libneuronusdk_adapter.mtk.so",
                                         "libneuron_adapter_mgvi.so", "libOpenCL.so"};
  if (!soname) return false;
  for (const char* allowed : kAllowed) {
    if (strcmp(soname, allowed) != 0) continue;
    void* handle = dlopen(allowed, RTLD_NOW | RTLD_LOCAL);
    if (!handle) return false;
    dlclose(handle);
    return true;
  }
  return false;
}

}  // namespace poco
