#include <jni.h>

#include "cpu/cpu_info.h"
#include "kernels/dispatch.h"
#include "probe/probes.h"

// Contrato: com.elonext.poco.engine.nativelayer.NativeBridge (object, @JvmStatic external).
namespace {
using namespace poco;

constexpr char kBridgeClass[] = "com/elonext/poco/engine/nativelayer/NativeBridge";

void throwIllegalArgument(JNIEnv* env, const char* message) {
  if (env->ExceptionCheck()) return;
  jclass type = env->FindClass("java/lang/IllegalArgumentException");
  if (!type) return;  // já há exceção pendente
  env->ThrowNew(type, message);
  env->DeleteLocalRef(type);
}

// NewStringUTF exige UTF-8 modificado válido; convertemos nós próprios.
jstring toJava(JNIEnv* env, const Text& text) {
  uint16_t units[Text::kCapacity];
  const size_t n = utf8ToUtf16(text.data, text.size, units, Text::kCapacity);
  return env->NewString(reinterpret_cast<const jchar*>(units), static_cast<jsize>(n));
}

jlongArray toJava(JNIEnv* env, const jlong* values, jsize n) {
  jlongArray array = env->NewLongArray(n);
  if (array) env->SetLongArrayRegion(array, 0, n, values);
  return array;
}

// Texto de entrada; null ou falha de alocação => data == nullptr.
struct Utf {
  JNIEnv* env;
  jstring source;
  const char* data;
  Utf(JNIEnv* e, jstring s) : env(e), source(s), data(s ? e->GetStringUTFChars(s, nullptr) : nullptr) {}
  ~Utf() { if (data) env->ReleaseStringUTFChars(source, data); }
  Utf(const Utf&) = delete;
  Utf& operator=(const Utf&) = delete;
};

jlongArray nCpu(JNIEnv* env, jclass) {
  const CpuInfo i = detectCpu();
  const jlong v[8] = {static_cast<jlong>(i.hwcap), static_cast<jlong>(i.hwcap2),
                      i.coresConfigured, i.coresOnline, i.pageSize, i.arch,
                      i.masksKnown ? static_cast<jlong>(i.libraryMask) : -1,
                      i.masksKnown ? static_cast<jlong>(i.hwcapMask) : -1};
  return toJava(env, v, 8);
}

jlongArray nVerifyKernels(JNIEnv* env, jclass) {
  const KernelReport r = verifyProcessKernels();
  const jlong v[3] = {r.active, static_cast<jlong>(r.verified), static_cast<jlong>(r.mismatched)};
  return toJava(env, v, 3);
}

jint nDotI8(JNIEnv* env, jclass, jbyteArray a, jbyteArray b) {
  if (!a || !b) {
    throwIllegalArgument(env, "null array");
    return 0;
  }
  const jsize n = env->GetArrayLength(a);
  if (n != env->GetArrayLength(b)) {
    throwIllegalArgument(env, "length mismatch");
    return 0;
  }
  if (n == 0) return 0;
  activeDotKernel();  // inicializa fora da região crítica
  jint result = 0;
  void* pa = env->GetPrimitiveArrayCritical(a, nullptr);
  void* pb = pa ? env->GetPrimitiveArrayCritical(b, nullptr) : nullptr;
  if (pb) {
    result = dotI8(static_cast<const int8_t*>(pa), static_cast<const int8_t*>(pb),
                   static_cast<size_t>(n));
    env->ReleasePrimitiveArrayCritical(b, pb, JNI_ABORT);
  }
  if (pa) env->ReleasePrimitiveArrayCritical(a, pa, JNI_ABORT);
  if (!pb && !env->ExceptionCheck()) {
    // Nunca devolver 0 silencioso por falta de memória.
    jclass oom = env->FindClass("java/lang/OutOfMemoryError");
    if (oom) env->ThrowNew(oom, "array access");
  }
  return result;
}

jstring nProperty(JNIEnv* env, jclass, jstring name) {
  const Utf key(env, name);
  Text value;
  if (!key.data || !readProperty(key.data, value)) return nullptr;
  return toJava(env, value);
}

jstring nVulkan(JNIEnv* env, jclass, jboolean run) {
  Text out;
  probeVulkan(run == JNI_TRUE, out);
  return toJava(env, out);
}

jobjectArray nNeuralDevices(JNIEnv* env, jclass) {
  const int count = neuralDeviceCount();
  if (count < 0) return nullptr;
  jclass stringClass = env->FindClass("java/lang/String");
  if (!stringClass) return nullptr;
  jobjectArray array = env->NewObjectArray(count, stringClass, nullptr);
  env->DeleteLocalRef(stringClass);
  for (int i = 0; array && i < count; ++i) {
    Text entry;
    if (!neuralDevice(i, entry)) {
      entry = Text{};
      entry.append("?|0||-1");  // dispositivo que não respondeu; nunca elemento null
    }
    jstring item = toJava(env, entry);
    if (!item) return nullptr;
    env->SetObjectArrayElement(array, i, item);
    env->DeleteLocalRef(item);
    if (env->ExceptionCheck()) return nullptr;
  }
  return array;
}

jstring nNeuralVerify(JNIEnv* env, jclass, jstring deviceName) {
  const Utf name(env, deviceName);
  if (env->ExceptionCheck()) return nullptr;
  Text out;
  verifyNeuralDevice(name.data, out);
  return toJava(env, out);
}

jboolean nLoadable(JNIEnv* env, jclass, jstring soname) {
  const Utf name(env, soname);
  return name.data && isLoadable(name.data) ? JNI_TRUE : JNI_FALSE;
}

const JNINativeMethod kMethods[] = {
    {"nCpu", "()[J", reinterpret_cast<void*>(nCpu)},
    {"nVerifyKernels", "()[J", reinterpret_cast<void*>(nVerifyKernels)},
    {"nDotI8", "([B[B)I", reinterpret_cast<void*>(nDotI8)},
    {"nProperty", "(Ljava/lang/String;)Ljava/lang/String;", reinterpret_cast<void*>(nProperty)},
    {"nVulkan", "(Z)Ljava/lang/String;", reinterpret_cast<void*>(nVulkan)},
    {"nNeuralDevices", "()[Ljava/lang/String;", reinterpret_cast<void*>(nNeuralDevices)},
    {"nNeuralVerify", "(Ljava/lang/String;)Ljava/lang/String;", reinterpret_cast<void*>(nNeuralVerify)},
    {"nLoadable", "(Ljava/lang/String;)Z", reinterpret_cast<void*>(nLoadable)},
};

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
  JNIEnv* env = nullptr;
  if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || !env) return JNI_ERR;
  jclass bridge = env->FindClass(kBridgeClass);
  if (!bridge) return JNI_ERR;
  const jint rc = env->RegisterNatives(bridge, kMethods, sizeof kMethods / sizeof kMethods[0]);
  env->DeleteLocalRef(bridge);
  return rc == JNI_OK ? JNI_VERSION_1_6 : JNI_ERR;
}
