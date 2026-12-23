package com.elonext.poco.neural.store

import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralError
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Onde os modelos estão. Ler o catálogo não lê nenhum modelo. */
public interface ModelRepository {
    public fun manifests(): List<ModelManifest>

    /** Bytes já conferidos contra o manifesto; lança MODEL_NOT_FOUND ou MODEL_UNTRUSTED. */
    public fun model(manifest: ModelManifest): ByteBuffer
    public fun references(manifest: ModelManifest): ByteBuffer
}

@Serializable
public data class ModelCatalog(val schemaVersion: Int, val version: String, val models: List<ModelManifest>) {
    public companion object {
        public const val SCHEMA_VERSION: Int = 1
        public const val MAX_BYTES: Int = 1 shl 20
        private const val MAX_MODELS = 256
        private val json = Json { ignoreUnknownKeys = false }
        private val ID = Regex("[a-z0-9][a-z0-9._-]{0,63}")
        private val FILE = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,95}")
        private val VERSION = Regex("\\d{1,6}(\\.\\d{1,6}){0,3}")
        private val SHA = Regex("[0-9a-f]{64}")

        /** Aceita somente dados: nomes simples de arquivo, formato TFLite, procedência, versão e licença preenchidas. */
        public fun parse(bytes: ByteArray): ModelCatalog {
            if (bytes.size > MAX_BYTES) throw untrusted("catálogo acima de $MAX_BYTES bytes")
            val catalog = try {
                json.decodeFromString(serializer(), bytes.toString(Charsets.UTF_8))
            } catch (e: SerializationException) {
                throw NeuralException(NeuralErrorCode.MODEL_UNTRUSTED, "catálogo malformado", e)
            } catch (e: IllegalArgumentException) {
                throw NeuralException(NeuralErrorCode.MODEL_UNTRUSTED, "catálogo com valores inválidos", e)
            }
            if (catalog.schemaVersion != SCHEMA_VERSION) throw untrusted("schema ${catalog.schemaVersion} do catálogo não suportado")
            if (!VERSION.matches(catalog.version)) throw untrusted("versão do catálogo inválida")
            if (catalog.models.size > MAX_MODELS) throw untrusted("catálogo com mais de $MAX_MODELS modelos")
            if (catalog.models.map { it.id }.toSet().size != catalog.models.size) throw untrusted("ids repetidos no catálogo")
            val names = catalog.models.flatMap { listOf(it.file, it.references) }
            if (names.toSet().size != names.size) throw untrusted("arquivo compartilhado entre modelos")
            catalog.models.forEach { m ->
                val problem = when {
                    !ID.matches(m.id) -> "id inválido"
                    !VERSION.matches(m.version) -> "versão inválida"
                    m.format != "tflite" || !m.file.endsWith(".tflite") -> "formato não permitido; somente TFLite, que não carrega código"
                    !FILE.matches(m.file) || !FILE.matches(m.references) || ".." in m.file || ".." in m.references || m.references.startsWith("catalog.") -> "nome de arquivo inválido"
                    !SHA.matches(m.sha256) || !SHA.matches(m.referencesSha256) -> "SHA-256 inválido"
                    m.sizeBytes !in 1..MAX_MODEL_BYTES -> "tamanho inválido"
                    m.memoryMb !in 1..4096 -> "memória inválida"
                    m.license.isBlank() || m.source.isBlank() -> "sem licença ou procedência"
                    m.task.isBlank() -> "sem tarefa"
                    else -> null
                }
                if (problem != null) throw untrusted("${m.id.take(64)}: $problem")
            }
            return catalog
        }

        public fun compareVersions(a: String, b: String): Int {
            val x = a.split('.').map { it.toIntOrNull() ?: -1 }
            val y = b.split('.').map { it.toIntOrNull() ?: -1 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
                if (c != 0) return c
            }
            return 0
        }
    }
}

internal const val MAX_MODEL_BYTES = 1L shl 30
internal const val MAX_REFERENCE_BYTES = 16 shl 20

internal fun untrusted(why: String) = NeuralException(NeuralErrorCode.MODEL_UNTRUSTED, why)

/** Lê no máximo [limit] bytes para um buffer direto e confere o SHA-256 do que de fato foi lido. */
internal fun readVerified(input: InputStream, limit: Int, exact: Boolean, sha256: String, what: String): ByteBuffer {
    val digest = MessageDigest.getInstance("SHA-256")
    val chunk = ByteArray(64 * 1024)
    var out = try {
        ByteBuffer.allocateDirect(if (exact) limit else minOf(limit, chunk.size))
    } catch (e: OutOfMemoryError) {
        throw NeuralException(NeuralErrorCode.MEMORY_EXHAUSTED, "$what: $limit bytes", e)
    }
    try {
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            if (out.position() + n > limit) throw untrusted("$what: maior que o declarado")
            if (out.remaining() < n) {
                val bigger = ByteBuffer.allocateDirect(minOf(limit.toLong(), maxOf(out.capacity() * 2L, out.position() + n.toLong())).toInt())
                out.flip()
                out = bigger.put(out)
            }
            digest.update(chunk, 0, n)
            out.put(chunk, 0, n)
        }
    } catch (e: IOException) {
        throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "$what: falha de leitura", e)
    }
    if (exact && out.hasRemaining()) throw untrusted("$what: menor que o declarado")
    if (digest.digest().hex() != sha256) throw untrusted("$what: SHA-256 não confere")
    out.flip()
    return out.slice().asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
}

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

/** Modelos que vêm dentro do aplicativo; a autenticidade é a da assinatura do próprio APK, e o SHA-256 é conferido do mesmo modo. */
public class BundledModelRepository(private val open: (String) -> InputStream) : ModelRepository {
    private val catalog by lazy {
        val bytes = try {
            open("catalog.json").use { it.readBytes() }
        } catch (e: IOException) {
            throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "catálogo embutido ausente", e)
        }
        ModelCatalog.parse(bytes)
    }

    override fun manifests(): List<ModelManifest> = catalog.models
    override fun model(manifest: ModelManifest): ByteBuffer = stream(manifest.file) { readVerified(it, manifest.sizeBytes.toInt(), true, manifest.sha256, manifest.id) }
    override fun references(manifest: ModelManifest): ByteBuffer =
        stream(manifest.references) { readVerified(it, MAX_REFERENCE_BYTES, false, manifest.referencesSha256, "${manifest.id}: referência") }

    private fun stream(name: String, read: (InputStream) -> ByteBuffer): ByteBuffer = try {
        open(name).use(read)
    } catch (e: IOException) {
        throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, name, e)
    }
}

/**
 * Junta repositórios. Para o mesmo id vale a versão mais nova; em empate, o primeiro da lista. Um repositório recusado
 * (catálogo danificado ou de outra chave) não derruba os demais: ele não contribui com nenhum modelo e aparece em [problems].
 */
public class LayeredModelRepository(private val layers: List<ModelRepository>) : ModelRepository {
    /** Repositórios recusados na última leitura. */
    @Volatile public var problems: List<NeuralError> = emptyList()
        private set

    private fun owners(): Map<String, Pair<ModelManifest, ModelRepository>> {
        val best = LinkedHashMap<String, Pair<ModelManifest, ModelRepository>>()
        val failed = mutableListOf<NeuralException>()
        for (layer in layers) {
            val manifests = try {
                layer.manifests()
            } catch (e: NeuralException) {
                failed += e
                continue
            }
            for (m in manifests) {
                val known = best[m.id]
                if (known == null || ModelCatalog.compareVersions(m.version, known.first.version) > 0) best[m.id] = m to layer
            }
        }
        problems = failed.map { it.error }
        if (best.isEmpty()) failed.firstOrNull()?.let { throw it }
        return best
    }

    private fun owner(manifest: ModelManifest) = owners()[manifest.id]?.takeIf { it.first == manifest }?.second
        ?: throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, manifest.id)

    override fun manifests(): List<ModelManifest> = owners().values.map { it.first }
    override fun model(manifest: ModelManifest): ByteBuffer = owner(manifest).model(manifest)
    override fun references(manifest: ModelManifest): ByteBuffer = owner(manifest).references(manifest)
}
