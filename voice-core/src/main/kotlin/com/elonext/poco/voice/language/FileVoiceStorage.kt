package com.elonext.poco.voice.language

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Um arquivo por chave em uma pasta privada. A troca é atômica: uma queda no meio mantém o arquivo anterior. */
public class FileVoiceStorage(private val directory: File) : VoiceStorage {
    override fun read(key: String): ByteArray? = synchronized(this) { file(key).takeIf { it.isFile }?.readBytes() }

    override fun write(key: String, bytes: ByteArray): Unit = synchronized(this) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Pasta de voz indisponível")
        val temp = File(directory, "$key.novo")
        try {
            temp.outputStream().use { it.write(bytes); it.fd.sync() }
            Files.move(temp.toPath(), file(key).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }

    override fun delete(key: String): Unit = synchronized(this) { Files.deleteIfExists(file(key).toPath()) }

    private fun file(key: String): File {
        require(key.isNotEmpty() && key.all { it in 'a'..'z' || it == '-' }) { "Chave inválida" }
        return File(directory, "$key.json")
    }
}
