package com.elonext.poco.neural

import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.store.LayeredModelRepository
import com.elonext.poco.neural.store.ModelCatalog
import com.elonext.poco.neural.store.SecureModelStore
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class SecureModelStoreTest {
    @get:Rule val folder = TemporaryFolder()
    // Chave descartável, criada a cada teste.
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val body = ByteArray(1_000) { it.toByte() }
    private val refs = ByteArray(200) { 7 }
    private val directory by lazy { File(folder.root, "models") }
    private val store by lazy { SecureModelStore(directory, keys.public) }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun entry(id: String = "digits", version: String = "1.0", change: (ModelManifest) -> ModelManifest = { it }) =
        change(manifest(id, version = version, size = body.size.toLong()).copy(sha256 = sha(body), referencesSha256 = sha(refs)))
    private fun bytes(version: String, vararg m: ModelManifest) = Json.encodeToString(ModelCatalog.serializer(), ModelCatalog(1, version, m.toList())).toByteArray()
    private fun sign(b: ByteArray, key: java.security.PrivateKey = keys.private) = Signature.getInstance("SHA256withECDSA").run { initSign(key); update(b); sign() }
    private fun install(version: String, vararg m: ModelManifest) = bytes(version, *m).let { store.installCatalog(it, sign(it)) }
    private fun code(block: () -> Unit) = assertThrows(NeuralException::class.java) { block() }.error.code
    private fun stored(m: ModelManifest) = File(directory, "${m.sha256}.tflite")
    private fun put(id: String = "digits", b: ByteArray = body, r: ByteArray = refs) = store.installModel(id, b.inputStream(), r.inputStream())

    @Test fun `instala, le de fora do APK e confere a cada leitura`() {
        install("1.0", entry())
        assertTrue(store.manifests().isEmpty())
        val m = put()
        assertEquals(listOf(m), store.manifests()); assertEquals(body.size, store.model(m).remaining()); assertTrue(store.model(m).isDirect && store.model(m).isReadOnly)
        assertEquals(setOf("catalog.signed", "catalog.floor", "${m.sha256}.tflite", "${m.referencesSha256}.ref"), directory.list()!!.toSet())
        stored(m).writeBytes(body.clone().also { it[500] = 0 })
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { store.model(m) })
        stored(m).writeBytes(body.copyOf(999)); assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { store.model(m) })
        stored(m).writeBytes(body + 1); assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { store.model(m) })
        stored(m).delete(); assertEquals(NeuralErrorCode.MODEL_NOT_FOUND, code { store.model(m) })
    }

    @Test fun `conteudo recusado nao deixa resto nem substitui o anterior`() {
        install("1.0", entry()); val m = put()
        for (bad in listOf(body.copyOf(10), body + 1, body.clone().also { it[0] = 9 })) assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { put(b = bad) })
        val broken = object : InputStream() { var n = 0; override fun read(): Int = if (n++ < 100) 1 else throw java.io.IOException("rede") }
        assertEquals(NeuralErrorCode.MODEL_NOT_FOUND, code { store.installModel("digits", broken, refs.inputStream()) })
        assertEquals(body.size, store.model(m).remaining())
        assertTrue(directory.list()!!.none { it.endsWith(".tmp") })
        assertEquals(NeuralErrorCode.MODEL_NOT_FOUND, code { put("outro") })
    }

    @Test fun `catalogo exige assinatura da chave confiavel, tambem depois de gravado`() {
        val payload = bytes("1.0", entry()); val other = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { store.installCatalog(payload, sign(payload, other.private)) })
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { store.installCatalog(payload + 32, sign(payload)) })
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { store.installCatalog(payload, byteArrayOf(1, 2)) })
        store.installCatalog(payload, sign(payload)); put()
        val file = File(directory, "catalog.signed"); val raw = file.readBytes(); raw[raw.size - 30]++; file.writeBytes(raw)
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { store.manifests() })
        file.writeBytes(byteArrayOf()); assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { store.manifests() })
    }

    @Test fun `versao anterior ou repetida e recusada e a nova remove o que saiu do catalogo`() {
        val other = body.clone().also { it[7] = 99 }; val old = entry("old") { it.copy(sha256 = sha(other)) }
        install("1.2", entry(version = "2.0"), old); put(); put("old", other); assertTrue(stored(old).exists())
        for (v in listOf("1.2", "1.1", "1")) assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { install(v, entry(version = "2.0")) })
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { install("1.3", entry(version = "1.9")) })
        install("1.10", entry(version = "2.0"))
        assertEquals(listOf("digits"), store.manifests().map { it.id })
        assertTrue(!stored(old).exists())
        store.remove("digits"); assertTrue(store.manifests().isEmpty())
    }

    @Test fun `codigo executavel, caminhos e campos obrigatorios ausentes sao recusados`() {
        val bad = listOf<(ModelManifest) -> ModelManifest>(
            { it.copy(file = "../x.tflite") }, { it.copy(file = "/data/x.tflite") }, { it.copy(file = "a/b.tflite") }, { it.copy(file = "x.so") }, { it.copy(file = "x.dex", format = "dex") },
            { it.copy(references = "..") }, { it.copy(format = "onnx") }, { it.copy(license = " ") }, { it.copy(source = "") }, { it.copy(sha256 = "abc") },
            { it.copy(sizeBytes = 0) }, { it.copy(sizeBytes = Long.MAX_VALUE) }, { it.copy(id = "A B") }, { it.copy(version = "x") }, { it.copy(memoryMb = 0) },
        )
        bad.forEachIndexed { i, change -> assertEquals("caso $i", NeuralErrorCode.MODEL_UNTRUSTED, code { install("1.0", entry(change = change)) }) }
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { install("1.0", entry(), entry()) })
        for (text in listOf("", "{", "[]", "{\"schemaVersion\":9,\"version\":\"1\",\"models\":[]}", "{\"schemaVersion\":1,\"version\":\"1\",\"models\":[],\"script\":\"x\"}"))
            assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { store.installCatalog(text.toByteArray(), sign(text.toByteArray())) })
    }

    @Test fun `link simbolico para fora do diretorio e recusado`() {
        install("1.0", entry()); val m = put()
        val outside = folder.newFile("fora.tflite").apply { writeBytes(body) }
        stored(m).delete(); Files.createSymbolicLink(stored(m).toPath(), outside.toPath())
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { store.model(m) })
    }

    @Test fun `entre repositorios vale a versao mais nova`() {
        install("1.0", entry(version = "1.1")); put()
        val embedded = object : com.elonext.poco.neural.store.ModelRepository {
            override fun manifests() = listOf(entry(version = "1.0"), entry("extra"))
            override fun model(manifest: ModelManifest) = floats(1f)
            override fun references(manifest: ModelManifest) = floats(1f)
        }
        val all = LayeredModelRepository(listOf(embedded, store))
        assertEquals(mapOf("digits" to "1.1", "extra" to "1.0"), all.manifests().associate { it.id to it.version })
        assertEquals(body.size, all.model(all.manifests().first { it.id == "digits" }).remaining())
        assertEquals(4, all.model(entry("extra")).remaining())
        assertEquals(NeuralErrorCode.MODEL_NOT_FOUND, code { all.model(entry(version = "1.0")) })
    }
}
