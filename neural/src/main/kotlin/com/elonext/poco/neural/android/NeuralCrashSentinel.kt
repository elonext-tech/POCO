package com.elonext.poco.neural.android

import android.content.Context
import android.os.Build
import android.os.Process
import com.elonext.poco.core.contracts.CrashSentinel
import java.io.File
import java.io.IOException

/**
 * Marca em disco o acesso a um driver. Se o processo cair no meio, o marcador sobrevive e o acelerador fica
 * desativado até o sistema ou o runtime mudar. Qualquer encerramento durante o acesso conta como queda:
 * é a leitura conservadora, porque a CPU sempre atende.
 */
internal class NeuralCrashSentinel(private val directory: File, revision: String) : CrashSentinel {
    constructor(context: Context) : this(context.applicationContext.noBackupFilesDir, "${Build.VERSION.INCREMENTAL}/$LITERT_VERSION")

    private val suffix = revision.hashCode().toUInt().toString(16)
    private val file: (String) -> File = { File(directory, "poco-neural-$it-$suffix") }

    /** O marcador da operação em curso neste processo não é uma queda. */
    override fun crashedBefore(key: String): Boolean = file(key).let { it.path !in active && it.exists() }

    /** Um acesso por vez: o fim de um não pode apagar o marcador de outro. */
    override fun <T> guard(key: String, block: () -> T): T = synchronized(LOCK) {
        val marker = file(key)
        active += marker.path
        try {
            // Sem conseguir gravar o marcador não há proteção: o driver não é acionado.
            marker.outputStream().use {
                it.write(Process.myPid().toString().toByteArray())
                it.fd.sync()
            }
            block()
        } finally {
            if (marker.exists() && !marker.delete()) throw IOException("marcador ${marker.name} não removido")
            active -= marker.path
        }
    }

    private companion object {
        val LOCK = Any()
        val active: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    }
}
