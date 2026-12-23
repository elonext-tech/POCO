package com.elonext.poco.neural.android

import android.os.Process
import android.util.Log
import java.io.IOException
import java.math.BigDecimal

/**
 * Prova da delegação ao XNNPACK. O LiteRT não oferece API pública para isso, mas escreve no log quantos nós
 * entregou a cada delegado. Lê-se somente o log deste processo (não exige permissão), desta thread e no
 * intervalo de [observe]: só o que rodou ali pode ter escrito a linha. Sem ela não há prova.
 */
internal fun interface DelegateObserver {
    /** Executa [block] e devolve a delegação que a thread atual registrou durante ele; null quando nada foi lido. */
    fun observe(block: () -> Unit): XnnpackDelegation?
}

internal object DelegateLog : DelegateObserver {
    private const val TAG = "PocoNeural"
    private const val ATTEMPTS = 3

    override fun observe(block: () -> Unit): XnnpackDelegation? {
        // Até o Android 11 o logd junta linhas idênticas e seguidas da mesma thread: reabrir um modelo apagaria a prova.
        // Uma linha sempre diferente antes e depois impede isso. Ela não é a prova, e sua perda não muda o resultado.
        val id = System.nanoTime()
        Log.i(TAG, "open $id")
        val start = System.currentTimeMillis()
        block()
        val end = System.currentTimeMillis()
        Log.i(TAG, "opened $id")
        // A escrita é assíncrona e o Android ainda pode descartar linhas sob carga; nesse caso não há prova.
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) Thread.sleep(50)
            XnnpackDelegation.parse(messages(read(), Process.myPid(), Process.myTid(), start..end))?.let { return it }
        }
        return null
    }

    private fun read(): List<String> = try {
        val process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-v", "epoch", "-s", "tflite:*").redirectErrorStream(true).start()
        try { process.inputStream.bufferedReader().use { it.readLines() } } finally { process.destroy() }
    } catch (_: IOException) {
        emptyList()
    } catch (_: SecurityException) {
        emptyList()
    }

    /** Formato: segundos.milissegundos pid tid nível etiqueta: mensagem. */
    internal fun messages(lines: List<String>, pid: Int, tid: Int, interval: LongRange): List<String> = lines.mapNotNull { line ->
        val fields = line.trim().split(SPACES, limit = 5)
        if (fields.size < 5 || fields[1].toIntOrNull() != pid || fields[2].toIntOrNull() != tid) return@mapNotNull null
        val time = fields[0].toBigDecimalOrNull()?.multiply(THOUSAND)?.toLong() ?: return@mapNotNull null
        fields[4].takeIf { time in interval }
    }

    private val THOUSAND = BigDecimal(1000)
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
