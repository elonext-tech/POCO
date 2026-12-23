package com.elonext.poco.neural.android

import android.os.Process
import android.util.Log
import java.io.IOException
import java.util.UUID

/**
 * Prova da delegação ao XNNPACK. O LiteRT não oferece API pública para isso, mas escreve no log quantos nós
 * entregou a cada delegado. Lê-se somente o log deste processo (não exige permissão), desta thread e entre
 * dois marcadores próprios. Sem a linha não há prova, e quem chama deve declarar isso.
 */
internal fun interface DelegateObserver {
    /** Executa [block] e devolve o resultado com as linhas que a thread atual registrou durante ele. */
    fun observe(block: () -> Unit): List<String>
}

internal object DelegateLog : DelegateObserver {
    private const val TAG = "PocoNeural"
    private const val ATTEMPTS = 3

    override fun observe(block: () -> Unit): List<String> {
        val id = UUID.randomUUID().toString()
        Log.i(TAG, "begin $id")
        block()
        Log.i(TAG, "end $id")
        repeat(ATTEMPTS) { attempt ->
            between(read(), id, Process.myTid())?.let { return it }
            // A escrita no log é assíncrona; se o sistema a desativou, desiste-se logo.
            if (attempt < ATTEMPTS - 1) Thread.sleep(20)
        }
        return emptyList()
    }

    private fun read(): List<String> = try {
        val process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "--pid=${Process.myPid()}").redirectErrorStream(true).start()
        try { process.inputStream.bufferedReader().use { it.readLines() } } finally { process.destroy() }
    } catch (_: IOException) {
        emptyList()
    } catch (_: SecurityException) {
        emptyList()
    }

    /** null enquanto o marcador final não aparece. Formato: data hora pid tid nível etiqueta: mensagem. */
    internal fun between(lines: List<String>, id: String, tid: Int): List<String>? {
        val begin = lines.indexOfFirst { it.endsWith("begin $id") }
        val end = lines.indexOfFirst { it.endsWith("end $id") }
        if (begin < 0 || end < begin) return null
        return lines.subList(begin + 1, end).mapNotNull { line ->
            val fields = line.trim().split(SPACES, limit = 6)
            fields.getOrNull(5)?.takeIf { fields[3].toIntOrNull() == tid }
        }
    }

    private val SPACES = Regex("\\s+")
}

/** Nós entregues ao XNNPACK em um subgrafo. */
internal data class XnnpackDelegation(val delegated: Int, val total: Int) {
    internal companion object {
        private val LINE = Regex("""Replacing (\d+) out of (\d+) node\(s\) with delegate \(TfLiteXNNPackDelegate\)""")

        fun parse(lines: List<String>): XnnpackDelegation? {
            val found = lines.mapNotNull { LINE.find(it) }.map { XnnpackDelegation(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
            return found.firstOrNull { it.delegated > 0 }
        }
    }
}
