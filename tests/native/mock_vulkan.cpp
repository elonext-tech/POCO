// libvulkan.so simulada: MOCK_VK=<função> faz aquela chamada falhar; conta objetos vivos.
#define VK_NO_PROTOTYPES
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>
#include <vulkan/vulkan_core.h>

namespace {
int gLive = 0;
int gHandle = 0;
uint32_t gMemory[1024];

bool failing(const char* step) {
  const char* f = getenv("MOCK_VK");
  return f && strcmp(f, step) == 0;
}
VkResult rc(const char* step) { return failing(step) ? VK_ERROR_INITIALIZATION_FAILED : VK_SUCCESS; }

template <typename T>
VkResult create(const char* step, T* out) {
  const VkResult r = rc(step);
  if (r != VK_SUCCESS) return r;
  *out = reinterpret_cast<T>(&gHandle);
  ++gLive;
  return r;
}

VkResult CreateInstance(const VkInstanceCreateInfo*, const VkAllocationCallbacks*, VkInstance* o) { return create("CreateInstance", o); }
void DestroyInstance(VkInstance, const VkAllocationCallbacks*) { --gLive; }
VkResult EnumeratePhysicalDevices(VkInstance, uint32_t* n, VkPhysicalDevice* d) {
  *n = failing("NoDevice") ? 0 : 1;
  if (*n) d[0] = reinterpret_cast<VkPhysicalDevice>(&gHandle);
  return rc("EnumeratePhysicalDevices");
}
void GetPhysicalDeviceProperties(VkPhysicalDevice, VkPhysicalDeviceProperties* p) {
  strcpy(p->deviceName, "mock");
  p->deviceType = VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU;
}
void GetPhysicalDeviceQueueFamilyProperties(VkPhysicalDevice, uint32_t* n, VkQueueFamilyProperties* q) {
  *n = 1;
  q[0].queueCount = 1;
  q[0].queueFlags = failing("NoQueue") ? 0 : VK_QUEUE_COMPUTE_BIT;
}
void GetPhysicalDeviceMemoryProperties(VkPhysicalDevice, VkPhysicalDeviceMemoryProperties* m) {
  m->memoryTypeCount = 1;
  m->memoryTypes[0].propertyFlags = failing("NoMemory") ? 0 : VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT;
}
void GetPhysicalDeviceFormatProperties(VkPhysicalDevice, VkFormat, VkFormatProperties*) {}
VkResult EnumerateDeviceExtensionProperties(VkPhysicalDevice, const char*, uint32_t* n, VkExtensionProperties*) { *n = 0; return VK_SUCCESS; }
VkResult CreateDevice(VkPhysicalDevice, const VkDeviceCreateInfo*, const VkAllocationCallbacks*, VkDevice* o) { return create("CreateDevice", o); }
void DestroyDevice(VkDevice, const VkAllocationCallbacks*) { --gLive; }
void GetDeviceQueue(VkDevice, uint32_t, uint32_t, VkQueue* q) { *q = reinterpret_cast<VkQueue>(&gHandle); }
VkResult CreateBuffer(VkDevice, const VkBufferCreateInfo*, const VkAllocationCallbacks*, VkBuffer* o) { return create("CreateBuffer", o); }
void DestroyBuffer(VkDevice, VkBuffer, const VkAllocationCallbacks*) { --gLive; }
void GetBufferMemoryRequirements(VkDevice, VkBuffer, VkMemoryRequirements* r) { *r = {4096, 4, 1}; }
VkResult AllocateMemory(VkDevice, const VkMemoryAllocateInfo*, const VkAllocationCallbacks*, VkDeviceMemory* o) { return create("AllocateMemory", o); }
void FreeMemory(VkDevice, VkDeviceMemory, const VkAllocationCallbacks*) { --gLive; }
VkResult BindBufferMemory(VkDevice, VkBuffer, VkDeviceMemory, VkDeviceSize) { return rc("BindBufferMemory"); }
VkResult MapMemory(VkDevice, VkDeviceMemory, VkDeviceSize, VkDeviceSize, VkMemoryMapFlags, void** p) {
  *p = gMemory;
  // Driver que anuncia sucesso com endereço sem mapeamento, visto no emulador da API 30.
  if (failing("UnmappedMemory") || failing("HalfMappedMemory")) {
    const size_t page = static_cast<size_t>(sysconf(_SC_PAGESIZE));
    auto* region = static_cast<char*>(mmap(nullptr, 2 * page, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0));
    munmap(region + page, page);
    *p = region + (failing("UnmappedMemory") ? page : page - 64);
  }
  return rc("MapMemory");
}
VkResult FlushMappedMemoryRanges(VkDevice, uint32_t, const VkMappedMemoryRange*) { return rc("FlushMappedMemoryRanges"); }
VkResult InvalidateMappedMemoryRanges(VkDevice, uint32_t, const VkMappedMemoryRange*) { return rc("InvalidateMappedMemoryRanges"); }
VkResult CreateCommandPool(VkDevice, const VkCommandPoolCreateInfo*, const VkAllocationCallbacks*, VkCommandPool* o) { return create("CreateCommandPool", o); }
void DestroyCommandPool(VkDevice, VkCommandPool, const VkAllocationCallbacks*) { --gLive; }
VkResult AllocateCommandBuffers(VkDevice, const VkCommandBufferAllocateInfo*, VkCommandBuffer* o) { *o = reinterpret_cast<VkCommandBuffer>(&gHandle); return rc("AllocateCommandBuffers"); }
VkResult BeginCommandBuffer(VkCommandBuffer, const VkCommandBufferBeginInfo*) { return rc("BeginCommandBuffer"); }
VkResult EndCommandBuffer(VkCommandBuffer) { return rc("EndCommandBuffer"); }
void CmdFillBuffer(VkCommandBuffer, VkBuffer, VkDeviceSize, VkDeviceSize, uint32_t v) {
  for (uint32_t& w : gMemory) w = failing("WrongContents") ? 0 : v;
}
void CmdPipelineBarrier(VkCommandBuffer, VkPipelineStageFlags, VkPipelineStageFlags, VkDependencyFlags, uint32_t, const VkMemoryBarrier*,
                        uint32_t, const VkBufferMemoryBarrier*, uint32_t, const VkImageMemoryBarrier*) {}
VkResult QueueSubmit(VkQueue, uint32_t, const VkSubmitInfo*, VkFence) { return rc("QueueSubmit"); }
VkResult CreateFence(VkDevice, const VkFenceCreateInfo*, const VkAllocationCallbacks*, VkFence* o) { return create("CreateFence", o); }
void DestroyFence(VkDevice, VkFence, const VkAllocationCallbacks*) { --gLive; }
VkResult WaitForFences(VkDevice, uint32_t, const VkFence*, VkBool32, uint64_t) {
  if (failing("Timeout")) return VK_TIMEOUT;
  return failing("DeviceLost") ? VK_ERROR_DEVICE_LOST : VK_SUCCESS;
}

PFN_vkVoidFunction find(const char* name) {
  const char* missing = getenv("MOCK_VK");
  if (missing && strncmp(missing, "Missing:", 8) == 0 && strcmp(missing + 8, name) == 0) return nullptr;
#define FN(f) if (strcmp(name, "vk" #f) == 0) return reinterpret_cast<PFN_vkVoidFunction>(f);
  FN(CreateInstance) FN(DestroyInstance) FN(EnumeratePhysicalDevices) FN(GetPhysicalDeviceProperties)
  FN(GetPhysicalDeviceQueueFamilyProperties) FN(GetPhysicalDeviceMemoryProperties) FN(GetPhysicalDeviceFormatProperties)
  FN(EnumerateDeviceExtensionProperties) FN(CreateDevice) FN(DestroyDevice) FN(GetDeviceQueue) FN(CreateBuffer)
  FN(DestroyBuffer) FN(GetBufferMemoryRequirements) FN(AllocateMemory) FN(FreeMemory) FN(BindBufferMemory) FN(MapMemory)
  FN(FlushMappedMemoryRanges) FN(InvalidateMappedMemoryRanges) FN(CreateCommandPool) FN(DestroyCommandPool)
  FN(AllocateCommandBuffers) FN(BeginCommandBuffer) FN(EndCommandBuffer) FN(CmdFillBuffer) FN(CmdPipelineBarrier)
  FN(QueueSubmit) FN(CreateFence) FN(DestroyFence) FN(WaitForFences)
#undef FN
  return nullptr;
}
PFN_vkVoidFunction deviceProc(VkDevice, const char* name) { return find(name); }
}  // namespace

extern "C" {
int mockLive() { return gLive; }
PFN_vkVoidFunction vkGetInstanceProcAddr(VkInstance, const char* name) {
  return strcmp(name, "vkGetDeviceProcAddr") == 0 ? reinterpret_cast<PFN_vkVoidFunction>(deviceProc) : find(name);
}
}
