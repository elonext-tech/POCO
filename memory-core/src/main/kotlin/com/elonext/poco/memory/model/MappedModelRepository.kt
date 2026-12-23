package com.elonext.poco.memory.model

import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.store.ModelRepository
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest

/** Outra origem de mapas, por exemplo os assets não comprimidos do APK. null = este arquivo não pode ser mapeado. */
public fun interface MappedSource {
    public fun map(name: String): ByteBuffer?
}

/**
 * Serve os modelos direto do arquivo, sem copiar: as páginas são lidas sob demanda e o sistema pode descartá-las sem swap.
 * Catálogo e referências continuam no [fallback], que também assume quando não dá para mapear; o motivo fica em [notes].
 * Conteúdo que não confere nunca vai para o [fallback]: é recusado com MODEL_UNTRUSTED.
 *
 * O SHA-256 vale para o instante da conferência. Por isso [directory] tem de ser privado do aplicativo e os modelos, trocados
 * por renomeação, nunca reescritos no lugar: truncar um arquivo mapeado encerra o processo com SIGBUS.
 */
public class MappedModelRepository(
    private val directory: File?,
    private val fallback: ModelRepository,
    private val source: MappedSource? = null,
) : ModelRepository {
    private val recorded = ArrayDeque<String>()

    /** Motivos mais recentes de não ter mapeado, do mais antigo ao mais novo. */
    public val notes: List<String> get() = synchronized(recorded) { recorded.toList() }

    override fun manifests(): List<ModelManifest> = fallback.manifests()
    override fun references(manifest: ModelManifest): ByteBuffer = fallback.references(manifest)

    override fun model(manifest: ModelManifest): ByteBuffer {
        if (!FILE.matches(manifest.file) || ".." in manifest.file) throw untrusted("${manifest.id.take(64)}: nome de arquivo inválido")
        val mapped = fromDirectory(manifest) ?: fromSource(manifest) ?: return fallback.model(manifest)
        return verify(manifest, mapped)
    }

    private fun fromDirectory(manifest: ModelManifest): ByteBuffer? {
        if (directory == null) return null
        return try {
            val root = directory.canonicalFile
            val file = File(root, manifest.file).canonicalFile
            if (!file.path.startsWith(root.path + File.separator)) throw untrusted("${manifest.id}: arquivo fora do diretório de modelos")
            if (!file.isFile) return note(manifest, "não está no diretório de modelos")
            FileInputStream(file).channel.use { channel ->
                val size = channel.size()
                if (size != manifest.sizeBytes) throw untrusted("${manifest.id}: $size bytes, declarados ${manifest.sizeBytes}")
                if (size > Int.MAX_VALUE) return note(manifest, "maior que um mapa único")
                // O mapa continua válido depois de fechar o canal.
                channel.map(FileChannel.MapMode.READ_ONLY, 0, size)
            }
        } catch (e: IOException) {
            note(manifest, "mapeamento recusado: ${e.javaClass.simpleName}")
        } catch (e: SecurityException) {
            note(manifest, "mapeamento recusado: ${e.javaClass.simpleName}")
        } catch (e: UnsupportedOperationException) {
            note(manifest, "mapeamento recusado: ${e.javaClass.simpleName}")
        } catch (e: OutOfMemoryError) {
            note(manifest, "sem espaço de endereços para o mapa")
        }
    }

    private fun fromSource(manifest: ModelManifest): ByteBuffer? {
        if (source == null) return null
        val mapped = try {
            source.map(manifest.file)
        } catch (e: IOException) {
            return note(manifest, "origem recusou: ${e.javaClass.simpleName}")
        } catch (e: RuntimeException) {
            return note(manifest, "origem recusou: ${e.javaClass.simpleName}")
        } catch (e: OutOfMemoryError) {
            return note(manifest, "sem espaço de endereços para o mapa")
        } ?: return note(manifest, "origem não mapeia este arquivo")
        // Qualquer outro buffer é cópia do arquivo; o carregamento do pilar 02 é melhor do que isso.
        return if (mapped is MappedByteBuffer && mapped.isDirect) mapped else note(manifest, "origem devolveu uma cópia, não um mapa")
    }

    private fun verify(manifest: ModelManifest, mapped: ByteBuffer): ByteBuffer {
        val bytes = mapped.slice().asReadOnlyBuffer()
        if (bytes.remaining().toLong() != manifest.sizeBytes) throw untrusted("${manifest.id}: ${bytes.remaining()} bytes, declarados ${manifest.sizeBytes}")
        val digest = MessageDigest.getInstance("SHA-256").apply { update(bytes.duplicate()) }.digest()
        if (digest.joinToString("") { "%02x".format(it) } != manifest.sha256) throw untrusted("${manifest.id}: SHA-256 não confere")
        return bytes.order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun note(manifest: ModelManifest, why: String): ByteBuffer? {
        synchronized(recorded) {
            if (recorded.size == MAX_NOTES) recorded.removeFirst()
            recorded.addLast("${manifest.id}: $why")
        }
        return null
    }

    private fun untrusted(why: String) = NeuralException(NeuralErrorCode.MODEL_UNTRUSTED, why)

    private companion object {
        const val MAX_NOTES = 32
        val FILE = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,95}")
    }
}
