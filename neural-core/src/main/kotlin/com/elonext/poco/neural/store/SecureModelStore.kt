package com.elonext.poco.neural.store

import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.util.UUID

/**
 * Modelos instalados fora do APK, no diretório privado [directory]. O catálogo só é aceito com assinatura ECDSA P-256
 * da chave [trustedKey] e volta a ser autenticado sempre que seus bytes mudam. Os arquivos são dados: nada aqui é carregado
 * como código, e cada um é gravado com o próprio SHA-256 como nome, de modo que uma atualização nunca escreve sobre o que está em uso.
 * O transporte (download) pertence a outro pilar; aqui entram apenas fluxos já abertos.
 */
public class SecureModelStore(private val directory: File, private val trustedKey: PublicKey) : ModelRepository {
    /** Maior versão já aceita; sobrevive à saída do modelo do catálogo e à troca da chave, para impedir o retorno. */
    @Serializable
    private data class Floor(val catalog: String, val payloadSha256: String?, val models: Map<String, Accepted>)

    @Serializable
    private data class Accepted(val version: String, val sha256: String)

    private class Authenticated(val raw: ByteArray, val catalog: ModelCatalog)

    /** Protege os arquivos publicados. Nunca é mantida durante a leitura de um fluxo externo. */
    private val lock = Any()
    private val catalogFile = File(directory, "catalog.signed")
    private val floorFile = File(directory, "catalog.floor")
    private val cache = HashMap<File, Authenticated>()
    private val receiving = HashSet<String>()

    /** Substitui o catálogo por um mais novo. Repetir a versão instalada ou voltar a uma anterior é recusado. */
    public fun installCatalog(payload: ByteArray, signature: ByteArray): ModelCatalog = synchronized(lock) {
        if (payload.size > ModelCatalog.MAX_BYTES || signature.size !in 1..255) throw untrusted("tamanho do catálogo ou da assinatura")
        authenticate(payload, signature)
        val candidate = ModelCatalog.parse(payload)
        // Um catálogo instalado ilegível ou de uma chave anterior não pode impedir a entrada de um válido.
        val installed = readable(catalogFile)
        val floor = floor(installed)
        val digest = MessageDigest.getInstance("SHA-256").digest(payload).hex()
        if (floor != null) {
            val order = ModelCatalog.compareVersions(candidate.version, floor.catalog)
            // O mesmo catálogo pode entrar de novo quando a instalação foi interrompida ou o arquivo se danificou.
            val repair = order == 0 && digest == floor.payloadSha256 && installed?.version != candidate.version
            if (order <= 0 && !repair) throw untrusted("versão do catálogo não é mais nova")
        }
        for (m in candidate.models) {
            val known = floor?.models?.get(m.id) ?: continue
            val order = ModelCatalog.compareVersions(m.version, known.version)
            if (order < 0) throw untrusted("${m.id}: retorno a versão anterior")
            if (order == 0 && m.sha256 != known.sha256) throw untrusted("${m.id}: mesma versão com outro conteúdo")
        }
        val next = Floor(candidate.version, digest, floor?.models.orEmpty() + candidate.models.associate { it.id to Accepted(it.version, it.sha256) })
        write(floorFile) { it.write(JSON.encodeToString(Floor.serializer(), next).toByteArray()) }
        // removeUnlisted apaga em seguida os anteriores que não servem mais a nenhum modelo.
        if (installed != null) write(File(directory, PREVIOUS + installed.version)) { it.write(catalogFile.readBytes()) }
        write(catalogFile) { it.write(signature.size); it.write(signature); it.write(payload) }
        removeUnlisted()
        candidate
    }

    /** Grava o conteúdo depois de conferir tamanho e SHA-256; um arquivo recusado não deixa resto. Não bloqueia quem já usa outros modelos. */
    public fun installModel(id: String, model: InputStream, references: InputStream): ModelManifest {
        val manifest = synchronized(lock) { listed(id) } ?: throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "$id não consta do catálogo autenticado")
        val received = mutableListOf<File>()
        try {
            val newReferences = receive(references, MAX_REFERENCE_BYTES.toLong(), false, manifest.referencesSha256, "$id: referência", received)
            val newModel = receive(model, manifest.sizeBytes, true, manifest.sha256, id, received)
            synchronized(lock) {
                if (listed(id) != manifest) throw untrusted("$id: o catálogo mudou durante a instalação")
                publish(newReferences, referencesFile(manifest))
                publish(newModel, modelFile(manifest))
                removeUnlisted()
            }
        } finally {
            synchronized(lock) { received.forEach { receiving -= it.name; it.delete() } }
        }
        return manifest
    }

    /** Libera o espaço do modelo. Um arquivo idêntico ao de outro modelo do catálogo permanece, e com ele o modelo continua disponível. */
    public fun remove(id: String): Unit = synchronized(lock) {
        val (gone, others) = (listOf(catalogFile) + previousFiles()).mapNotNull(::readable).flatMap { it.models }.partition { it.id == id }
        fun files(all: List<ModelManifest>) = all.flatMapTo(mutableSetOf()) { listOf(modelFile(it), referencesFile(it)) }
        (files(gone) - files(others)).forEach { it.delete() }
    }

    /** Só os modelos do catálogo que podem ser abertos; enquanto o arquivo novo não chega, vale a versão anterior. */
    override fun manifests(): List<ModelManifest> = synchronized(lock) {
        val current = catalog(catalogFile)?.models.orEmpty()
        val previous = previousFor(current).values.flatten().associateBy { it.id }
        current.mapNotNull { m -> m.takeIf(::isInstalled) ?: previous[m.id] }
    }

    /** Catálogos anteriores, do mais novo para o mais antigo. */
    private fun previousFiles() = directory.listFiles().orEmpty().filter { it.isFile && it.name.startsWith(PREVIOUS) }
        .sortedWith { a, b -> ModelCatalog.compareVersions(b.name.removePrefix(PREVIOUS), a.name.removePrefix(PREVIOUS)) }

    /** Para cada modelo de [current] cujo arquivo ainda não chegou, a versão anterior mais nova que abre, agrupada pelo catálogo que a autentica. */
    private fun previousFor(current: List<ModelManifest>): Map<File, List<ModelManifest>> {
        val missing = current.filterNot(::isInstalled).mapTo(mutableSetOf()) { it.id }
        if (missing.isEmpty()) return emptyMap()
        return previousFiles().associateWith { file -> readable(file)?.models.orEmpty().filter { it.id in missing && isInstalled(it) }.onEach { missing -= it.id } }.filterValues { it.isNotEmpty() }
    }

    private fun listed(id: String) = catalog(catalogFile)?.models?.firstOrNull { it.id == id }
    private fun modelFile(m: ModelManifest) = resolve("${m.sha256}.tflite")
    private fun referencesFile(m: ModelManifest) = resolve("${m.referencesSha256}.ref")
    private fun isInstalled(m: ModelManifest) = modelFile(m).isFile && referencesFile(m).isFile

    override fun model(manifest: ModelManifest): ByteBuffer =
        read(modelFile(manifest)) { readVerified(it, manifest.sizeBytes.toInt(), true, manifest.sha256, manifest.id) }

    override fun references(manifest: ModelManifest): ByteBuffer =
        read(referencesFile(manifest)) { readVerified(it, MAX_REFERENCE_BYTES, false, manifest.referencesSha256, "${manifest.id}: referência") }

    private fun read(file: File, block: (InputStream) -> ByteBuffer): ByteBuffer = try {
        file.inputStream().use(block)
    } catch (e: IOException) {
        throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, file.name, e)
    }

    private fun readable(file: File): ModelCatalog? = try { catalog(file) } catch (_: NeuralException) { null }

    private fun catalog(file: File): ModelCatalog? {
        if (!file.isFile) return null
        if (file.length() > ModelCatalog.MAX_BYTES + 256L) throw untrusted("catálogo instalado com tamanho inválido")
        val raw = try { file.readBytes() } catch (e: IOException) { throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "catálogo ilegível", e) }
        // Bytes idênticos aos que já passaram pela assinatura não precisam passar de novo.
        cache[file]?.takeIf { it.raw.contentEquals(raw) }?.let { return it.catalog }
        val size = raw.firstOrNull()?.toInt()?.and(0xff) ?: 0
        if (size == 0 || raw.size <= size + 1) throw untrusted("catálogo instalado incompleto")
        val payload = raw.copyOfRange(size + 1, raw.size)
        authenticate(payload, raw.copyOfRange(1, size + 1))
        return ModelCatalog.parse(payload).also { cache[file] = Authenticated(raw, it) }
    }

    /** Sem o registro, ou com ele ilegível, vale o catálogo instalado. */
    private fun floor(installed: ModelCatalog?): Floor? {
        val saved = try {
            if (floorFile.isFile) JSON.decodeFromString(Floor.serializer(), floorFile.readText()) else null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        return saved ?: installed?.let { c -> Floor(c.version, null, c.models.associate { it.id to Accepted(it.version, it.sha256) }) }
    }

    private fun authenticate(payload: ByteArray, signature: ByteArray) {
        val authentic = try {
            Signature.getInstance("SHA256withECDSA").run { initVerify(trustedKey); update(payload); verify(signature) }
        } catch (e: GeneralSecurityException) {
            throw NeuralException(NeuralErrorCode.MODEL_UNTRUSTED, "assinatura do catálogo ilegível", e)
        }
        if (!authentic) throw untrusted("assinatura do catálogo não confere")
    }

    /** O nome já passou pelo catálogo; a conferência do caminho real protege contra links simbólicos. */
    private fun resolve(name: String): File {
        val file = File(directory, name)
        if (file.canonicalFile.parentFile != directory.canonicalFile) throw untrusted("caminho fora do diretório de modelos")
        return file
    }

    /** Recebe em um arquivo temporário próprio e confere; quem chama publica e apaga. */
    private fun receive(input: InputStream, limit: Long, exact: Boolean, sha256: String, what: String, received: MutableList<File>): File {
        val temporary = synchronized(lock) {
            ensureDirectory()
            File(directory, ".${UUID.randomUUID()}.tmp").also { receiving += it.name; received += it }
        }
        try {
            FileOutputStream(temporary).use { copy(input, it, limit, exact, sha256, what); it.fd.sync() }
        } catch (e: IOException) {
            throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "$what: recebimento falhou", e)
        }
        return temporary
    }

    private fun publish(from: File, target: File) {
        if (!from.renameTo(target)) throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "troca de ${target.name}")
    }

    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs()) throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "diretório de modelos indisponível")
    }

    private fun copy(input: InputStream, out: FileOutputStream, limit: Long, exact: Boolean, sha256: String, what: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        val chunk = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            total += n
            if (total > limit) throw untrusted("$what: maior que o declarado")
            digest.update(chunk, 0, n)
            out.write(chunk, 0, n)
        }
        if (exact && total != limit) throw untrusted("$what: menor que o declarado")
        if (digest.digest().hex() != sha256) throw untrusted("$what: SHA-256 não confere")
    }

    /** Arquivo temporário, sincronização com o disco e troca de nome: nunca existe um catálogo pela metade. */
    private fun write(target: File, block: (FileOutputStream) -> Unit) {
        ensureDirectory()
        val temporary = File(directory, ".${target.name}.tmp")
        try {
            FileOutputStream(temporary).use { block(it); it.fd.sync() }
            if (!temporary.renameTo(target)) throw IOException("troca de ${target.name}")
        } catch (e: IOException) {
            throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "gravação de ${target.name} falhou", e)
        } finally {
            temporary.delete()
        }
    }

    /** Apaga o que nenhum catálogo vigente usa, inclusive restos de instalações interrompidas. */
    private fun removeUnlisted() {
        val current = readable(catalogFile)?.models.orEmpty()
        val previous = previousFor(current)
        val keep = receiving + setOf(catalogFile.name, floorFile.name) + previous.keys.map { it.name } + (current + previous.values.flatten()).flatMap { listOf(modelFile(it).name, referencesFile(it).name) }
        directory.listFiles().orEmpty().filter { it.isFile && it.name !in keep }.forEach { it.delete() }
    }

    private companion object {
        const val PREVIOUS = "catalog.previous-"
        val JSON = Json { ignoreUnknownKeys = false }
    }
}
