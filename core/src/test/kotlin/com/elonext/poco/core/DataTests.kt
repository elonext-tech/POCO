package com.elonext.poco.core

import com.elonext.poco.core.capabilities.*
import com.elonext.poco.core.catalog.*
import com.elonext.poco.core.contracts.*
import com.elonext.poco.core.device.DeviceDetector
import com.elonext.poco.core.device.SocDetector
import java.io.File
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

class CapabilityRegistryTest {
    private fun cap(id: String, evidence: String) = Capability(id, id, CapabilityCategory.SYSTEM, FactState.DETECTED, "sim", evidence = evidence)

    @Test fun `publicacao e atomica sob escrita e leitura concorrentes`() {
        val reg = InMemoryCapabilityRegistry(); val stop = AtomicBoolean(); val torn = AtomicBoolean()
        val readers = List(3) { thread { var last = 0L; while (!stop.get()) { val s = reg.current
            if (s.revision < last || s.items.values.map { it.evidence }.toSet().size > 1 || (s.revision > 0 && s.items.size != 20)) torn.set(true); last = s.revision } } }
        val writers = List(4) { w -> thread { repeat(300) { i -> reg.publish(List(20) { cap("c.$it", "$w-$i") }) } } }
        writers.forEach { it.join() }; stop.set(true); readers.forEach { it.join() }
        assertFalse("leitor viu publicação parcial", torn.get()); assertEquals(1200L, reg.current.revision)
    }

    @Test fun `snapshot antigo e imutavel e a colecao de origem nao vaza`() {
        val reg = InMemoryCapabilityRegistry(); val src = mutableListOf(cap("a", "1")); val old = reg.publish(src)
        src += cap("b", "1"); reg.publish(listOf(cap("a", "2")))
        assertEquals("1", old["a"]!!.evidence); assertEquals(1, old.items.size); assertNull(reg.current["b"])
    }

    @Test fun `duplicados e outro schema sao recusados sem alterar o estado`() {
        val reg = InMemoryCapabilityRegistry(); reg.publish(listOf(cap("a", "1"))); val before = reg.current
        assertThrows(IllegalArgumentException::class.java) { reg.publish(listOf(cap("x", "1"), cap("x", "2"))) }
        assertThrows(IllegalArgumentException::class.java) { reg.restore(CapabilitySnapshot(schemaVersion = 2)) }
        assertSame(before, reg.current)
        reg.restore(CapabilitySnapshot(items = mapOf("z" to cap("z", "1")))); assertTrue(reg.current.revision > before.revision); assertNull(reg.current["a"])
    }

    @Test fun `somente DETECTED e VERIFIED sao utilizaveis e ausente e UNKNOWN`() {
        for (s in FactState.entries) assertEquals(s == FactState.DETECTED || s == FactState.VERIFIED, Capability("a", "a", CapabilityCategory.CPU, s, "s", evidence = "e").usable)
        assertEquals(FactState.UNKNOWN, CapabilitySnapshot().state("nada")); assertFalse(CapabilitySnapshot().usable("nada"))
    }

    @Test fun `capacidade invalida e recusada`() {
        for (id in listOf("", "Maiúscula", "a b", ".a", "a..b", "a\n")) assertThrows(id, IllegalArgumentException::class.java) { cap(id, "") }
        assertThrows(IllegalArgumentException::class.java) { Capability("a", "a", CapabilityCategory.CPU, FactState.VERIFIED, "s") }
        assertThrows(IllegalArgumentException::class.java) { Capability("a", "a", CapabilityCategory.CPU, FactState.BLOCKED, "s", Confidence.HIGH) }
    }

    @Test fun `slug sempre produz identificador valido`() { for (t in listOf("", "😀", "QNN HTP/V73", "--", "ÇÃO", "a_b")) cap("npu.backend." + CapabilityMapper.slug(t), "") }
}

class SchemaMigrationsTest {
    private fun doc(s: String) = Json.parseToJsonElement(s).jsonObject
    private val chain = SchemaMigrations(3, mapOf(
        1 to { d -> JsonObject(d - "nome" + ("name" to d.getValue("nome"))) },
        2 to { d -> JsonObject(d + ("size" to JsonPrimitive(d.getValue("name").jsonPrimitive.content.length))) },
    ))

    @Test fun `cadeia sintetica v1 ate v3 na ordem`() {
        assertEquals(doc("""{"schemaVersion":3,"name":"abc","size":3}"""), chain.migrate(doc("""{"schemaVersion":1,"nome":"abc"}""")))
        assertEquals(doc("""{"schemaVersion":3,"name":"abc","size":3}"""), chain.migrate(doc("""{"schemaVersion":2,"name":"abc"}""")))
    }

    @Test fun `versao atual passa intacta e futura, ausente ou sem caminho e recusada`() {
        val current = doc("""{"schemaVersion":3,"x":1}"""); assertEquals(current, chain.migrate(current))
        for (bad in listOf("""{"schemaVersion":4}""", """{}""", """{"schemaVersion":0}""", """{"schemaVersion":-1}""", """{"schemaVersion":"x"}""", """{"schemaVersion":null}""", """{"schemaVersion":99999999999}""", """{"schemaVersion":[1]}"""))
            assertThrows(bad, IllegalArgumentException::class.java) { chain.migrate(doc(bad)) }
    }
}

class SnapshotCodecTest {
    private val snapshot = runBlocking { Rig().engine().diagnose(true).ok() }
    private val text = SnapshotCodec.encode(snapshot)

    @Test fun `ida e volta preserva tudo`() = assertEquals(snapshot, SnapshotCodec.decode(text))

    @Test fun `conteudo invalido devolve null`() {
        for (t in listOf("", " ", "null", "[]", "1", "\"x\"", "{", "{}", "\u0000", """{"schemaVersion":1}""", text.dropLast(1), text + "x", text.replaceFirst("\"schemaVersion\":1", "\"schemaVersion\":2"), text.replaceFirst("{", "{\"intruso\":1,"), "x".repeat(2_000_000)))
            assertNull(t.take(40), SnapshotCodec.decode(t))
    }

    @Test fun `toda truncagem devolve null`() { for (i in 0 until text.length step 97) assertNull(SnapshotCodec.decode(text.substring(0, i))) }

    @Test fun `mutacoes aleatorias nunca lancam`() {
        val rnd = Random(20260110); val alphabet = "{}[]\",:0129-eE.truefalsnl\\u\u0000 ABC"
        repeat(1_500) { n ->
            val sb = StringBuilder(text)
            repeat(1 + rnd.nextInt(3)) {
                val i = rnd.nextInt(sb.length)
                when (rnd.nextInt(3)) { 0 -> sb.setCharAt(i, alphabet[rnd.nextInt(alphabet.length)]); 1 -> sb.deleteCharAt(i); else -> sb.insert(i, alphabet[rnd.nextInt(alphabet.length)]) }
            }
            try { SnapshotCodec.decode(sb.toString())?.let { assertEquals(1, it.schemaVersion); SnapshotCodec.encode(it) } }
            catch (t: Throwable) { throw AssertionError("mutação $n escapou: $t", t) }
        }
    }

    @Test fun `objetos aninhados em profundidade devolvem null sem estourar a pilha`() = assertNull(SnapshotCodec.decode("{\"a\":".repeat(150_000)))

    @Test fun `listas aninhadas em profundidade devolvem null sem estourar a pilha`() = runBlocking(kotlinx.coroutines.Dispatchers.IO) {
        for (t in listOf("[".repeat(900_000), "[".repeat(400_000) + "]".repeat(400_000), "{\"schemaVersion\":" + "[".repeat(900_000), "{\"schemaVersion\":1,\"a\":" + "[".repeat(400_000) + "]".repeat(400_000) + "}", "[{\"a\":".repeat(150_000)))
            assertNull(t.take(24), SnapshotCodec.decode(t))
    }
}

class CatalogTest {
    private fun code(body: String) = CatalogParser.parse(body.toByteArray()).errorOrNull()?.code
    private fun refused(d: CatalogDocument) = assertEquals(ErrorCode.CATALOG_CORRUPTED, code(SimCatalog.encode(d)))
    private val doc = SimCatalog.document

    @Test fun `catalogo integro carrega e checksum aceita formato sha256sum`() {
        val sha = CatalogParser.sha256(SimCatalog.text.toByteArray())
        for (s in listOf(sha, sha.uppercase(), "$sha  poco-catalog.json\n")) assertTrue(CatalogParser.load(SimCatalog.source(sha = s)) is Outcome.Ok)
    }

    @Test fun `sha divergente, vazio ou leitura com falha e recusado`() {
        for (s in listOf("", "0".repeat(64), "abc")) assertEquals(ErrorCode.CATALOG_CORRUPTED, CatalogParser.load(SimCatalog.source(sha = s)).errorOrNull()?.code)
        val broken = object : CatalogSource { override fun readCatalog(): ByteArray = throw IOException("sim"); override fun readChecksum() = "" }
        assertEquals(ErrorCode.CATALOG_CORRUPTED, CatalogParser.load(broken).errorOrNull()?.code)
    }

    @Test fun `texto corrompido, chave desconhecida, tamanho e schema`() {
        val t = SimCatalog.text
        for (b in listOf("", "{", "null", "[]", t.dropLast(5), t.replaceFirst("{", "{\"script\":\"x\","), t.replaceFirst("\"QUALCOMM\"", "\"INTEL\""), t + " ".repeat(CatalogParser.MAX_BYTES))) assertEquals(ErrorCode.CATALOG_CORRUPTED, code(b))
        assertEquals(ErrorCode.CATALOG_SCHEMA_UNSUPPORTED, code(SimCatalog.encode(doc.copy(schemaVersion = 2))))
    }

    @Test fun `UTF-8 invalido e recusado`() {
        val bytes = SimCatalog.text.toByteArray(); bytes[SimCatalog.text.indexOf("POCO F5")] = 0xFF.toByte()
        assertEquals(ErrorCode.CATALOG_CORRUPTED, CatalogParser.parse(bytes).errorOrNull()?.code)
    }

    @Test fun `referencias, duplicatas e valores invalidos sao recusados`() {
        val d = doc.devices.first(); val s = doc.socs.first()
        fun dev(x: CatalogDevice) = refused(doc.copy(devices = listOf(x) + doc.devices.drop(1)))
        dev(d.copy(soc = "nao-existe")); dev(d.copy(socConfidence = null)); dev(d.copy(sources = emptyList())); dev(d.copy(sources = listOf("fantasma")))
        dev(d.copy(models = emptyList())); dev(d.copy(ramGb = listOf(0))); dev(d.copy(ramGb = listOf(1000))); dev(d.copy(name = "x".repeat(201))); dev(d.copy(codename = " ")); dev(d.copy(id = "m5"))
        refused(doc.copy(devices = emptyList())); refused(doc.copy(socs = doc.socs + s)); refused(doc.copy(socs = listOf(s.copy(sources = listOf("fantasma"))) + doc.socs.drop(1)))
        for (v in listOf("", "1", "2026.1.1.1", "v2026.01.01.1")) refused(doc.copy(catalogVersion = v))
    }

    @Test fun `caracteres de controle sao recusados nos nomes e codigos`() {
        val d = doc.devices.first()
        for (c in listOf("\u0000", "\n", "\u001b", "\u0085")) {
            refused(doc.copy(devices = listOf(d.copy(name = "POCO$c")))); refused(doc.copy(devices = listOf(d.copy(codename = "a$c"))))
            refused(doc.copy(devices = listOf(d.copy(models = listOf(CatalogModel("A$c", "GLOBAL", "POCO"))))))
        }
    }

    @Test fun `caracteres de controle sao recusados tambem em GPU, NPU, codigos de SoC, regiao e irmaos`() {
        val d = doc.devices.first(); val s = doc.socs.first(); val bad = "x\u001b[2J"
        val accepted = listOf(
            "gpu" to doc.copy(socs = listOf(s.copy(gpu = bad)) + doc.socs.drop(1)), "npu" to doc.copy(socs = listOf(s.copy(npu = bad)) + doc.socs.drop(1)),
            "codes" to doc.copy(socs = listOf(s.copy(codes = listOf(bad))) + doc.socs.drop(1)), "region" to doc.copy(devices = listOf(d.copy(models = listOf(CatalogModel("A1", bad, "POCO"))))),
            "sibling" to doc.copy(devices = listOf(d.copy(siblings = listOf(Sibling("Redmi", bad, "marble", "B2"))))),
        ).filter { code(SimCatalog.encode(it.second)) == null }.map { it.first }
        assertEquals("campos aceitos com controle", emptyList<String>(), accepted)
    }

    @Test fun `aninhamento profundo nunca vira StackOverflowError`() {
        for (b in listOf("[".repeat(400_000), "{\"a\":".repeat(190_000), "{\"schemaVersion\":" + "[".repeat(400_000), "{\"schemaVersion\":1,\"devices\":" + "[".repeat(400_000), "{\"schemaVersion\":1,\"sources\":[" + "{\"id\":".repeat(100_000)))
            assertEquals(ErrorCode.CATALOG_CORRUPTED, code(b))
    }

    @Test fun `mutacoes aleatorias do catalogo nunca lancam`() {
        val rnd = Random(3); val bytes = SimCatalog.text.toByteArray()
        repeat(1_500) { val c = bytes.copyOf(); repeat(1 + rnd.nextInt(4)) { c[rnd.nextInt(c.size)] = rnd.nextInt(256).toByte() }; CatalogParser.parse(c) }
    }
}

class SignedCatalogUpdateTest {
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
    private val pair = keys.generateKeyPair()
    private val verifier = CatalogUpdateVerifier(pair.public)
    private fun sign(body: ByteArray, key: PrivateKey = pair.private) = SignedCatalogUpdate(body, Signature.getInstance("SHA256withECDSA").run { initSign(key); update(body); sign() })
    private fun at(version: String) = SimCatalog.encode(SimCatalog.document.copy(catalogVersion = version)).toByteArray()
    private fun rejected(u: SignedCatalogUpdate) = assertEquals(ErrorCode.CATALOG_SIGNATURE_REJECTED, verifier.verify(u, SimCatalog.catalog).errorOrNull()?.code)

    @Test fun `atualizacao mais nova e assinada e aceita, com comparacao numerica`() {
        for (v in listOf("2026.01.10.2", "2026.01.10.10", "2026.02.01.1", "2027.01.01.1")) assertEquals(v, verifier.verify(sign(at(v)), SimCatalog.catalog).valueOrNull()?.version)
        val ten = CatalogParser.parse(at("2026.01.10.10")).ok()
        assertNotNull(verifier.verify(sign(at("2026.01.10.9")), ten).errorOrNull())
    }

    @Test fun `versao igual ou antiga e recusada`() { for (v in listOf("2026.01.10.1", "2026.01.09.9", "2025.12.31.99")) rejected(sign(at(v))) }

    @Test fun `conteudo alterado, chave errada e assinatura lixo sao recusados`() {
        val u = sign(at("2027.01.01.1"))
        rejected(SignedCatalogUpdate(u.payload.copyOf().also { it[50] = (it[50] + 1).toByte() }, u.signature))
        rejected(sign(at("2027.01.01.1"), keys.generateKeyPair().private))
        for (s in listOf(ByteArray(0), ByteArray(64), ByteArray(72) { 0x30 }, u.signature.copyOf(10))) rejected(SignedCatalogUpdate(u.payload, s))
        rejected(sign(ByteArray(CatalogParser.MAX_BYTES + 1)))
    }

    @Test fun `conteudo assinado continua sendo apenas dado validado`() {
        for (b in listOf("#!/bin/sh\nexit 0", "{\"type\":\"java.lang.Runtime\"}", SimCatalog.text.replaceFirst("{", "{\"type\":\"kotlin.Any\","))) assertEquals(ErrorCode.CATALOG_CORRUPTED, verifier.verify(sign(b.toByteArray()), SimCatalog.catalog).errorOrNull()?.code)
        val odd = "\${jndi:ldap://x} <script>"
        val c = verifier.verify(sign(SimCatalog.encode(SimCatalog.document.copy(catalogVersion = "2027.01.01.1", devices = listOf(SimCatalog.document.devices[1].copy(name = odd)))).toByteArray()), SimCatalog.catalog).ok()
        assertEquals(odd, c.device("m5")!!.name)
    }
}

/** Catálogo REAL: lido como JSON cru, sem usar o índice do engine para montar a expectativa. */
object RealCatalog {
    private val dir = File(System.getProperty("poco.catalog.dir") ?: "/home/user/POCO/catalog/poco")
    val file = File(dir, "poco-catalog.json"); val sha = File(dir, "poco-catalog.sha256")
    val present = file.isFile && sha.isFile
    val catalog: PocoCatalog by lazy { CatalogParser.load(object : CatalogSource { override fun readCatalog() = file.readBytes(); override fun readChecksum() = sha.readText() }).ok() }
    val devices: List<JsonObject> by lazy { Json.parseToJsonElement(file.readText()).jsonObject.getValue("devices").jsonArray.map { it.jsonObject } }
    fun JsonObject.text(k: String) = getValue(k).jsonPrimitive.content
    fun build(brand: String, model: String, codename: String) = Builds.f5.copy(brand = brand, model = model, device = codename, product = codename, board = codename, socModel = null, hardware = "", fingerprint = "")
}

@RunWith(Parameterized::class)
class RealCatalogModelTest(private val name: String, private val model: String, private val codename: String) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0} {1} {2}")
        fun data(): List<Array<String>> = if (!RealCatalog.present) listOf(arrayOf("AUSENTE", "", "")) else with(RealCatalog) {
            devices.flatMap { d -> d.getValue("models").jsonArray.map { arrayOf(d.text("name"), it.jsonObject.text("code"), d.text("codename")) } }
        }
    }

    @Test fun `codigo e codename resolvem o nome certo como EXACT`() {
        assumeTrue("catálogo real ainda não gerado", RealCatalog.present)
        val p = DeviceDetector(RealCatalog.catalog).detect(RealCatalog.build("POCO", model, codename))
        assertEquals(MatchKind.EXACT, p.match); assertEquals(name, p.commercialName.value); assertEquals(Confidence.HIGH, p.commercialName.confidence)
        assertFalse(RomSignal.IDENTITY_CONTRADICTION in p.romSignals); assertNotEquals(Homologation.PHYSICAL, p.homologation)
    }
}

class RealCatalogTest {
    @Test fun `codigo de SoC compartilhado respeita a ficha do aparelho e sem ficha nao vira nome`() {
        val catalog = RealCatalog.catalog; val detector = SocDetector(catalog); var shared = 0
        for (d in catalog.document.devices) {
            val soc = catalog.soc(d.soc) ?: continue
            for (code in soc.codes) {
                val build = RealCatalog.build("POCO", d.models.first().code, d.codename).copy(socModel = code)
                val p = detector.detect(build, d)
                assertEquals("${d.name} $code", soc.id, p.catalogId); assertNull("${d.name} $code", p.contradiction)
                if (catalog.socsByCode(code).size > 1) { shared++; val alone = detector.detect(build, null); assertNull(code, alone.name.value); assertEquals(code, alone.code.value) }
            }
        }
        assertTrue(shared > 0)
    }

    private fun detect(brand: String, model: String, codename: String) = DeviceDetector(RealCatalog.catalog).detect(RealCatalog.build(brand, model, codename))

    @Test fun `codename sem codigo - unico da nome, compartilhado fica ambiguo, sem marca POCO nao e POCO`() = with(RealCatalog) {
        assertTrue("catálogo real ausente", present)
        for ((codename, group) in devices.groupBy { it.text("codename").lowercase() }) {
            val p = detect("POCO", "SIMULADO-000", codename); val names = group.map { it.text("name") }
            if (names.size == 1) { assertEquals(codename, MatchKind.CODENAME_ONLY, p.match); assertEquals(names.single(), p.commercialName.value) }
            else { assertEquals(codename, MatchKind.AMBIGUOUS, p.match); assertNull(p.commercialName.value); assertEquals(names.toSet(), p.candidates.toSet()) }
            assertEquals(Homologation.NOT_HOMOLOGATED, p.homologation)
            assertEquals(codename, false, detect("Redmi", "SIMULADO-000", codename).isPoco)
        }
    }

    /** Há código real compartilhado (2511FPC34I: POCO X8 Pro e REDMI Turbo 5); nele a marca tem de desempatar. */
    @Test fun `todo irmao cadastrado nao e POCO e nao recebe nome POCO`() = with(RealCatalog) {
        assertTrue("catálogo real ausente", present)
        val siblings = devices.flatMap { it["siblings"]?.jsonArray.orEmpty() }.map { it.jsonObject }
        assertTrue("catálogo sem irmãos", siblings.isNotEmpty())
        for (s in siblings) {
            val p = detect(s.text("brand"), s.text("model"), s.text("codename"))
            assertEquals(s.text("model"), MatchKind.SIBLING_OF_POCO, p.match); assertNull(p.commercialName.value); assertEquals(false, p.isPoco)
        }
    }

    /** Âncoras escritas à mão, independentes do arquivo: codename → nomes que devem existir. */
    @Test fun `nomes quase iguais continuam separados`() = with(RealCatalog) {
        assertTrue("catálogo real ausente", present)
        val byName = devices.groupBy({ it.text("name") }, { it.text("codename").lowercase() }).mapValues { it.value.toSet() }
        val expected = mapOf("POCO M5" to setOf("rock", "stone"), "POCO M7 Pro 5G" to setOf("beryl", "citrine"), "POCO X3" to setOf("karna"), "POCO X3 NFC" to setOf("surya"), "POCO C3" to setOf("angelicain"), "POCO C31" to setOf("angelicain"), "POCO C71" to setOf("serenity"), "POCO C81x" to setOf("serenity"))
        for ((n, codes) in expected) { assertNotNull("$n ausente", byName[n]); assertTrue("$n: ${byName[n]} fora de $codes", byName.getValue(n).all { it in codes }) }
        assertTrue(byName.getValue("POCO M5s").none { it in setOf("rock", "stone") })
        assertTrue("mais de um nome por codename serenity/angelicain", devices.filter { it.text("codename") == "angelicain" }.map { it.text("name") }.toSet().size >= 2)
    }

    /** Oráculo independente: a lista pública do Google Play guardada nas fontes, não o JSON gerado. */
    @Test fun `lista do Google Play - toda linha POCO resolve seu nome e nenhuma outra vira POCO`() = with(RealCatalog) {
        assertTrue("catálogo real ausente", present)
        val rows = File(file.parentFile, "sources/google-play-poco.csv").readLines().map { it.split(',').map(String::trim) }.filter { it.size == 4 && it[3].isNotEmpty() && !it[0].contains("brand", ignoreCase = true) }
        val (poco, others) = rows.partition { it[1].startsWith("poco", ignoreCase = true) }
        assertTrue(poco.size >= 20 && others.size >= 20)
        val wrong = poco.mapNotNull { (brand, name, codename, model) -> val p = detect(brand, model, codename)
            "$model/$codename: esperado $name, obtido ${p.match} ${p.commercialName.value}".takeUnless { _ -> p.match == MatchKind.EXACT && p.commercialName.value.equals(name, ignoreCase = true) } } +
            others.mapNotNull { (brand, name, codename, model) -> val p = detect(brand, model, codename); "$model/$codename ($name) virou POCO: ${p.commercialName.value}".takeIf { p.isPoco == true || p.commercialName.value != null } }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun `nenhuma entrada real declara homologacao fisica`() = with(RealCatalog) { assertTrue("catálogo real ausente", present); assertTrue(devices.none { it.text("homologation") == "PHYSICAL" }) }
}
