package com.elonext.poco.neural.audit

import com.elonext.poco.neural.FakeHost
import com.elonext.poco.neural.NeuralEngine
import com.elonext.poco.neural.NeuralPlatform
import com.elonext.poco.neural.STRONG
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.store.LayeredModelRepository
import com.elonext.poco.neural.store.ModelCatalog
import com.elonext.poco.neural.store.ModelRepository
import com.elonext.poco.neural.store.SecureModelStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** O cofre diante de troca de chave, atualização parcial, transferência lenta e catálogos mal formados porém assinados. */
class AuditStoreTest {
    @get:Rule val folder = TemporaryFolder()
    // Chaves descartáveis, criadas a cada teste.
    private fun pair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val keys = pair()
    private val directory by lazy { File(folder.root, "cofre") }
    private val store by lazy { SecureModelStore(directory, keys.public) }
    private val original = bundled().manifests().first { it.id == "digits-mlp-int8" }
    private val file = File(MODELS, original.file)
    private val refs = File(MODELS, original.references)

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun payload(version: String, vararg m: ModelManifest) = Json.encodeToString(ModelCatalog.serializer(), ModelCatalog(1, version, m.map { it.copy(baseline = null) })).toByteArray()
    private fun sign(b: ByteArray, k: KeyPair = keys) = Signature.getInstance("SHA256withECDSA").run { initSign(k.private); update(b); sign() }
    private fun catalog(version: String, vararg m: ModelManifest) = payload(version, *m).let { store.installCatalog(it, sign(it)) }
    private fun put(id: String = original.id) = store.installModel(id, file.inputStream(), refs.inputStream())
    private fun code(block: () -> Unit) = try { block(); null } catch (e: NeuralException) { e.error.code }
    private fun engine(r: ModelRepository) = NeuralEngine(NeuralPlatform(FakeHost(), { STRONG }), r, emptyList())

    /** Atualização do aplicativo com outra chave: o catálogo antigo deixa de valer, mas um novo precisa poder entrar. */
    @Test(timeout = 10_000) fun `troca da chave confiavel permite instalar um catalogo novo`() {
        catalog("1.0", original); put()
        val next = pair(); val updated = SecureModelStore(directory, next.public); val p = payload("2.0", original)
        assertNull("instalacao do catalogo valido foi recusada", code { updated.installCatalog(p, sign(p, next)) })
    }

    @Test(timeout = 10_000) fun `catalogo instalado danificado nao derruba os modelos embutidos`() {
        catalog("1.0", original); File(directory, "catalog.signed").writeBytes(ByteArray(3))
        val all = LayeredModelRepository(listOf(bundled(), store))
        assertNull("os seis modelos do APK ficaram inacessiveis", code { assertEquals(6, all.manifests().size) })
    }

    /** O catálogo novo chega antes do arquivo: até lá, o que já funcionava continua funcionando. */
    @Test(timeout = 10_000) fun `catalogo novo sem o arquivo novo nao anuncia um modelo que nao abre`() {
        catalog("1.0", original.copy(version = "1.1")); put()
        val changed = file.readBytes() + ByteArray(4)
        catalog("2.0", original.copy(version = "1.2", sha256 = sha(changed), sizeBytes = changed.size.toLong()))
        val e = engine(LayeredModelRepository(listOf(bundled(), store)))
        val model = loaded(original.id)
        val r = runBlocking { e.run(request(model)) }; e.close()
        assertTrue("falhou: ${(r as? NeuralResult.Failure)?.error}", r is NeuralResult.Success)
    }

    /** O fluxo vem da rede. Enquanto ele não termina, inferências com modelos já instalados não podem esperar. */
    @Test(timeout = 15_000) fun `instalacao lenta nao bloqueia a inferencia`() {
        catalog("1.0", original, original.copy(id = "segundo", file = "segundo.tflite", references = "segundo.ref")); put()
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        val slow = object : InputStream() { override fun read(): Int { started.countDown(); release.await(10, TimeUnit.SECONDS); return -1 } }
        val download = thread { runCatching { store.installModel("segundo", slow, slow) } }
        started.await()
        val e = engine(store); val model = loaded(original.id); val done = CountDownLatch(1)
        val user = thread { runBlocking { e.run(request(model, timeoutMs = 500)) }; done.countDown() }
        val answered = done.await(3, TimeUnit.SECONDS)
        release.countDown(); download.join(); user.join(); e.close()
        assertTrue("run() com prazo de 500 ms nao respondeu em 3 s", answered)
    }

    @Test(timeout = 10_000) fun `mesma versao com outro conteudo e recusada`() {
        catalog("1.0", original)
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { catalog("1.1", original.copy(sha256 = "0".repeat(64))) })
    }

    @Test(timeout = 10_000) fun `versao anterior e recusada mesmo depois de o modelo sair do catalogo`() {
        catalog("1.0", original.copy(version = "2.0")); catalog("1.1")
        assertEquals(NeuralErrorCode.MODEL_UNTRUSTED, code { catalog("1.2", original.copy(version = "1.0")) })
    }

    @Test(timeout = 10_000) fun `nome reservado do catalogo e arquivos compartilhados sao recusados`() {
        assertEquals("references=catalog.signed", NeuralErrorCode.MODEL_UNTRUSTED, code { catalog("1.0", original.copy(references = "catalog.signed")) })
        assertEquals("dois ids no mesmo arquivo", NeuralErrorCode.MODEL_UNTRUSTED, code { catalog("1.1", original, original.copy(id = "outro", sha256 = "0".repeat(64))) })
    }

    /** run() pode ser chamado da thread principal; ler disco e conferir ECDSA nela trava a interface. */
    @Test(timeout = 10_000) fun `run nao le o catalogo na thread de quem chama`() {
        val threads = CopyOnWriteArrayList<Thread>(); val real = bundled()
        val e = engine(object : ModelRepository by real { override fun manifests(): List<ModelManifest> { threads += Thread.currentThread(); return real.manifests() } })
        val model = loaded(original.id); runBlocking { repeat(3) { e.run(request(model)) } }; e.close()
        assertTrue("${threads.count { it === Thread.currentThread() }} leituras do catalogo na thread do chamador em 3 inferencias", threads.none { it === Thread.currentThread() })
    }

    @Test(timeout = 10_000) fun `custo de autenticar o catalogo fica registrado`() {
        catalog("1.0", *Array(20) { original.copy(id = "m$it", file = "m$it.tflite", references = "m$it.ref") })
        repeat(50) { store.manifests() }
        val t = System.nanoTime(); repeat(50) { store.manifests() }
        println("AUDITORIA cofre: ${(System.nanoTime() - t) / 50 / 1000} us por manifests() com 20 modelos (computador, nao POCO)")
    }
}
