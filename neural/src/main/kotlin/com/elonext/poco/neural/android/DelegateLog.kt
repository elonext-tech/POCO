package com.elonext.poco.neural.android

import android.os.Process
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal

/**
 * Segunda fonte da prova da delegação ao XNNPACK, para quando o plano de execução não decide. O LiteRT escreve no log quantos nós
 * entregou a cada delegado. Lê-se somente o log deste processo (não exige permissão), desta thread e no
 * intervalo de [observe]: só o que rodou ali pode ter escrito a linha. Sem ela não há prova.
 */
internal fun interface DelegateObserver {
    /** Executa [block] e devolve a delegação que a thread atual registrou durante ele; null quando nada foi lido. */
    fun observe(block: () -> Unit): XnnpackDelegation?

    /** Executa [block] e devolve a busca da delegação, que pode ser interrompida e retomada depois. */
    fun start(block: () -> Unit): DelegationSearch = observe(block).let { found -> DelegationSearch { found } }
}

/** Devolve a delegação encontrada, ou null quando não a achou ou quando [stop] respondeu verdadeiro. */
internal fun interface DelegationSearch { fun find(stop: () -> Boolean): XnnpackDelegation? }

internal object DelegateLog : DelegateObserver {
    private const val TAG = "PocoNeural"
    private const val ATTEMPTS = 3

    override fun observe(block: () -> Unit): XnnpackDelegation? = start(block).find { false }

    override fun start(block: () -> Unit): DelegationSearch {
        // Até o Android 11 o logd junta linhas idênticas e seguidas da mesma thread: reabrir um modelo apagaria a prova.
        // Uma linha sempre diferente antes e depois impede isso. Ela não é a prova, e sua perda não muda o resultado.
        val id = System.nanoTime()
        Log.i(TAG, "open $id")
        val start = System.currentTimeMillis()
        block()
        val end = System.currentTimeMillis()
        Log.i(TAG, "opened $id")
        val thread = Process.myTid()
        return DelegationSearch { stop -> search(thread, start..end, stop) }
    }

    private fun search(thread: Int, interval: LongRange, stop: () -> Boolean): XnnpackDelegation? {
        // A escrita é assíncrona e o Android ainda pode descartar linhas sob carga; nesse caso não há prova.
        repeat(ATTEMPTS) { attempt ->
            if (attempt > 0) Thread.sleep(50)
            if (stop()) return null
            XnnpackDelegation.parse(messages(read(command(interval.first.takeIf { attempt < ATTEMPTS - 1 }), stop), Process.myPid(), thread, interval))?.let { return it }
        }
        return null
    }

    /** Só o que veio desde [sinceMs]: percorrer o buffer inteiro sob carga gasta o prazo. Null lê tudo, caso o aparelho recuse `-T`. */
    internal fun command(sinceMs: Long?): List<String> = listOf("logcat", "-d", "-v", "threadtime", "-v", "epoch") +
        (if (sinceMs == null) emptyList() else listOf("-T", "${sinceMs / 1000}.${(sinceMs % 1000).toString().padStart(3, '0')}")) +
        listOf("-s", "tflite:*")

    /** Um `logcat` lento é abandonado assim que [stop] pedir, mas o que ele já escreveu é aproveitado. */
    internal fun read(command: List<String>, stop: () -> Boolean): List<String> = try {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        try { process.output(stop).decodeToString().lines() } finally { process.destroy() }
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

    private fun java.lang.Process.output(stop: () -> Boolean): ByteArray {
        val text = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        while (true) {
            // Lido antes do conteúdo: depois do fim do processo nada mais chega, e o que restou é lido sem espera.
            val ended = !isAlive
            while (inputStream.available() > 0) text.write(buffer, 0, inputStream.read(buffer).coerceAtLeast(0))
            if (ended || stop()) return text.toByteArray()
            Thread.sleep(5)
        }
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
