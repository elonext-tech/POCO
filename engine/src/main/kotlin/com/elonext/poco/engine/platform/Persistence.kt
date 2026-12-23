package com.elonext.poco.engine.platform

import android.os.Process
import android.util.AtomicFile
import com.elonext.poco.core.catalog.CatalogUpdateStore
import com.elonext.poco.core.catalog.SignedCatalogUpdate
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
        file.replace(json.encodeToByteArray())
    }

    override fun clear(): Unit = file.delete()
}

private fun AtomicFile.replace(bytes: ByteArray) {
    val out = startWrite()
    try {
        out.write(bytes)
        finishWrite(out)
    } catch (e: IOException) {
        failWrite(out)
        throw e
    }
}

/** Atualização do catálogo em diretório privado: tamanho da assinatura, assinatura e conteúdo. */
internal class FileCatalogUpdateStore(directory: File) : CatalogUpdateStore {
    private val file = AtomicFile(File(directory, "poco-catalog-update.bin"))

    override fun load(): SignedCatalogUpdate? {
        val bytes = try {
            file.openRead().use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            return null
        }
        val size = if (bytes.isEmpty()) 0 else bytes[0].toInt() and 0xff
        if (size == 0 || bytes.size <= size + 1) {
            clear()
            throw IOException("atualização guardada incompleta")
        }
        return SignedCatalogUpdate(bytes.copyOfRange(size + 1, bytes.size), bytes.copyOfRange(1, size + 1))
    }

    override fun save(update: SignedCatalogUpdate) {
        require(update.signature.size in 1..255) { "assinatura de ${update.signature.size} bytes" }
        file.replace(byteArrayOf(update.signature.size.toByte()) + update.signature + update.payload)
    }

    override fun clear(): Unit = file.delete()
}

/**
 * Cria um marcador antes da operação e o apaga depois. Se o processo cair no meio, o marcador sobrevive
 * e a próxima execução evita a operação neste mesmo build do sistema.
 */
internal class FileCrashSentinel(
    private val directory: File,
    buildId: String,
    /** Recebe o PID que criou o marcador e quando; true se o sistema informar que ele terminou por motivo alheio à operação. */
    private val harmlessExit: (Int, Long) -> Boolean = { _, _ -> false },
) : CrashSentinel {
    private val suffix = buildId.hashCode().toUInt().toString(16)

    private fun marker(key: String) = File(directory, "poco-probe-$key-$suffix")

    override fun crashedBefore(key: String): Boolean = marker(key).let { file ->
        if (!file.exists()) return false
        // Fechar o app ou o sistema liberar memória no meio do teste não é culpa do driver.
        val pid = try { file.readText().toIntOrNull() } catch (_: IOException) { null }
        if (pid != null && harmlessExit(pid, file.lastModified())) file.delete()
        file.exists()
    }

    override fun <T> guard(key: String, block: () -> T): T {
        val file = marker(key)
        // Sem conseguir gravar o marcador não há proteção: a operação arriscada não roda.
        try {
            file.outputStream().use {
                it.write(Process.myPid().toString().toByteArray())
                it.fd.sync()
            }
        } catch (e: IOException) {
            file.delete() // marcador incompleto pareceria uma queda na próxima abertura
            throw e
        }
        try {
            return block()
        } finally {
            file.delete()
        }
    }
}
