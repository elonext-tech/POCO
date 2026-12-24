package com.elonext.poco.voice.model

import com.elonext.poco.voice.contracts.ModelGap
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelFile
import com.elonext.poco.voice.contracts.VoiceModelRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

class VoiceModelStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root by lazy { tmp.root.toPath().resolve("modelos") }
    private val device = ModelDevice(4_000, setOf("arm64-v8a"))
    private val store by lazy { VoiceModelStore(root, device) }
    private val content = mapOf("a.onnx" to ByteArray(200_000) { it.toByte() }, "tokens.txt" to "x 0".encodeToByteArray())
    private val model = model(content)

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun model(files: Map<String, ByteArray>, version: String = "1", ram: Int = 2_000, abis: Set<String> = setOf("arm64-v8a")) = VoiceModel(
        "rapido", version, VoiceModelRole.FAST_RECOGNIZER, files.map { (n, b) -> VoiceModelFile(n, b.size.toLong(), sha(b), "https://exemplo/$n") }, "MIT", "https://exemplo", "x", 1, ram, abis,
    )
    private fun open(f: VoiceModelFile): InputStream = ByteArrayInputStream(content.getValue(f.name))
    private fun gap(s: ModelState) = (s as ModelState.Missing).gap
    private fun names() = if (Files.exists(root)) Files.list(root).use { s -> s.map { it.fileName.toString() }.sorted().toList() } else emptyList()

    @Test fun `instala, confere e remove`() {
        assertEquals(ModelGap.NOT_INSTALLED, gap(store.state(model)))
        val ready = store.install(model, ::open) as ModelState.Ready
        assertTrue(Files.readAllBytes(ready.folder.resolve("a.onnx")).contentEquals(content["a.onnx"]))
        assertEquals(ready, store.verify(model))
        assertEquals(listOf("rapido@1"), names())
        assertTrue(store.remove(model))
        assertEquals(ModelGap.NOT_INSTALLED, gap(store.state(model)))
    }

    @Test fun `bytes trocados, a menos ou a mais nao entram e o anterior continua`() {
        store.install(model, ::open)
        for (bad in listOf(content["a.onnx"]!!.copyOf().also { it[5] = 9 }, content["a.onnx"]!!.copyOf(10), content["a.onnx"]!! + 1))
            assertEquals(ModelGap.CORRUPTED, gap(store.install(model) { if (it.name == "a.onnx") ByteArrayInputStream(bad) else open(it) }))
        assertTrue(store.verify(model) is ModelState.Ready)
        assertEquals(listOf("rapido@1"), names())
    }

    @Test fun `fonte infinita para no tamanho declarado`() {
        val endless = object : InputStream() { var n = 0L; override fun read(): Int { n++; return 0 } }
        assertEquals(ModelGap.CORRUPTED, gap(store.install(model) { endless }))
        assertTrue(endless.n < 400_000)
    }

    @Test fun `falha no meio da copia nao deixa sobra`() {
        val broken = object : InputStream() { override fun read(): Int = throw IOException("caiu") }
        assertEquals(ModelGap.NOT_INSTALLED, gap(store.install(model) { if (it.name == "tokens.txt") broken else open(it) }))
        assertEquals(emptyList<String>(), names())
        assertThrows(IllegalStateException::class.java) { store.install(model) { error("defeito do aplicativo") } }
        assertEquals(emptyList<String>(), names())
    }

    @Test fun `arquivo estragado no disco e percebido`() {
        val folder = (store.install(model, ::open) as ModelState.Ready).folder
        Files.write(folder.resolve("a.onnx"), content["a.onnx"]!!.copyOf().also { it[0] = 7 })
        assertTrue(store.state(model) is ModelState.Ready)
        assertEquals(ModelGap.CORRUPTED, gap(store.verify(model)))
        Files.write(folder.resolve("a.onnx"), ByteArray(3))
        assertEquals(ModelGap.CORRUPTED, gap(store.state(model)))
        assertTrue(store.install(model, ::open) is ModelState.Ready)
    }

    @Test fun `nome malicioso e recusado`() {
        for (name in listOf("../fora", "/etc/x", "a/b", "..", ".novo-x", "", "a\\b", "a\u0000b")) {
            assertThrows(name, IllegalArgumentException::class.java) { store.install(model(mapOf(name to ByteArray(1)))) { ByteArrayInputStream(ByteArray(1)) } }
        }
        assertThrows(IllegalArgumentException::class.java) { store.state(model.copy(version = "../../x")) }
    }

    @Test fun `RAM e processador incompativeis nem comecam`() {
        var opened = 0
        assertEquals(ModelGap.NOT_ENOUGH_RAM, gap(store.install(model(content, ram = 6_000)) { opened++; open(it) }))
        assertEquals(ModelGap.UNSUPPORTED_ABI, gap(store.install(model(content, abis = setOf("x86_64"))) { opened++; open(it) }))
        assertEquals(0, opened)
    }

    @Test fun `limpeza apaga sobras e versoes antigas e recupera troca interrompida`() {
        val two = model(content, "2")
        store.install(model, ::open)
        store.install(two, ::open)
        Files.createDirectories(root.resolve(".novo-rapido@3/sub"))
        assertEquals(2, store.clean(listOf(two)))
        assertEquals(listOf("rapido@2"), names())
        Files.move(root.resolve("rapido@2"), root.resolve(".antigo-rapido@2"))
        store.clean(listOf(two))
        assertTrue(store.verify(two) is ModelState.Ready)
    }

    @Test fun `atalho no lugar de arquivo nao e aceito`() {
        val folder = (store.install(model, ::open) as ModelState.Ready).folder
        val outside = tmp.newFile("fora").toPath().also { Files.write(it, content["a.onnx"]!!) }
        Files.delete(folder.resolve("a.onnx"))
        Files.createSymbolicLink(folder.resolve("a.onnx"), outside)
        assertEquals(ModelGap.CORRUPTED, gap(store.state(model)))
        store.remove(model)
        assertTrue(Files.exists(outside))
    }
}
