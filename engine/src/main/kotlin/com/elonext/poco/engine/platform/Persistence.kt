package com.elonext.poco.engine.platform

import android.util.AtomicFile
import com.elonext.poco.core.contracts.CrashSentinel
import com.elonext.poco.core.contracts.ProfileStore
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Perfil em diretório privado fora do backup: ele descreve este aparelho e não deve migrar para outro. */
internal class FileProfileStore(directory: File) : ProfileStore {
    private val file = AtomicFile(File(directory, "poco-profile.json"))

    override fun load(): String? = try {
        file.openRead().use { input -> input.readBytes().decodeToString() }
    } catch (_: FileNotFoundException) {
        null
    }

    override fun save(json: String) {
        val out = file.startWrite()
        try {
            out.write(json.encodeToByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    override fun clear(): Unit = file.delete()
}

/**
 * Cria um marcador antes da operação e o apaga depois. Se o processo cair no meio, o marcador sobrevive
 * e a próxima execução evita a operação neste mesmo build do sistema.
 */
internal class FileCrashSentinel(private val directory: File, buildId: String) : CrashSentinel {
    private val suffix = buildId.hashCode().toUInt().toString(16)

    private fun marker(key: String) = File(directory, "poco-probe-$key-$suffix")

    override fun crashedBefore(key: String): Boolean = marker(key).exists()

    override fun <T> guard(key: String, block: () -> T): T {
        val file = marker(key)
        // Sem conseguir gravar o marcador não há proteção: a operação arriscada não roda.
        file.outputStream().use { it.fd.sync() }
        try {
            return block()
        } finally {
            file.delete()
        }
    }
}
