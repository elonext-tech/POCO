package com.elonext.poco.neural.audit

import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.store.ModelCatalog
import com.elonext.poco.neural.store.SecureModelStore
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/** Segunda rodada: o cofre com arquivos nomeados pelo conteúdo, catálogo anterior e registro de versões. */
class AuditStoreRound2Test {
    @get:Rule val folder = TemporaryFolder()
    // Chave descartável, criada a cada teste.
    private val keys: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val directory by lazy { File(folder.root, "cofre") }
    private val store by lazy { SecureModelStore(directory, keys.public) }
    private val base = bundled().manifests().first { it.id == "digits-mlp-int8" }.copy(baseline = null)
    private val body = File(MODELS, base.file).readBytes()
    private val refs = File(MODELS, base.references).readBytes()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun content(seed: Int) = body + ByteArray(4) { seed.toByte() }
    private fun entry(id: String, version: String, seed: Int) = content(seed).let {
        base.copy(id = id, version = version, file = "$id.tflite", references = "$id.ref", sha256 = sha(it), sizeBytes = it.size.toLong(), referencesSha256 = sha(refs + seed.toByte()))
    }
    private fun catalog(version: String, vararg m: ModelManifest) = Json.encodeToString(ModelCatalog.serializer(), ModelCatalog(1, version, m.toList())).toByteArray().let { p ->
        store.installCatalog(p, Signature.getInstance("SHA256withECDSA").run { initSign(keys.private); update(p); sign() })
    }
    private fun put(id: String, seed: Int) = store.installModel(id, content(seed).inputStream(), (refs + seed.toByte()).inputStream())
    private fun versions() = store.manifests().associate { it.id to it.version }

    /** Dois catálogos chegam antes dos arquivos, cada um atualizando um modelo: nenhum dos dois pode sumir. */
    @Test(timeout = 10_000) fun `dois catalogos seguidos sem os arquivos mantem todos os modelos que funcionavam`() {
        catalog("1.0", entry("a", "1.0", 1), entry("b", "1.0", 2)); put("a", 1); put("b", 2)
        catalog("2.0", entry("a", "2.0", 3), entry("b", "1.0", 2)); assertEquals(mapOf("a" to "1.0", "b" to "1.0"), versions())
        catalog("3.0", entry("a", "2.0", 3), entry("b", "2.0", 4))
        assertEquals(mapOf("a" to "1.0", "b" to "1.0"), versions())
    }

    /** Disco cheio ou queda depois do registro de versões e antes do catálogo: tentar de novo tem de funcionar. */
    @Test(timeout = 10_000) fun `instalacao interrompida do catalogo pode ser repetida`() {
        catalog("1.0", entry("a", "1.0", 1)); put("a", 1)
        val blocker = File(directory, ".catalog.signed.tmp").apply { mkdirs(); File(this, "x").writeText("x") }
        assertThrows(NeuralException::class.java) { catalog("2.0", entry("a", "2.0", 3)) }
        blocker.deleteRecursively()
        catalog("2.0", entry("a", "2.0", 3))
        put("a", 3); assertEquals(mapOf("a" to "2.0"), versions())
    }

    /** O servidor ainda oferece a mesma versão: é com ela que o aparelho se recupera de um arquivo danificado. */
    @Test(timeout = 10_000) fun `catalogo danificado pode ser reposto pela mesma versao`() {
        catalog("1.0", entry("a", "1.0", 1)); put("a", 1)
        File(directory, "catalog.signed").writeBytes(ByteArray(3))
        catalog("1.0", entry("a", "1.0", 1))
        assertEquals(mapOf("a" to "1.0"), versions())
    }

    @Test(timeout = 10_000) fun `remover um modelo nao apaga o conteudo que outro ainda usa`() {
        catalog("1.0", entry("a", "1.0", 1), entry("b", "1.0", 1)); put("a", 1); put("b", 1)
        store.remove("a")
        assertTrue("b sumiu junto", "b" in versions())
    }

    /** Atualizações, leituras e recebimentos ao mesmo tempo: o que é anunciado sempre abre. */
    @Test(timeout = 30_000) fun `estresse de instalacao e leitura nunca anuncia modelo que nao abre`() {
        catalog("1", entry("a", "1", 1), entry("b", "1", 101)); put("a", 1); put("b", 101)
        val stop = AtomicBoolean(); val bad = Collections.synchronizedList(mutableListOf<String>()); val start = CountDownLatch(1); var reads = 0
        val reader = thread { start.await(); while (!stop.get()) { val m = runCatching { store.manifests() }.getOrElse { bad += it.toString(); emptyList() }; if (m.size != 2) bad += "anunciados ${m.size}"; reads++ } }
        start.countDown()
        for (v in 2..60) {
            catalog("$v", entry("a", "$v", v), entry("b", "$v", 100 + v))
            listOf(thread { runCatching { put("a", v) }.onFailure { bad += it.toString() } }, thread { runCatching { put("b", 100 + v) }.onFailure { bad += it.toString() } }).forEach { it.join() }
            store.manifests().forEach { store.model(it); store.references(it) }
        }
        stop.set(true); reader.join()
        assertTrue("${bad.size}: ${bad.toSet().take(4)}", bad.isEmpty()); assertTrue(reads > 0)
        assertEquals("sobra no diretorio", 6, directory.list()!!.size)
    }

    // --- terceira conferência: catálogos anteriores por versão e reparo pela mesma versão ---

    /** Cada catálogo atualiza outro modelo; os arquivos chegam fora de ordem e nada pode sumir nem sobrar. */
    @Test(timeout = 10_000) fun `varios catalogos pendentes atendem ate cada arquivo chegar`() {
        catalog("1", entry("a", "1", 1), entry("b", "1", 2), entry("c", "1", 3)); put("a", 1); put("b", 2); put("c", 3)
        catalog("9", entry("a", "2", 4), entry("b", "1", 2), entry("c", "1", 3)); put("a", 4)
        catalog("10", entry("a", "3", 5), entry("b", "2", 6), entry("c", "1", 3))
        catalog("11", entry("a", "3", 5), entry("b", "2", 6), entry("c", "2", 7))
        assertEquals(mapOf("a" to "2", "b" to "1", "c" to "1"), versions()); store.manifests().forEach { store.model(it); store.references(it) }
        put("b", 6); put("c", 7); assertEquals(mapOf("a" to "2", "b" to "2", "c" to "2"), versions())
        put("a", 5); assertEquals(mapOf("a" to "3", "b" to "2", "c" to "2"), versions())
        assertEquals("sobra no diretorio", 8, directory.list()!!.size)
    }

    /** O reparo não pode virar porta para trocar o conteúdo de uma versão nem para voltar. */
    @Test(timeout = 10_000) fun `reparo so aceita o mesmo catalogo`() {
        catalog("1.0", entry("a", "1.0", 1)); catalog("2.0", entry("a", "2.0", 2)); put("a", 2)
        assertThrows(NeuralException::class.java) { catalog("2.0", entry("a", "2.0", 2)) }
        File(directory, "catalog.signed").writeBytes(ByteArray(3))
        assertThrows(NeuralException::class.java) { catalog("1.0", entry("a", "1.0", 1)) }
        assertThrows(NeuralException::class.java) { catalog("2.0", entry("a", "2.1", 3)) }
        assertThrows(NeuralException::class.java) { catalog("2", entry("a", "2.0", 2)) }
        catalog("2.0", entry("a", "2.0", 2)); assertEquals(mapOf("a" to "2.0"), versions())
    }
}
