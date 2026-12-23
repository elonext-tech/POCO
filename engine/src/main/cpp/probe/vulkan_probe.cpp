#define VK_NO_PROTOTYPES
#include <dlfcn.h>
#include <errno.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>
#include <vulkan/vulkan_core.h>

#include <atomic>

#include "probe/probes.h"

namespace poco {
namespace {

constexpr VkDeviceSize kBufferSize = 4096;
constexpr uint32_t kPattern = 0xA5A5A5A5u;
constexpr uint64_t kFenceTimeoutNs = 2'000'000'000ull;

const char* const kRelevantExtensions[] = {
    "VK_KHR_16bit_storage", "VK_KHR_8bit_storage", "VK_KHR_shader_float16_int8",
    "VK_KHR_shader_integer_dot_product", "VK_KHR_cooperative_matrix",
    "VK_KHR_timeline_semaphore", "VK_KHR_external_memory", "VK_KHR_external_memory_fd",
    "VK_KHR_external_semaphore_fd", "VK_KHR_storage_buffer_storage_class",
    "VK_KHR_synchronization2", "VK_KHR_buffer_device_address", "VK_EXT_subgroup_size_control",
    "VK_ANDROID_external_memory_android_hardware_buffer"};

#define POCO_VK_INSTANCE_FNS(X) \
  X(DestroyInstance) X(EnumeratePhysicalDevices) X(GetPhysicalDeviceProperties) \
  X(GetPhysicalDeviceQueueFamilyProperties) X(GetPhysicalDeviceMemoryProperties) \
  X(GetPhysicalDeviceFormatProperties) X(EnumerateDeviceExtensionProperties) \
  X(CreateDevice) X(GetDeviceProcAddr)
#define POCO_VK_DEVICE_FNS(X) \
  X(DestroyDevice) X(GetDeviceQueue) X(CreateBuffer) X(DestroyBuffer) \
  X(GetBufferMemoryRequirements) X(AllocateMemory) X(FreeMemory) X(BindBufferMemory) \
  X(MapMemory) X(FlushMappedMemoryRanges) X(InvalidateMappedMemoryRanges) \
  X(CreateCommandPool) X(DestroyCommandPool) X(AllocateCommandBuffers) X(BeginCommandBuffer) \
  X(EndCommandBuffer) X(CmdFillBuffer) X(CmdPipelineBarrier) X(QueueSubmit) X(CreateFence) \
  X(DestroyFence) X(WaitForFences)

// Depois de um travamento os recursos ficam com o driver. Repetir o teste só acumularia mais deles,
// então a sonda não volta a ser executada neste processo.
std::atomic<bool> gHung{false};

struct Vulkan {
  void* lib = nullptr;
  PFN_vkGetInstanceProcAddr getInstanceProcAddr = nullptr;
#define POCO_DECLARE(name) PFN_vk##name name = nullptr;
  POCO_VK_INSTANCE_FNS(POCO_DECLARE)
  POCO_VK_DEVICE_FNS(POCO_DECLARE)
#undef POCO_DECLARE
  VkInstance instance = VK_NULL_HANDLE;
  VkDevice device = VK_NULL_HANDLE;
  VkBuffer buffer = VK_NULL_HANDLE;
  VkDeviceMemory memory = VK_NULL_HANDLE;
  VkCommandPool pool = VK_NULL_HANDLE;
  VkFence fence = VK_NULL_HANDLE;
  bool abandoned = false;

  Vulkan() = default;
  Vulkan(const Vulkan&) = delete;
  Vulkan& operator=(const Vulkan&) = delete;

  // Após timeout a GPU ainda pode usar os recursos: destruí-los é inválido e
  // vkDeviceWaitIdle poderia bloquear para sempre. Nesse caso ficam abandonados.
  ~Vulkan() {
    if (abandoned) {
      gHung.store(true);
      return;
    }
    if (device) {
      if (fence) DestroyFence(device, fence, nullptr);
      if (pool) DestroyCommandPool(device, pool, nullptr);
      if (buffer) DestroyBuffer(device, buffer, nullptr);
      if (memory) FreeMemory(device, memory, nullptr);  // desfaz o mapeamento
      if (DestroyDevice) DestroyDevice(device, nullptr);
    }
    if (instance && DestroyInstance) DestroyInstance(instance, nullptr);
  }

  bool loadInstance() {
#define POCO_LOAD(name) \
  name = reinterpret_cast<PFN_vk##name>(getInstanceProcAddr(instance, "vk" #name));
    POCO_VK_INSTANCE_FNS(POCO_LOAD)
#undef POCO_LOAD
#define POCO_CHECK(name) &&name
    return true POCO_VK_INSTANCE_FNS(POCO_CHECK);
  }
  bool loadDevice() {
#define POCO_LOAD(name) name = reinterpret_cast<PFN_vk##name>(GetDeviceProcAddr(device, "vk" #name));
    POCO_VK_DEVICE_FNS(POCO_LOAD)
#undef POCO_LOAD
    return true POCO_VK_DEVICE_FNS(POCO_CHECK);
#undef POCO_CHECK
  }
};

struct Outcome {
  const char* stage;
  const char* detail;
  int result = 0;  // VkResult, quando existir
};

void kvVersion(Text& out, const char* key, uint32_t v) {
  out.append(key);
  out.append("=");
  out.appendUnsigned(VK_API_VERSION_MAJOR(v));
  out.append(".");
  out.appendUnsigned(VK_API_VERSION_MINOR(v));
  out.append(".");
  out.appendUnsigned(VK_API_VERSION_PATCH(v));
  out.append("\n");
}

const char* typeName(VkPhysicalDeviceType t) {
  switch (t) {
    case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU: return "integrated";
    case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU: return "discrete";
    case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU: return "virtual";
    case VK_PHYSICAL_DEVICE_TYPE_CPU: return "cpu";
    default: return "other";
  }
}

void describeExtensions(const Vulkan& vk, VkPhysicalDevice gpu, Text& out) {
  uint32_t count = 0;
  if (vk.EnumerateDeviceExtensionProperties(gpu, nullptr, &count, nullptr) != VK_SUCCESS) count = 0;
  if (count > 1024) count = 1024;
  auto* props = count ? static_cast<VkExtensionProperties*>(calloc(count, sizeof(VkExtensionProperties)))
                      : nullptr;
  out.append("ext=");
  if (props) {
    const VkResult r = vk.EnumerateDeviceExtensionProperties(gpu, nullptr, &count, props);
    if (r != VK_SUCCESS && r != VK_INCOMPLETE) count = 0;
    bool first = true;
    for (const char* wanted : kRelevantExtensions) {
      for (uint32_t i = 0; i < count; ++i) {
        if (strncmp(props[i].extensionName, wanted, VK_MAX_EXTENSION_NAME_SIZE) != 0) continue;
        if (!first) out.append(",");
        out.append(wanted);
        first = false;
        break;
      }
    }
    free(props);
  }
  out.append("\n");
}

void describeDevice(const Vulkan& vk, VkPhysicalDevice gpu, const VkPhysicalDeviceProperties& p,
                    Text& out) {
  out.kv("device", p.deviceName);
  out.kv("vendorID", p.vendorID);
  out.kv("deviceID", p.deviceID);
  out.kv("driverVersion", p.driverVersion);
  kvVersion(out, "apiVersion", p.apiVersion);
  out.kv("type", typeName(p.deviceType));
  describeExtensions(vk, gpu, out);
  out.kv("maxComputeWorkGroupInvocations", p.limits.maxComputeWorkGroupInvocations);
  out.kv("maxComputeSharedMemorySize", p.limits.maxComputeSharedMemorySize);
  out.kv("maxStorageBufferRange", p.limits.maxStorageBufferRange);

  static const struct { VkFormat format; const char* name; } kFormats[] = {
      {VK_FORMAT_R8G8B8A8_UNORM, "R8G8B8A8_UNORM"},
      {VK_FORMAT_R16G16B16A16_SFLOAT, "R16G16B16A16_SFLOAT"},
      {VK_FORMAT_ASTC_4x4_UNORM_BLOCK, "ASTC_4x4"}};
  out.append("formats=");
  bool first = true;
  for (const auto& f : kFormats) {
    VkFormatProperties fp{};
    vk.GetPhysicalDeviceFormatProperties(gpu, f.format, &fp);
    if (!(fp.optimalTilingFeatures & VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT)) continue;
    if (!first) out.append(",");
    out.append(f.name);
    first = false;
  }
  out.append("\n");
}

Outcome fail(const char* step, VkResult r) { return {"DRIVER_FAILURE", step, r}; }

// Há driver que devolve VK_SUCCESS com endereço sem mapeamento (emulador da API 30). Tocar nele é SIGSEGV
// e derruba o aplicativo; mincore só consulta o kernel e responde ENOMEM.
bool isMapped(const void* address, size_t size) {
  const long reported = sysconf(_SC_PAGESIZE);
  const uintptr_t page = reported > 0 ? static_cast<uintptr_t>(reported) : 4096;
  const uintptr_t first = reinterpret_cast<uintptr_t>(address) / page * page;
  const uintptr_t end = reinterpret_cast<uintptr_t>(address) + size;
  if (end < size) return false;
  for (uintptr_t at = first; at < end; at += page) {
    unsigned char resident = 0;
    if (mincore(reinterpret_cast<void*>(at), page, &resident) != 0 && errno == ENOMEM) return false;
  }
  return true;
}

// Preenche um buffer na GPU e confere o conteúdo na CPU.
Outcome runFill(Vulkan& vk, VkPhysicalDevice gpu, uint32_t family) {
  VkQueue queue = VK_NULL_HANDLE;
  vk.GetDeviceQueue(vk.device, family, 0, &queue);

  VkBufferCreateInfo bi{};
  bi.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
  bi.size = kBufferSize;
  bi.usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT;
  bi.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
  VkResult r = vk.CreateBuffer(vk.device, &bi, nullptr, &vk.buffer);
  if (r != VK_SUCCESS) { vk.buffer = VK_NULL_HANDLE; return fail("create_buffer", r); }

  VkMemoryRequirements req{};
  vk.GetBufferMemoryRequirements(vk.device, vk.buffer, &req);
  VkPhysicalDeviceMemoryProperties mp{};
  vk.GetPhysicalDeviceMemoryProperties(gpu, &mp);
  uint32_t type = UINT32_MAX;
  for (uint32_t i = 0; i < mp.memoryTypeCount && type == UINT32_MAX; ++i) {
    if ((req.memoryTypeBits >> i & 1u) &&
        (mp.memoryTypes[i].propertyFlags & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT)) type = i;
  }
  if (type == UINT32_MAX) return {"INITIALIZED", "no_host_visible_memory"};

  VkMemoryAllocateInfo ai{};
  ai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
  ai.allocationSize = req.size;
  ai.memoryTypeIndex = type;
  r = vk.AllocateMemory(vk.device, &ai, nullptr, &vk.memory);
  if (r != VK_SUCCESS) { vk.memory = VK_NULL_HANDLE; return fail("allocate_memory", r); }
  r = vk.BindBufferMemory(vk.device, vk.buffer, vk.memory, 0);
  if (r != VK_SUCCESS) return fail("bind_memory", r);
  void* mapped = nullptr;
  r = vk.MapMemory(vk.device, vk.memory, 0, VK_WHOLE_SIZE, 0, &mapped);
  if (r != VK_SUCCESS || !mapped) return fail("map_memory", r);
  if (!isMapped(mapped, kBufferSize)) return fail("map_memory_invalid_address", r);
  memset(mapped, 0, kBufferSize);
  VkMappedMemoryRange range{};
  range.sType = VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE;
  range.memory = vk.memory;
  range.size = VK_WHOLE_SIZE;
  r = vk.FlushMappedMemoryRanges(vk.device, 1, &range);
  if (r != VK_SUCCESS) return fail("flush_memory", r);

  VkCommandPoolCreateInfo pi{};
  pi.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
  pi.queueFamilyIndex = family;
  r = vk.CreateCommandPool(vk.device, &pi, nullptr, &vk.pool);
  if (r != VK_SUCCESS) { vk.pool = VK_NULL_HANDLE; return fail("create_command_pool", r); }
  VkCommandBufferAllocateInfo ci{};
  ci.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
  ci.commandPool = vk.pool;
  ci.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
  ci.commandBufferCount = 1;
  VkCommandBuffer cmd = VK_NULL_HANDLE;
  r = vk.AllocateCommandBuffers(vk.device, &ci, &cmd);
  if (r != VK_SUCCESS) return fail("allocate_command_buffer", r);
  VkCommandBufferBeginInfo begin{};
  begin.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
  begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
  r = vk.BeginCommandBuffer(cmd, &begin);
  if (r != VK_SUCCESS) return fail("begin_command_buffer", r);
  vk.CmdFillBuffer(cmd, vk.buffer, 0, kBufferSize, kPattern);
  VkBufferMemoryBarrier barrier{};
  barrier.sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER;
  barrier.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
  barrier.dstAccessMask = VK_ACCESS_HOST_READ_BIT;
  barrier.srcQueueFamilyIndex = barrier.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
  barrier.buffer = vk.buffer;
  barrier.size = VK_WHOLE_SIZE;
  vk.CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, 0,
                        nullptr, 1, &barrier, 0, nullptr);
  r = vk.EndCommandBuffer(cmd);
  if (r != VK_SUCCESS) return fail("end_command_buffer", r);

  VkFenceCreateInfo fi{};
  fi.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
  r = vk.CreateFence(vk.device, &fi, nullptr, &vk.fence);
  if (r != VK_SUCCESS) { vk.fence = VK_NULL_HANDLE; return fail("create_fence", r); }
  VkSubmitInfo si{};
  si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
  si.commandBufferCount = 1;
  si.pCommandBuffers = &cmd;
  r = vk.QueueSubmit(queue, 1, &si, vk.fence);
  if (r != VK_SUCCESS) return fail("queue_submit", r);
  r = vk.WaitForFences(vk.device, 1, &vk.fence, VK_TRUE, kFenceTimeoutNs);
  if (r == VK_TIMEOUT) {
    vk.abandoned = true;
    return fail("fence_timeout_2s_resources_abandoned", r);
  }
  // Com DEVICE_LOST a especificação permite destruir os objetos.
  if (r != VK_SUCCESS) {
    vk.abandoned = r != VK_ERROR_DEVICE_LOST;
    return fail("wait_fence", r);
  }
  r = vk.InvalidateMappedMemoryRanges(vk.device, 1, &range);
  if (r != VK_SUCCESS) return fail("invalidate_memory", r);
  const auto* words = static_cast<const volatile uint32_t*>(mapped);
  for (size_t i = 0; i < kBufferSize / sizeof(uint32_t); ++i) {
    if (words[i] != kPattern) return fail("wrong_contents", VK_SUCCESS);
  }
  return {"OPERATION_VERIFIED", "fill_buffer_ok"};
}

Outcome probe(bool run, Text& body) {
  Vulkan vk;
  vk.lib = openSystemLibrary("libvulkan.so");
  if (!vk.lib) return {"UNAVAILABLE", "loader_missing"};
  vk.getInstanceProcAddr =
      reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(vk.lib, "vkGetInstanceProcAddr"));
  if (!vk.getInstanceProcAddr) return {"UNAVAILABLE", "loader_symbols_missing"};
  const auto createInstance = reinterpret_cast<PFN_vkCreateInstance>(
      vk.getInstanceProcAddr(VK_NULL_HANDLE, "vkCreateInstance"));
  const auto enumerateVersion = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(
      vk.getInstanceProcAddr(VK_NULL_HANDLE, "vkEnumerateInstanceVersion"));
  if (!createInstance) return {"UNAVAILABLE", "loader_symbols_missing"};
  uint32_t version = VK_API_VERSION_1_0;  // loader 1.0 não tem a função
  if (enumerateVersion && enumerateVersion(&version) != VK_SUCCESS) version = VK_API_VERSION_1_0;
  kvVersion(body, "version", version);
  if (!run) return {"AVAILABLE", "loader_ok"};
  if (gHung.load()) return {"DRIVER_FAILURE", "previous_timeout_not_repeated"};

  VkApplicationInfo app{};
  app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
  app.pApplicationName = "poco_engine";
  app.apiVersion = version;
  VkInstanceCreateInfo ii{};
  ii.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
  ii.pApplicationInfo = &app;
  VkResult r = createInstance(&ii, nullptr, &vk.instance);
  if (r != VK_SUCCESS) {
    vk.instance = VK_NULL_HANDLE;
    if (r == VK_ERROR_INCOMPATIBLE_DRIVER) return {"UNAVAILABLE", "no_driver", r};
    return fail("create_instance", r);
  }
  if (!vk.loadInstance()) return fail("instance_symbols", VK_SUCCESS);

  VkPhysicalDevice gpus[8] = {};
  uint32_t count = 8;
  r = vk.EnumeratePhysicalDevices(vk.instance, &count, gpus);
  if (r != VK_SUCCESS && r != VK_INCOMPLETE) return fail("enumerate_devices", r);
  if (count == 0) return {"UNAVAILABLE", "no_physical_device"};
  // Prefere GPU real a implementação por software.
  VkPhysicalDevice gpu = gpus[0];
  VkPhysicalDeviceProperties props{};
  vk.GetPhysicalDeviceProperties(gpu, &props);
  for (uint32_t i = 1; i < count && props.deviceType == VK_PHYSICAL_DEVICE_TYPE_CPU; ++i) {
    gpu = gpus[i];
    vk.GetPhysicalDeviceProperties(gpu, &props);
  }
  describeDevice(vk, gpu, props, body);

  // Em Vulkan 1.0 vkCmdFillBuffer exige fila de computação ou gráfica.
  VkQueueFamilyProperties families[16] = {};
  uint32_t familyCount = 16;
  vk.GetPhysicalDeviceQueueFamilyProperties(gpu, &familyCount, families);
  uint32_t family = UINT32_MAX;
  for (uint32_t i = 0; i < familyCount && family == UINT32_MAX; ++i) {
    if (families[i].queueCount && (families[i].queueFlags & VK_QUEUE_COMPUTE_BIT)) family = i;
  }
  if (family == UINT32_MAX) return {"AVAILABLE", "no_compute_queue"};

  const float priority = 1.0f;
  VkDeviceQueueCreateInfo qi{};
  qi.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
  qi.queueFamilyIndex = family;
  qi.queueCount = 1;
  qi.pQueuePriorities = &priority;
  VkDeviceCreateInfo di{};
  di.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
  di.queueCreateInfoCount = 1;
  di.pQueueCreateInfos = &qi;
  r = vk.CreateDevice(gpu, &di, nullptr, &vk.device);
  if (r != VK_SUCCESS) { vk.device = VK_NULL_HANDLE; return fail("create_device", r); }
  if (!vk.loadDevice()) return fail("device_symbols", VK_SUCCESS);
  return runFill(vk, gpu, family);
}

}  // namespace

void probeVulkan(bool run, Text& out) {
  static_assert(Text::kCapacity >= 4096);
  Text body;
  const Outcome o = probe(run, body);
  out.kv("stage", o.stage);
  out.append(body.data);
  out.append("detail=");
  out.append(o.detail);
  if (o.result != 0) {
    out.append(" vkresult ");
    out.appendSigned(o.result);
  }
  out.append("\n");
}

}  // namespace poco
