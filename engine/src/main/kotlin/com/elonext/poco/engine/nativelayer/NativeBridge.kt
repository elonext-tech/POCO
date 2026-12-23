package com.elonext.poco.engine.nativelayer

/** Ponte JNI. Toda chamada passa por [requireLoaded]; sem a biblioteca, lança UnsatisfiedLinkError tipado. */
internal object NativeBridge {
    private val failure: Throwable? by lazy {
        try {
            System.loadLibrary("poco_engine")
            null
        } catch (e: LinkageError) {
            e
        } catch (e: SecurityException) {
            e
        }
    }

    val available: Boolean get() = failure == null

    fun requireLoaded(): NativeBridge {
        failure?.let { throw UnsatisfiedLinkError(it.message ?: "libpoco_engine indisponível") }
        return this
    }

    @JvmStatic external fun nCpu(): LongArray?
    @JvmStatic external fun nVerifyKernels(): LongArray?
    @JvmStatic external fun nDotI8(a: ByteArray, b: ByteArray): Int
    @JvmStatic external fun nProperty(name: String): String?
    @JvmStatic external fun nVulkan(run: Boolean): String?
    @JvmStatic external fun nNeuralDevices(): Array<String>?
    @JvmStatic external fun nNeuralVerify(device: String): String?
    @JvmStatic external fun nLoadable(soname: String): Boolean
}
