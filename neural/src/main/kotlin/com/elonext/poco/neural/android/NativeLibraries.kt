package com.elonext.poco.neural.android

import dalvik.system.BaseDexClassLoader

/** Localiza bibliotecas do aplicativo sem carregá-las. */
internal fun interface NativeLibraries {
    /** Caminho informado pelo sistema, ou null quando a biblioteca não está no pacote para esta ABI. */
    fun path(name: String): String?

    /** Falso quando a biblioteca só existe dentro do APK: serve para System.loadLibrary, não para busca por diretório. */
    fun extracted(name: String): Boolean = path(name)?.let { "!/" !in it } == true

    companion object {
        val App: NativeLibraries = NativeLibraries { name ->
            (NativeLibraries::class.java.classLoader as? BaseDexClassLoader)?.findLibrary(name)
        }
    }
}

internal const val LITERT_VERSION = "2.5.0"
internal const val LITERT_RUNTIME = "LiteRt"
internal const val LITERT_JNI = "litert_jni"
