// libneuralnetworks.so simulada: MOCK_FAIL=<etapa> injeta falhas; conta objetos vivos.
#include <android/NeuralNetworksTypes.h>
#include <stdlib.h>
#include <string.h>

struct ANeuralNetworksDevice { const char* name; bool supported; };
struct ANeuralNetworksModel { int ops; };
struct ANeuralNetworksCompilation { bool finished; };
struct ANeuralNetworksExecution { const float* in[2]; float* out; };

namespace {
ANeuralNetworksDevice gDevices[2] = {{"mock|npu\n", true}, {"mock-empty", false}};
int gLive = 0;
int rc(const char* step) {
  const char* f = getenv("MOCK_FAIL");
  return f && strcmp(f, step) == 0 ? ANEURALNETWORKS_OP_FAILED : ANEURALNETWORKS_NO_ERROR;
}
}  // namespace

extern "C" {
int mockLive() { return gLive; }
int ANeuralNetworks_getDeviceCount(uint32_t* n) { *n = 2; return rc("count"); }
int ANeuralNetworks_getDevice(uint32_t i, ANeuralNetworksDevice** d) {
  if (i > 1) return ANEURALNETWORKS_BAD_DATA;
  *d = &gDevices[i];
  return 0;
}
int ANeuralNetworksDevice_getName(const ANeuralNetworksDevice* d, const char** n) { *n = d->name; return 0; }
int ANeuralNetworksDevice_getType(const ANeuralNetworksDevice*, int32_t* t) { *t = 4; return 0; }
int ANeuralNetworksDevice_getVersion(const ANeuralNetworksDevice*, const char** v) { *v = "1.0"; return 0; }
int ANeuralNetworksDevice_getFeatureLevel(const ANeuralNetworksDevice*, int64_t* l) { *l = 30; return 0; }
int ANeuralNetworksModel_create(ANeuralNetworksModel** m) { *m = new ANeuralNetworksModel{0}; ++gLive; return 0; }
void ANeuralNetworksModel_free(ANeuralNetworksModel* m) { delete m; --gLive; }
int ANeuralNetworksModel_finish(ANeuralNetworksModel* m) { return m->ops == 1 ? rc("finish") : ANEURALNETWORKS_BAD_STATE; }
int ANeuralNetworksModel_addOperand(ANeuralNetworksModel*, const ANeuralNetworksOperandType*) { return 0; }
int ANeuralNetworksModel_setOperandValue(ANeuralNetworksModel*, int32_t, const void*, size_t) { return 0; }
int ANeuralNetworksModel_addOperation(ANeuralNetworksModel* m, ANeuralNetworksOperationType t, uint32_t,
                                      const uint32_t*, uint32_t, const uint32_t*) {
  m->ops += t == ANEURALNETWORKS_ADD;
  return 0;
}
int ANeuralNetworksModel_identifyInputsAndOutputs(ANeuralNetworksModel*, uint32_t, const uint32_t*,
                                                  uint32_t, const uint32_t*) { return 0; }
int ANeuralNetworksModel_getSupportedOperationsForDevices(const ANeuralNetworksModel*,
                                                          const ANeuralNetworksDevice* const* d,
                                                          uint32_t, bool* s) {
  *s = d[0]->supported;
  return 0;
}
int ANeuralNetworksCompilation_createForDevices(ANeuralNetworksModel*, const ANeuralNetworksDevice* const*,
                                                uint32_t, ANeuralNetworksCompilation** c) {
  *c = new ANeuralNetworksCompilation{false};
  ++gLive;
  return 0;
}
int ANeuralNetworksCompilation_finish(ANeuralNetworksCompilation*) { return rc("compile"); }
void ANeuralNetworksCompilation_free(ANeuralNetworksCompilation* c) { delete c; --gLive; }
int ANeuralNetworksExecution_create(ANeuralNetworksCompilation*, ANeuralNetworksExecution** e) {
  *e = new ANeuralNetworksExecution{};
  ++gLive;
  return 0;
}
int ANeuralNetworksExecution_setInput(ANeuralNetworksExecution* e, int32_t i,
                                      const ANeuralNetworksOperandType*, const void* p, size_t) {
  e->in[i] = static_cast<const float*>(p);
  return 0;
}
int ANeuralNetworksExecution_setOutput(ANeuralNetworksExecution* e, int32_t,
                                       const ANeuralNetworksOperandType*, void* p, size_t) {
  e->out = static_cast<float*>(p);
  return 0;
}
int ANeuralNetworksExecution_compute(ANeuralNetworksExecution* e) {
  const float bias = rc("wrong") ? 1.0f : 0.0f;
  for (int i = 0; i < 4; ++i) e->out[i] = e->in[0][i] + e->in[1][i] + bias;
  return rc("compute");
}
void ANeuralNetworksExecution_free(ANeuralNetworksExecution* e) { delete e; --gLive; }
}
