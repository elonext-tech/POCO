package com.elonext.poco.neural.store

import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature

/**
 * Modelos instalados fora do APK, no diretório privado [directory]. O catálogo só é aceito com assinatura ECDSA P-256
 * da chave [trustedKey] e é autenticado de novo a cada leitura. Os arquivos são dados: nada aqui é carregado como código.
 * O transporte (download) pertence a outro pilar; aqui entram apenas fluxos já abertos.
 */
public class SecureModelStore(private val directory: File, private val trustedKey: PublicKey) : ModelRepository {
    private val lock = Any()
    private val catalogFile = File(directory, "catalog.signed")

    /** Substitui o catálogo por um mais novo. Repetir a versão instalada ou voltar a uma anterior é recusado. */
    public fun installCatalog(payload: ByteArray, signature: ByteArray): ModelCatalog = synchronized(lock) {
        if (payload.size > ModelCatalog.MAX_BYTES || signature.size !in 1..255) throw untrusted("tamanho do catálogo ou da assinatura")
        authenticate(payload, signature)
        val candidate = ModelCatalog.parse(payload)
        val installed = catalog()
        if (installed != null) {
            if (ModelCatalog.compareVersions(candidate.version, installed.version) <= 0) throw untrusted("versão do catálogo não é mais nova")
            for (m in candidate.models) {
                val old = installed.models.firstOrNull { it.id == m.id } ?: continue
                if (ModelCatalog.compareVersions(m.version, old.version) < 0) throw untrusted("${m.id}: retorno a versão anterior")
            }
        }
        write(catalogFile) { it.write(signature.size); it.write(signature); it.write(payload) }
        removeUnlisted(candidate)
        candidate
    }

    /** Grava o conteúdo depois de conferir tamanho e SHA-256; um arquivo recusado não deixa resto. */
    public fun installModel(id: String, model: InputStream, references: InputStream): ModelManifest = synchronized(lock) {
        val manifest = catalog()?.models?.firstOrNull { it.id == id } ?: throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "$id não consta do catálogo autenticado")
        copy(references, resolve(manifest.references), MAX_REFERENCE_BYTES.toLong(), false, manifest.referencesSha256, "$id: referência")
        copy(model, resolve(manifest.file), manifest.sizeBytes, true, manifest.sha256, id)
        manifest
    }

    public fun remove(id: String): Unit = synchronized(lock) {
        val manifest = catalog()?.models?.firstOrNull { it.id == id } ?: return
        resolve(manifest.file).delete()
        resolve(manifest.references).delete()
    }

    /** Só os modelos do catálogo cujo arquivo já foi instalado. */
    override fun manifests(): List<ModelManifest> = synchronized(lock) {
        catalog()?.models.orEmpty().filter { resolve(it.file).isFile && resolve(it.references).isFile }
    }

    override fun model(manifest: ModelManifest): ByteBuffer =
        read(manifest.file) { readVerified(it, manifest.sizeBytes.toInt(), true, manifest.sha256, manifest.id) }

    override fun references(manifest: ModelManifest): ByteBuffer =
        read(manifest.references) { readVerified(it, MAX_REFERENCE_BYTES, false, manifest.referencesSha256, "${manifest.id}: referência") }

    private fun read(name: String, block: (InputStream) -> ByteBuffer): ByteBuffer = try {
        resolve(name).inputStream().use(block)
    } catch (e: IOException) {
        throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, name, e)
    }

    private fun catalog(): ModelCatalog? {
        if (!catalogFile.isFile) return null
        if (catalogFile.length() > ModelCatalog.MAX_BYTES + 256L) throw untrusted("catálogo instalado com tamanho inválido")
        val raw = catalogFile.readBytes()
        val size = raw.firstOrNull()?.toInt()?.and(0xff) ?: 0
        if (size == 0 || raw.size <= size + 1) throw untrusted("catálogo instalado incompleto")
        val payload = raw.copyOfRange(size + 1, raw.size)
        authenticate(payload, raw.copyOfRange(1, size + 1))
        return ModelCatalog.parse(payload)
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

    private fun copy(input: InputStream, target: File, limit: Long, exact: Boolean, sha256: String, what: String) = write(target) { out ->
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

    /** Arquivo temporário, sincronização com o disco e troca de nome: nunca existe um modelo pela metade. */
    private fun write(target: File, block: (FileOutputStream) -> Unit) {
        if (!directory.isDirectory && !directory.mkdirs()) throw NeuralException(NeuralErrorCode.MODEL_NOT_FOUND, "diretório de modelos indisponível")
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

    private fun removeUnlisted(catalog: ModelCatalog) {
        val keep = catalog.models.flatMapTo(mutableSetOf(catalogFile.name)) { listOf(it.file, it.references) }
        directory.listFiles().orEmpty().filter { it.isFile && it.name !in keep }.forEach { it.delete() }
    }
}
