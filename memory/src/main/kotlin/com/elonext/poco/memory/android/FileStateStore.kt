package com.elonext.poco.memory.android

import android.content.Context
import android.util.AtomicFile
import com.elonext.poco.memory.recovery.StateStore
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Estado mínimo em pasta privada fora do backup: não faz sentido em outro aparelho. Uma gravação interrompida mantém a anterior. */
public class FileStateStore internal constructor(directory: () -> File) : StateStore {
    /** A pasta só é consultada no primeiro uso, porque o Android pode ter de criá-la. */
    public constructor(context: Context) : this({ context.noBackupFilesDir })

    private val file by lazy { AtomicFile(File(directory(), NAME)) }
    private val lock = Any()

    override fun load(): ByteArray? = synchronized(lock) {
        try {
            file.openRead().use { input ->
                val buffer = ByteArray(MAX_BYTES + 1)
                var size = 0
                while (size < buffer.size) {
                    val read = input.read(buffer, size, buffer.size - size)
                    if (read < 0) break
                    size += read
                }
                if (size > MAX_BYTES) throw IOException("Estado acima de $MAX_BYTES bytes")
                buffer.copyOf(size)
            }
        } catch (_: FileNotFoundException) {
            null
        }
    }

    override fun save(bytes: ByteArray): Unit = synchronized(lock) {
        require(bytes.size <= MAX_BYTES) { "Estado de ${bytes.size} bytes, acima de $MAX_BYTES" }
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    override fun clear(): Unit = synchronized(lock) { file.delete() }

    internal companion object {
        const val NAME = "poco-memory-state.json"
        const val MAX_BYTES = 4096
    }
}
