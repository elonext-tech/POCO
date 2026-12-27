/*
 * libelxort: a thin JNI bridge over the ONNX Runtime C API (ADR-021).
 *
 * It runs ONNX models (OCR detection/recognition, orientation, classifiers, rerankers) on the SAME
 * libonnxruntime.so that the app already ships for sherpa-onnx, so no second runtime is packaged.
 * One generic session type: float32 / int64 / int32 / uint8 inputs, float32 / int64 / int32 outputs.
 * Inputs are copied into native buffers (a Java array is never pinned across Run) and freed after Run;
 * outputs are copied into new Java arrays. Every OrtStatus is checked and turned into IOException.
 */
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include "onnxruntime_c_api.h"

static const OrtApi *api;
static OrtEnv *env;
static pthread_mutex_t env_lock = PTHREAD_MUTEX_INITIALIZER;

typedef struct {
    OrtSession *session;
    size_t n_in, n_out;
    char **in_names, **out_names;
} Handle;

static void throw_io(JNIEnv *e, const char *msg) {
    jclass c = (*e)->FindClass(e, "java/io/IOException");
    if (c) (*e)->ThrowNew(e, c, msg ? msg : "onnxruntime: erro");
}

/* Returns 1 (and throws) when status is an error; releases the status. */
static int failed(JNIEnv *e, OrtStatus *st) {
    if (!st) return 0;
    throw_io(e, api->GetErrorMessage(st));
    api->ReleaseStatus(st);
    return 1;
}

static int ensure_env(JNIEnv *e) {
    pthread_mutex_lock(&env_lock);
    if (!api) {
        const OrtApiBase *base = OrtGetApiBase();
        api = base ? base->GetApi(ORT_API_VERSION) : NULL;
    }
    if (!api) {
        pthread_mutex_unlock(&env_lock);
        throw_io(e, "libonnxruntime.so incompatível com a API C v" "28");
        return 0;
    }
    if (!env) {
        OrtStatus *st = api->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "elxort", &env);
        if (st) { pthread_mutex_unlock(&env_lock); failed(e, st); return 0; }
    }
    pthread_mutex_unlock(&env_lock);
    return 1;
}

static void free_names(char **names, size_t n) {
    if (!names) return;
    for (size_t i = 0; i < n; i++) free(names[i]);
    free(names);
}

static void release_handle(Handle *h) {
    if (!h) return;
    if (h->session) api->ReleaseSession(h->session);
    free_names(h->in_names, h->n_in);
    free_names(h->out_names, h->n_out);
    free(h);
}

static char **copy_names(JNIEnv *e, OrtSession *s, size_t n, int input) {
    OrtAllocator *alloc;
    if (failed(e, api->GetAllocatorWithDefaultOptions(&alloc))) return NULL;
    char **names = calloc(n ? n : 1, sizeof(char *));
    if (!names) { throw_io(e, "sem memória"); return NULL; }
    for (size_t i = 0; i < n; i++) {
        char *name = NULL;
        OrtStatus *st = input ? api->SessionGetInputName(s, i, alloc, &name) : api->SessionGetOutputName(s, i, alloc, &name);
        if (failed(e, st)) { free_names(names, i); return NULL; }
        names[i] = strdup(name);
        OrtStatus *fs = api->AllocatorFree(alloc, name);
        if (fs) api->ReleaseStatus(fs);
        if (!names[i]) { free_names(names, i); throw_io(e, "sem memória"); return NULL; }
    }
    return names;
}

JNIEXPORT jstring JNICALL Java_tech_elonext_ai_onnx_OnnxSession_nVersion(JNIEnv *e, jclass c) {
    (void) c;
    const OrtApiBase *base = OrtGetApiBase();
    return (*e)->NewStringUTF(e, base ? base->GetVersionString() : "?");
}

/* NNAPI execution provider (Android's route to the NPU/DSP/GPU drivers). Looked up at run time so the same bridge
 * works with an ONNX Runtime built without it (the host one): missing means CPU. */
typedef OrtStatus *(*NnapiAppend)(OrtSessionOptions *, uint32_t);
static NnapiAppend nnapi_append(void) {
    void *lib = dlopen("libonnxruntime.so", RTLD_NOW | RTLD_NOLOAD);
    void *f = lib ? dlsym(lib, "OrtSessionOptionsAppendExecutionProvider_Nnapi") : NULL;
    if (!f) f = dlsym(RTLD_DEFAULT, "OrtSessionOptionsAppendExecutionProvider_Nnapi");
    return (NnapiAppend) f;
}

static jlong create(JNIEnv *e, jstring jpath, jint intra, jint inter, jboolean arena, int npu);

JNIEXPORT jlong JNICALL Java_tech_elonext_ai_onnx_OnnxSession_nCreate(JNIEnv *e, jclass c, jstring jpath,
                                                                     jint intra, jint inter, jboolean arena) {
    (void) c;
    return create(e, jpath, intra, inter, arena, 0);
}

/* Same session with NNAPI first (flags: NNAPI_FLAG_CPU_DISABLED, so the nodes NNAPI takes run on an accelerator and the
 * rest stays on ONNX Runtime's CPU kernels). Returns 0 without an exception when NNAPI is missing or refuses the model:
 * the caller opens the CPU session. */
JNIEXPORT jlong JNICALL Java_tech_elonext_ai_onnx_OnnxSession_nCreateNpu(JNIEnv *e, jclass c, jstring jpath,
                                                                        jint intra, jint inter, jboolean arena) {
    (void) c;
    if (!nnapi_append()) return 0;
    jlong h = create(e, jpath, intra, inter, arena, 1);
    if ((*e)->ExceptionCheck(e)) { (*e)->ExceptionClear(e); return 0; }
    return h;
}

static jlong create(JNIEnv *e, jstring jpath, jint intra, jint inter, jboolean arena, int npu) {
    if (!ensure_env(e)) return 0;
    OrtSessionOptions *so = NULL;
    if (failed(e, api->CreateSessionOptions(&so))) return 0;
    OrtStatus *st = api->SetIntraOpNumThreads(so, intra > 0 ? intra : 1);
    if (!st) st = api->SetInterOpNumThreads(so, inter > 0 ? inter : 1);
    if (!st) st = api->SetSessionGraphOptimizationLevel(so, ORT_ENABLE_ALL);
    if (!st) st = api->SetSessionExecutionMode(so, ORT_SEQUENTIAL);
    /* Shapes change per image: memory patterns do not help and keep buffers alive. */
    if (!st) st = api->DisableMemPattern(so);
    if (!st && !arena) st = api->DisableCpuMemArena(so);
    if (!st && npu) st = nnapi_append()(so, 0x004 /* NNAPI_FLAG_CPU_DISABLED */);
    if (failed(e, st)) { api->ReleaseSessionOptions(so); return 0; }

    const char *path = (*e)->GetStringUTFChars(e, jpath, NULL);
    if (!path) { api->ReleaseSessionOptions(so); return 0; }
    Handle *h = calloc(1, sizeof(Handle));
    if (!h) { (*e)->ReleaseStringUTFChars(e, jpath, path); api->ReleaseSessionOptions(so); throw_io(e, "sem memória"); return 0; }
    st = api->CreateSession(env, path, so, &h->session);
    (*e)->ReleaseStringUTFChars(e, jpath, path);
    api->ReleaseSessionOptions(so);
    if (failed(e, st)) { free(h); return 0; }
    if (failed(e, api->SessionGetInputCount(h->session, &h->n_in))
        || failed(e, api->SessionGetOutputCount(h->session, &h->n_out))) { release_handle(h); return 0; }
    h->in_names = copy_names(e, h->session, h->n_in, 1);
    if (!h->in_names) { release_handle(h); return 0; }
    h->out_names = copy_names(e, h->session, h->n_out, 0);
    if (!h->out_names) { release_handle(h); return 0; }
    return (jlong) (intptr_t) h;
}

static jobjectArray names_array(JNIEnv *e, char **names, size_t n) {
    jclass sc = (*e)->FindClass(e, "java/lang/String");
    jobjectArray a = (*e)->NewObjectArray(e, (jsize) n, sc, NULL);
    for (size_t i = 0; a && i < n; i++) {
        jstring s = (*e)->NewStringUTF(e, names[i]);
        (*e)->SetObjectArrayElement(e, a, (jsize) i, s);
        (*e)->DeleteLocalRef(e, s);
    }
    return a;
}

JNIEXPORT jobjectArray JNICALL Java_tech_elonext_ai_onnx_OnnxSession_nInputNames(JNIEnv *e, jclass c, jlong jh) {
    (void) c;
    Handle *h = (Handle *) (intptr_t) jh;
    return names_array(e, h->in_names, h->n_in);
}

JNIEXPORT jobjectArray JNICALL Java_tech_elonext_ai_onnx_OnnxSession_nOutputNames(JNIEnv *e, jclass c, jlong jh) {
    (void) c;
    Handle *h = (Handle *) (intptr_t) jh;
    return names_array(e, h->out_names, h->n_out);
}

/* Element type of input i followed by its dimensions (-1 = dynamic). */
JNIEXPORT jlongArray JNICALL Java_tech_elonext_ai_onnx_OnnxSession_nInputInfo(JNIEnv *e, jclass c, jlong jh, jint i) {
    (void) c;
    Handle *h = (Handle *) (intptr_t) jh;
    if (i < 0 || (size_t) i >= h->n_in) { throw_io(e, "entrada inexistente"); return NULL; }
    OrtTypeInfo *ti = NULL;
    if (failed(e, api->SessionGetInputTypeInfo(h->session, (size_t) i, &ti))) return NULL;
    const OrtTensorTypeAndShapeInfo *tsi = NULL;
    ONNXTensorElementDataType type = ONNX_TENSOR_ELEMENT_DATA_TYPE_UNDEFINED;
    size_t nd = 0;
    OrtStatus *st = api->CastTypeInfoToTensorInfo(ti, &tsi);
    if (!st && !tsi) { api->ReleaseTypeInfo(ti); throw_io(e, "entrada não é tensor"); return NULL; }
    if (!st) st = api->GetTensorElementType(tsi, &type);
    if (!st) st = api->GetDimensionsCount(tsi, &nd);
    int64_t dims[16];
    if (!st && nd > 16) { api->ReleaseTypeInfo(ti); throw_io(e, "tensor com dimensões demais"); return NULL; }
    if (!st) st = api->GetDimensions(tsi, dims, nd);
    if (failed(e, st)) { api->ReleaseTypeInfo(ti); return NULL; }
    api->ReleaseTypeInfo(ti);
    jlong out[17];
    out[0] = (jlong) type;
    for (size_t k = 0; k < nd; k++) out[k + 1] = (jlong) dims[k];
    jlongArray a = (*e)->NewLongArray(e, (jsize) (nd + 1));
    if (a) (*e)->SetLongArrayRegion(e, a, 0, (jsize) (nd + 1), out);
    return a;
}

static int index_of(char **names, size_t n, const char *name) {
    for (size_t i = 0; i < n; i++) if (strcmp(names[i], name) == 0) return (int) i;
    return -1;
}

/*
 * Runs the model. datas[i] is float[], long[], int[] or byte[] (uint8); shapes[i] its dimensions.
 * Returns Object[2*k]: for each requested output, its data (float[], long[] or int[]) and its shape (long[]).
 */
JNIEXPORT jobjectArray JNICALL Java_tech_elonext_ai_onnx_OnnxSession_nRun(JNIEnv *e, jclass c, jlong jh,
                                                                         jobjectArray jnames, jobjectArray jdatas,
                                                                         jobjectArray jshapes, jobjectArray jouts) {
    (void) c;
    Handle *h = (Handle *) (intptr_t) jh;
    jsize n = (*e)->GetArrayLength(e, jnames);
    jsize k = (*e)->GetArrayLength(e, jouts);
    if (n <= 0 || n > 32 || k <= 0 || k > 32) { throw_io(e, "número de tensores inválido"); return NULL; }
    jclass fc = (*e)->FindClass(e, "[F"), lc = (*e)->FindClass(e, "[J"), ic = (*e)->FindClass(e, "[I"), bc = (*e)->FindClass(e, "[B");
    OrtMemoryInfo *mem = NULL;
    if (failed(e, api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &mem))) return NULL;

    const char *in_names[32], *out_names[32];
    OrtValue *in_vals[32], *out_vals[32];
    void *buffers[32];
    memset(in_vals, 0, sizeof in_vals); memset(out_vals, 0, sizeof out_vals); memset(buffers, 0, sizeof buffers);
    jobjectArray result = NULL;
    int ok = 1;

    for (jsize i = 0; ok && i < n; i++) {
        jstring js = (jstring) (*e)->GetObjectArrayElement(e, jnames, i);
        const char *s = (*e)->GetStringUTFChars(e, js, NULL);
        int idx = s ? index_of(h->in_names, h->n_in, s) : -1;
        if (s) (*e)->ReleaseStringUTFChars(e, js, s);
        (*e)->DeleteLocalRef(e, js);
        if (idx < 0) { throw_io(e, "entrada desconhecida para o modelo"); ok = 0; break; }
        in_names[i] = h->in_names[idx];

        jlongArray jshape = (jlongArray) (*e)->GetObjectArrayElement(e, jshapes, i);
        jsize nd = (*e)->GetArrayLength(e, jshape);
        if (nd <= 0 || nd > 16) { (*e)->DeleteLocalRef(e, jshape); throw_io(e, "forma inválida"); ok = 0; break; }
        jlong dims[16];
        (*e)->GetLongArrayRegion(e, jshape, 0, nd, dims);
        (*e)->DeleteLocalRef(e, jshape);
        int64_t shape[16];
        size_t count = 1;
        for (jsize d = 0; d < nd; d++) {
            if (dims[d] <= 0) { throw_io(e, "dimensão inválida"); ok = 0; break; }
            shape[d] = (int64_t) dims[d];
            count *= (size_t) dims[d];
        }
        if (!ok) break;

        jobject data = (*e)->GetObjectArrayElement(e, jdatas, i);
        jsize len = data ? (*e)->GetArrayLength(e, (jarray) data) : 0;
        if ((size_t) len != count) { (*e)->DeleteLocalRef(e, data); throw_io(e, "tamanho do tensor não confere com a forma"); ok = 0; break; }
        ONNXTensorElementDataType type;
        size_t elem;
        if ((*e)->IsInstanceOf(e, data, fc)) { type = ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT; elem = 4; }
        else if ((*e)->IsInstanceOf(e, data, lc)) { type = ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64; elem = 8; }
        else if ((*e)->IsInstanceOf(e, data, ic)) { type = ONNX_TENSOR_ELEMENT_DATA_TYPE_INT32; elem = 4; }
        else if ((*e)->IsInstanceOf(e, data, bc)) { type = ONNX_TENSOR_ELEMENT_DATA_TYPE_UINT8; elem = 1; }
        else { (*e)->DeleteLocalRef(e, data); throw_io(e, "tipo de tensor não suportado"); ok = 0; break; }
        buffers[i] = malloc(count * elem);
        if (!buffers[i]) { (*e)->DeleteLocalRef(e, data); throw_io(e, "sem memória para o tensor"); ok = 0; break; }
        if (type == ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT) (*e)->GetFloatArrayRegion(e, (jfloatArray) data, 0, len, (jfloat *) buffers[i]);
        else if (type == ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64) (*e)->GetLongArrayRegion(e, (jlongArray) data, 0, len, (jlong *) buffers[i]);
        else if (type == ONNX_TENSOR_ELEMENT_DATA_TYPE_INT32) (*e)->GetIntArrayRegion(e, (jintArray) data, 0, len, (jint *) buffers[i]);
        else (*e)->GetByteArrayRegion(e, (jbyteArray) data, 0, len, (jbyte *) buffers[i]);
        (*e)->DeleteLocalRef(e, data);
        if (failed(e, api->CreateTensorWithDataAsOrtValue(mem, buffers[i], count * elem, shape, (size_t) nd, type, &in_vals[i]))) { ok = 0; break; }
    }

    for (jsize j = 0; ok && j < k; j++) {
        jstring js = (jstring) (*e)->GetObjectArrayElement(e, jouts, j);
        const char *s = (*e)->GetStringUTFChars(e, js, NULL);
        int idx = s ? index_of(h->out_names, h->n_out, s) : -1;
        if (s) (*e)->ReleaseStringUTFChars(e, js, s);
        (*e)->DeleteLocalRef(e, js);
        if (idx < 0) { throw_io(e, "saída desconhecida para o modelo"); ok = 0; break; }
        out_names[j] = h->out_names[idx];
    }

    if (ok && failed(e, api->Run(h->session, NULL, in_names, (const OrtValue *const *) in_vals, (size_t) n, out_names, (size_t) k, out_vals))) ok = 0;

    if (ok) {
        jclass oc = (*e)->FindClass(e, "java/lang/Object");
        result = (*e)->NewObjectArray(e, 2 * k, oc, NULL);
        for (jsize j = 0; result && j < k; j++) {
            OrtTensorTypeAndShapeInfo *info = NULL;
            ONNXTensorElementDataType type = ONNX_TENSOR_ELEMENT_DATA_TYPE_UNDEFINED;
            size_t nd = 0, count = 0;
            int64_t dims[16];
            void *ptr = NULL;
            OrtStatus *st = api->GetTensorTypeAndShape(out_vals[j], &info);
            if (!st) st = api->GetTensorElementType(info, &type);
            if (!st) st = api->GetDimensionsCount(info, &nd);
            if (!st && nd > 16) { api->ReleaseTensorTypeAndShapeInfo(info); throw_io(e, "saída com dimensões demais"); result = NULL; break; }
            if (!st) st = api->GetDimensions(info, dims, nd);
            if (!st) st = api->GetTensorShapeElementCount(info, &count);
            if (info) api->ReleaseTensorTypeAndShapeInfo(info);
            if (!st) st = api->GetTensorMutableData(out_vals[j], &ptr);
            if (failed(e, st)) { result = NULL; break; }
            jobject arr;
            if (type == ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT) {
                arr = (*e)->NewFloatArray(e, (jsize) count);
                if (arr) (*e)->SetFloatArrayRegion(e, (jfloatArray) arr, 0, (jsize) count, (const jfloat *) ptr);
            } else if (type == ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64) {
                arr = (*e)->NewLongArray(e, (jsize) count);
                if (arr) (*e)->SetLongArrayRegion(e, (jlongArray) arr, 0, (jsize) count, (const jlong *) ptr);
            } else if (type == ONNX_TENSOR_ELEMENT_DATA_TYPE_INT32) {
                arr = (*e)->NewIntArray(e, (jsize) count);
                if (arr) (*e)->SetIntArrayRegion(e, (jintArray) arr, 0, (jsize) count, (const jint *) ptr);
            } else { throw_io(e, "tipo de saída não suportado"); result = NULL; break; }
            if (!arr) { result = NULL; break; }
            jlong jd[16];
            for (size_t d = 0; d < nd; d++) jd[d] = (jlong) dims[d];
            jlongArray shp = (*e)->NewLongArray(e, (jsize) nd);
            if (!shp) { result = NULL; break; }
            (*e)->SetLongArrayRegion(e, shp, 0, (jsize) nd, jd);
            (*e)->SetObjectArrayElement(e, result, 2 * j, arr);
            (*e)->SetObjectArrayElement(e, result, 2 * j + 1, shp);
            (*e)->DeleteLocalRef(e, arr);
            (*e)->DeleteLocalRef(e, shp);
        }
    }

    for (jsize j = 0; j < k && j < 32; j++) if (out_vals[j]) api->ReleaseValue(out_vals[j]);
    for (jsize i = 0; i < n && i < 32; i++) { if (in_vals[i]) api->ReleaseValue(in_vals[i]); free(buffers[i]); }
    api->ReleaseMemoryInfo(mem);
    return result;
}

JNIEXPORT void JNICALL Java_tech_elonext_ai_onnx_OnnxSession_nRelease(JNIEnv *e, jclass c, jlong jh) {
    (void) e; (void) c;
    release_handle((Handle *) (intptr_t) jh);
}
