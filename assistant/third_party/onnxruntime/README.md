# ONNX Runtime C API headers (v1.28.2)

`include/` holds the three public C API headers of ONNX Runtime **v1.28.2**, unchanged from
`microsoft/onnxruntime` (`include/onnxruntime/core/session/`, tag `v1.28.2`, MIT license: `LICENSE`).

They are only used to compile `native-runtime/ort/elxort_jni.c`, the thin JNI bridge
(`libelxort.so`) that runs ONNX models (OCR, image classification, rerankers) on the **same**
`libonnxruntime.so` 1.28.2 that the app already packages for sherpa-onnx (ADR-014, ADR-021).
No second ONNX Runtime is shipped.
