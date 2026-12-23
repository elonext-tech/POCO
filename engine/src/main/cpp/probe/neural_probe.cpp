#include <android/NeuralNetworksTypes.h>
#include <dlfcn.h>
#include <string.h>

#include "probe/probes.h"

// Assinaturas de <android/NeuralNetworks.h>, resolvidas por dlsym (API 29+).
namespace poco {
namespace {

using Device = ANeuralNetworksDevice;
using Model = ANeuralNetworksModel;
using Compilation = ANeuralNetworksCompilation;
using Execution = ANeuralNetworksExecution;
using OperandType = ANeuralNetworksOperandType;

struct Nnapi {
  void* handle = nullptr;
  int (*getDeviceCount)(uint32_t*);
  int (*getDevice)(uint32_t, Device**);
  int (*getName)(const Device*, const char**);
  int (*getType)(const Device*, int32_t*);
  int (*getVersion)(const Device*, const char**);
  int (*getFeatureLevel)(const Device*, int64_t*);
  int (*modelCreate)(Model**);
  void (*modelFree)(Model*);
  int (*modelFinish)(Model*);
  int (*addOperand)(Model*, const OperandType*);
  int (*setOperandValue)(Model*, int32_t, const void*, size_t);
  int (*addOperation)(Model*, ANeuralNetworksOperationType, uint32_t, const uint32_t*, uint32_t,
                      const uint32_t*);
  int (*identifyIo)(Model*, uint32_t, const uint32_t*, uint32_t, const uint32_t*);
  int (*getSupported)(const Model*, const Device* const*, uint32_t, bool*);
  int (*compilationCreate)(Model*, const Device* const*, uint32_t, Compilation**);
  int (*compilationFinish)(Compilation*);
  void (*compilationFree)(Compilation*);
  int (*executionCreate)(Compilation*, Execution**);
  int (*setInput)(Execution*, int32_t, const OperandType*, const void*, size_t);
  int (*setOutput)(Execution*, int32_t, const OperandType*, void*, size_t);
  int (*compute)(Execution*);
  void (*executionFree)(Execution*);
  bool canList = false;
  bool canRun = false;

  template <typename F>
  bool load(F& fn, const char* symbol) {
    fn = reinterpret_cast<F>(dlsym(handle, symbol));
    return fn != nullptr;
  }

  Nnapi() {
    handle = dlopen("libneuralnetworks.so", RTLD_NOW | RTLD_LOCAL);
    if (!handle) return;
    canList = load(getDeviceCount, "ANeuralNetworks_getDeviceCount") &&
              load(getDevice, "ANeuralNetworks_getDevice") &&
              load(getName, "ANeuralNetworksDevice_getName") &&
              load(getType, "ANeuralNetworksDevice_getType") &&
              load(getVersion, "ANeuralNetworksDevice_getVersion") &&
              load(getFeatureLevel, "ANeuralNetworksDevice_getFeatureLevel");
    canRun = canList && load(modelCreate, "ANeuralNetworksModel_create") &&
             load(modelFree, "ANeuralNetworksModel_free") &&
             load(modelFinish, "ANeuralNetworksModel_finish") &&
             load(addOperand, "ANeuralNetworksModel_addOperand") &&
             load(setOperandValue, "ANeuralNetworksModel_setOperandValue") &&
             load(addOperation, "ANeuralNetworksModel_addOperation") &&
             load(identifyIo, "ANeuralNetworksModel_identifyInputsAndOutputs") &&
             load(getSupported, "ANeuralNetworksModel_getSupportedOperationsForDevices") &&
             load(compilationCreate, "ANeuralNetworksCompilation_createForDevices") &&
             load(compilationFinish, "ANeuralNetworksCompilation_finish") &&
             load(compilationFree, "ANeuralNetworksCompilation_free") &&
             load(executionCreate, "ANeuralNetworksExecution_create") &&
             load(setInput, "ANeuralNetworksExecution_setInput") &&
             load(setOutput, "ANeuralNetworksExecution_setOutput") &&
             load(compute, "ANeuralNetworksExecution_compute") &&
             load(executionFree, "ANeuralNetworksExecution_free");
  }
  ~Nnapi() {
    if (handle) dlclose(handle);
  }
  Nnapi(const Nnapi&) = delete;
  Nnapi& operator=(const Nnapi&) = delete;
};

constexpr int kOk = ANEURALNETWORKS_NO_ERROR;

// Liberta por ordem inversa em todos os caminhos.
struct Session {
  const Nnapi& nn;
  Model* model = nullptr;
  Compilation* compilation = nullptr;
  Execution* execution = nullptr;
  ~Session() {
    if (execution) nn.executionFree(execution);
    if (compilation) nn.compilationFree(compilation);
    if (model) nn.modelFree(model);
  }
};

const Device* findDevice(const Nnapi& nn, const char* wanted) {
  uint32_t count = 0;
  if (nn.getDeviceCount(&count) != kOk) return nullptr;
  for (uint32_t i = 0; i < count; ++i) {
    Device* device = nullptr;
    const char* name = nullptr;
    if (nn.getDevice(i, &device) != kOk || nn.getName(device, &name) != kOk || !name) continue;
    Text clean;  // o Kotlin só conhece o nome limpo
    clean.appendClean(name);
    if (strcmp(clean.data, wanted) == 0) return device;
  }
  return nullptr;
}

const char* runAdd(const Nnapi& nn, const Device* device) {
  Session s{nn};
  const uint32_t dims[1] = {4};
  OperandType tensor{};
  tensor.type = ANEURALNETWORKS_TENSOR_FLOAT32;
  tensor.dimensionCount = 1;
  tensor.dimensions = dims;
  OperandType scalar{};
  scalar.type = ANEURALNETWORKS_INT32;
  const int32_t noActivation = ANEURALNETWORKS_FUSED_NONE;
  const uint32_t opInputs[3] = {0, 1, 2};
  const uint32_t output[1] = {3};

  if (nn.modelCreate(&s.model) != kOk) return "model_create";
  if (nn.addOperand(s.model, &tensor) != kOk || nn.addOperand(s.model, &tensor) != kOk ||
      nn.addOperand(s.model, &scalar) != kOk || nn.addOperand(s.model, &tensor) != kOk ||
      nn.setOperandValue(s.model, 2, &noActivation, sizeof noActivation) != kOk ||
      nn.addOperation(s.model, ANEURALNETWORKS_ADD, 3, opInputs, 1, output) != kOk ||
      nn.identifyIo(s.model, 2, opInputs, 1, output) != kOk || nn.modelFinish(s.model) != kOk) {
    return "model_build";
  }
  bool supported[1] = {false};
  if (nn.getSupported(s.model, &device, 1, supported) != kOk) return "supported_query";
  if (!supported[0]) return "unsupported_operation";
  if (nn.compilationCreate(s.model, &device, 1, &s.compilation) != kOk) return "compilation_create";
  if (nn.compilationFinish(s.compilation) != kOk) return "compilation_finish";
  if (nn.executionCreate(s.compilation, &s.execution) != kOk) return "execution_create";

  const float a[4] = {1.0f, -2.5f, 1024.0f, 0.125f};
  const float b[4] = {2.0f, 2.5f, -0.5f, 0.25f};
  float out[4] = {-1.0f, -1.0f, -1.0f, -1.0f};
  if (nn.setInput(s.execution, 0, nullptr, a, sizeof a) != kOk ||
      nn.setInput(s.execution, 1, nullptr, b, sizeof b) != kOk ||
      nn.setOutput(s.execution, 0, nullptr, out, sizeof out) != kOk) {
    return "execution_io";
  }
  if (nn.compute(s.execution) != kOk) return "compute";
  for (int i = 0; i < 4; ++i) {
    // Tolerância: aceleradores podem calcular em FP16 (ulp 0.5 perto de 1024).
    const float diff = out[i] - (a[i] + b[i]);
    if (!(diff <= 0.5f && diff >= -0.5f) || (i != 2 && !(diff < 0.01f && diff > -0.01f))) {
      return "wrong_result";
    }
  }
  return nullptr;
}

}  // namespace

int neuralDeviceCount() {
  const Nnapi nn;
  uint32_t count = 0;
  if (!nn.canList || nn.getDeviceCount(&count) != kOk) return -1;
  return count > 64 ? 64 : static_cast<int>(count);
}

bool neuralDevice(int index, Text& out) {
  const Nnapi nn;
  Device* device = nullptr;
  const char* name = nullptr;
  const char* version = nullptr;
  int32_t type = 0;
  int64_t level = 0;
  if (!nn.canList || nn.getDevice(static_cast<uint32_t>(index), &device) != kOk ||
      nn.getName(device, &name) != kOk || !name) {
    return false;
  }
  if (nn.getType(device, &type) != kOk) type = ANEURALNETWORKS_DEVICE_UNKNOWN;
  if (nn.getVersion(device, &version) != kOk) version = nullptr;
  if (nn.getFeatureLevel(device, &level) != kOk) level = -1;
  out.appendClean(name);
  out.append("|");
  out.appendSigned(type);
  out.append("|");
  out.appendClean(version);
  out.append("|");
  out.appendSigned(level);
  return true;
}

void verifyNeuralDevice(const char* deviceName, Text& out) {
  const char* reason;
  if (!deviceName) {
    reason = "null_name";
  } else {
    const Nnapi nn;
    if (!nn.canRun) {
      reason = "nnapi_unavailable";
    } else if (const Device* device = findDevice(nn, deviceName)) {
      reason = runAdd(nn, device);
    } else {
      reason = "device_not_found";
    }
  }
  if (reason) out.append("FAIL:");
  out.append(reason ? reason : "OK");
}

}  // namespace poco
