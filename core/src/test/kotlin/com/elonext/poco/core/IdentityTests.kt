package com.elonext.poco.core

import com.elonext.poco.core.contracts.*
import com.elonext.poco.core.device.DeviceDetector
import com.elonext.poco.core.device.SocDetector
import com.elonext.poco.core.diagnostics.DiagnosticEngine
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.validation.ValidationEngine
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DeviceDetectorTest {
    private val detector = DeviceDetector(SimCatalog.catalog)
    private fun assertNoName(p: DeviceProfile) { assertNull(p.commercialName.value); assertNull(p.catalogId) }

    @Test fun `codigo do modelo resolve nome exato, regiao e familia`() {
        val p = detector.detect(Builds.f5)
        assertEquals(MatchKind.EXACT, p.match)
        assertEquals("POCO F5", p.commercialName.value)
        assertEquals("GLOBAL", p.region.value)
        assertEquals(PocoFamily.F, p.family.value)
        assertEquals(Confidence.HIGH, p.commercialName.confidence)
        assertEquals(FactState.REPORTED, p.commercialName.state)
    }

    @Test fun `caixa e espacos nao mudam a identidade`() =
        assertEquals("POCO F5", detector.detect(Builds.f5.copy(model = " 23049pcd8g ", device = "MARBLE")).commercialName.value)

    @Test fun `codename compartilhado sem codigo conhecido fica ambiguo e sem nome`() {
        val p = detector.detect(Builds.c3.copy(model = "ZZZ999"))
        assertEquals(MatchKind.AMBIGUOUS, p.match)
        assertNoName(p)
        assertEquals(setOf("POCO C3", "POCO C31"), p.candidates.toSet())
        assertEquals(PocoFamily.C, p.family.value)
    }

    @Test fun `codename compartilhado com codigo conhecido separa C3 de C31`() {
        assertEquals("POCO C3", detector.detect(Builds.c3).commercialName.value)
        assertEquals("POCO C31", detector.detect(Builds.c3.copy(model = "211033MI")).commercialName.value)
    }

    @Test fun `M5 nao vira M5s e X3 nao vira X3 NFC`() {
        assertEquals("POCO M5", detector.detect(Builds.m5).commercialName.value)
        assertEquals("POCO M5s", detector.detect(Builds.m5.copy(model = "2207117BPG", device = "rosemary")).commercialName.value)
        assertEquals("POCO X3 NFC", detector.detect(Builds.f5.copy(model = "M2007J20CG", device = "surya")).commercialName.value)
        assertEquals("POCO X3", detector.detect(Builds.f5.copy(model = "M2007J20CI", device = "karna")).commercialName.value)
    }

    @Test fun `codename unico com codigo novo nunca e exato nem homologado`() {
        val p = detector.detect(Builds.f5.copy(model = "23049PCD8X"))
        assertEquals(MatchKind.CODENAME_ONLY, p.match)
        assertEquals("POCO F5", p.commercialName.value)
        assertTrue(p.commercialName.confidence < Confidence.HIGH)
        assertEquals(Homologation.NOT_HOMOLOGATED, p.homologation)
    }

    @Test fun `irmao Redmi nao e POCO, nem pelo modelo nem pelo codename`() {
        for (b in listOf(
            Builds.f5.copy(brand = "Redmi", model = "23049RAD8C"),
            Builds.f5.copy(brand = "Redmi", model = "OUTRO-CODIGO"),
        )) {
            val p = detector.detect(b)
            assertEquals(MatchKind.SIBLING_OF_POCO, p.match)
            assertEquals(false, p.isPoco); assertNoName(p)
            assertTrue("POCO F5" in p.candidates)
        }
    }

    @Test fun `ROM que grava o nome comercial em MODEL desempata codename compartilhado sem virar exato`() {
        val p = detector.detect(Builds.c3.copy(model = "POCO C31"))
        assertEquals(MatchKind.CODENAME_ONLY, p.match)
        assertEquals("POCO C31", p.commercialName.value)
    }

    @Test fun `MODEL e DEVICE de aparelhos diferentes geram contradicao, confianca baixa e nenhuma homologacao`() {
        val p = detector.detect(Builds.f5.copy(device = "rock"))
        assertTrue(RomSignal.IDENTITY_CONTRADICTION in p.romSignals)
        assertEquals(Confidence.LOW, p.commercialName.confidence)
        assertEquals(Homologation.NOT_HOMOLOGATED, p.homologation)
    }

    @Test fun `modelo POCO em marca alheia e contradicao`() {
        val p = detector.detect(Builds.f5.copy(brand = "samsung", manufacturer = "samsung"))
        assertTrue(RomSignal.IDENTITY_CONTRADICTION in p.romSignals)
        assertEquals(Homologation.NOT_HOMOLOGATED, p.homologation)
    }

    @Test fun `aparelho de outra marca nao e POCO`() {
        val p = detector.detect(BuildInfo(brand = "samsung", manufacturer = "samsung", model = "SM-S911B", device = "dm1q", sdkInt = 34))
        assertEquals(MatchKind.NOT_POCO, p.match); assertEquals(false, p.isPoco); assertNoName(p)
    }

    @Test fun `sinais de ROM alternativa sao observados um a um`() {
        fun signals(f: BuildInfo.() -> BuildInfo) = detector.detect(Builds.f5.f()).romSignals
        assertEquals(emptyList<RomSignal>(), signals { this })
        assertTrue(RomSignal.TEST_KEYS in signals { copy(tags = "test-keys") })
        assertTrue(RomSignal.NON_USER_BUILD in signals { copy(type = "userdebug") })
        assertTrue(RomSignal.FINGERPRINT_MISMATCH in signals { copy(fingerprint = "google/husky/husky:15/x/y:user/release-keys") })
        assertTrue(RomSignal.OEM_LAYER_MISSING in signals { copy(properties = emptyMap(), incremental = "1234567") })
        assertTrue(RomSignal.CUSTOM_ROM_MARKER in signals { copy(display = "lineage_marble-userdebug 15") })
    }

    @Test fun `nenhum texto do engine declara ROM autentica ou oficial`() {
        val texts = RomSignal.entries.map { it.name } + ErrorCode.entries.flatMap { listOf(it.message, it.action) } + detector.detect(Builds.f5).toString()
        assertTrue(texts.none { Regex("aut[eê]ntic[ao]|genuin|rom oficial", RegexOption.IGNORE_CASE).containsMatchIn(it) })
    }

    @Test fun `lixo, vazio, unicode, controle e textos enormes nunca lancam nem viram POCO exato`() {
        val odd = listOf("", " ", "\u0000\u0007", "POCO", "ＰＯＣＯ Ｆ５", "😀".repeat(50), "a".repeat(200_000), "\uD800", "../../etc", "poco\nf5", "%s%n", "null", "unknown", "\u202EPOCO F5")
        val rnd = Random(7)
        repeat(400) {
            fun p() = odd[rnd.nextInt(odd.size)]
            val d = detector.detect(BuildInfo(brand = p(), manufacturer = p(), model = p(), device = p(), product = p(), tags = p(), type = p(), fingerprint = p(), display = p(), incremental = p(), sdkInt = rnd.nextInt()))
            assertNotEquals(MatchKind.EXACT, d.match)
            assertEquals(Homologation.NOT_HOMOLOGATED, d.homologation)
            assertTrue(d.commercialName.confidence <= Confidence.LOW)
        }
    }

    @Test fun `BuildInfo vazio fica totalmente desconhecido`() {
        val p = detector.detect(BuildInfo())
        assertEquals(MatchKind.NOT_READ, p.match); assertNull(p.isPoco)
        listOf(p.brand, p.manufacturer, p.modelCode, p.codename, p.commercialName, p.region).forEach { assertEquals(FactState.UNKNOWN, it.state) }
    }

    @Test fun `mesmo codigo para dois nomes so resolve quando o codename desempata`() {
        val doc = SimCatalog.document.let { d -> d.copy(devices = d.devices + d.devices[1].copy(id = "gemeo", name = "POCO M5 Gêmeo", codename = "stone")) }
        val two = DeviceDetector(com.elonext.poco.core.catalog.PocoCatalog(doc))
        assertEquals("POCO M5", two.detect(Builds.m5).commercialName.value)
        assertEquals("POCO M5 Gêmeo", two.detect(Builds.m5.copy(device = "stone")).commercialName.value)
        assertNotEquals(MatchKind.EXACT, two.detect(Builds.m5.copy(device = "outro")).match)
    }
}

class SocDetectorTest {
    private val detector = SocDetector(SimCatalog.catalog)
    private fun of(soc: String?, f: BuildInfo.() -> BuildInfo = { this }) =
        detector.detect(Builds.f5.copy(socModel = soc, hardware = "", board = "", properties = emptyMap()).f(), null)

    @Test fun `variantes comerciais do codigo chegam ao mesmo SoC`() {
        for ((code, id) in listOf("SM8550" to "sm8550", "SM8550-AB" to "sm8550", "sm8550p" to "sm8550", "MT6833V/ZA" to "mt6833", "MT6833P" to "mt6833", "MT6789V/CD" to "mt6789")) {
            val p = of(code)
            assertEquals(code, id, p.catalogId); assertEquals(FactState.DETECTED, p.code.state); assertEquals(code, p.code.value)
        }
    }

    @Test fun `plataforma da placa serve de alternativa com confianca menor`() {
        val p = of(null) { copy(properties = mapOf(PublicProperty.BOARD_PLATFORM to "kalama")) }
        assertEquals("sm8550", p.catalogId)
        assertEquals(PublicProperty.BOARD_PLATFORM, p.code.source)
        assertTrue(p.name.confidence < Confidence.HIGH)
    }

    @Test fun `SoC desconhecido e conservador mesmo com fabricante conhecido`() {
        for ((maker, vendor) in listOf("QTI" to SocVendor.QUALCOMM, "Qualcomm" to SocVendor.QUALCOMM, "Mediatek" to SocVendor.MEDIATEK, "Unisoc" to SocVendor.OTHER)) {
            val p = of("SM9999") { copy(socManufacturer = maker) }
            assertFalse(p.recognized)
            assertEquals(vendor, p.vendor.value); assertEquals("SM9999", p.code.value)
            listOf(p.name, p.family, p.generation, p.isa, p.announcedGpu, p.announcedNpu).forEach { assertNull(it.value) }
        }
    }

    @Test fun `sem nenhum dado o SoC e UNKNOWN`() {
        for (s in listOf(null, "", "unknown", "  ")) {
            val p = of(s) { copy(socManufacturer = s) }
            assertFalse(p.recognized); assertEquals(FactState.UNKNOWN, p.code.state); assertEquals(FactState.UNKNOWN, p.vendor.state)
        }
    }

    @Test fun `SOC_MODEL fora do catalogo prevalece sobre a plataforma compartilhada`() {
        // "taro" atende SM8450 e SM8475: a placa não pode renomear um chip que o sistema já identificou.
        val p = of("SM8475") { copy(properties = mapOf(PublicProperty.BOARD_PLATFORM to "taro")) }
        assertFalse("SM8475 foi identificado como ${p.name.value}", p.recognized)
        assertEquals("SM8475", p.code.value)
    }

    @Test fun `ficha do aparelho so e usada quando o sistema nao informa e fica REPORTED`() {
        val device = SimCatalog.catalog.device("f5")
        val p = detector.detect(BuildInfo(), device)
        assertEquals("sm7475", p.catalogId); assertEquals(FactState.REPORTED, p.code.state)
        assertFalse(detector.detect(BuildInfo(socModel = "SM9999"), device).recognized)
    }

    @Test fun `SoC lido diferente da ficha registra contradicao e o sistema prevalece`() {
        val p = detector.detect(Builds.f5.copy(socModel = "SM8550"), SimCatalog.catalog.device("f5"))
        assertEquals("sm8550", p.catalogId); assertNotNull(p.contradiction)
    }

    @Test fun `codigos hostis nao lancam`() {
        for (s in listOf("SM", "SM8", "MT", "\u0000", "x".repeat(100_000), "😀", "SM8550\nSM7475")) of(s)
        assertFalse(of("XSM8550").recognized)
    }
}

class FutureDeviceTest {
    @Test fun `POCO futuro funciona com perfil provisorio, sem homologacao e no maximo BALANCED`() = runBlocking {
        val rig = Rig().apply { build = { Builds.future }; memory = { mem(23.0) } }
        val engine = rig.engine()
        val s = engine.initialize()
        assertEquals(MatchKind.UNREGISTERED_POCO, s.device.match)
        assertEquals("POCO F12 Ultra", s.device.commercialName.value)
        assertEquals(Confidence.LOW, s.device.commercialName.confidence)
        assertEquals(Homologation.NOT_HOMOLOGATED, s.device.homologation)
        assertTrue(s.configuration.profile <= PerformanceProfile.BALANCED)
        assertTrue(DiagnosticEngine.report(s).findings.any { it.code == ErrorCode.DEVICE_UNREGISTERED.code })
        assertEquals(emptyList<Any>(), ValidationEngine.validate(s, engine.catalog).failures)
    }

    @Test fun `POCO futuro sem nome declarado nao recebe nome`() {
        val p = DeviceDetector(SimCatalog.catalog).detect(Builds.future.copy(properties = emptyMap()))
        assertEquals(MatchKind.UNREGISTERED_POCO, p.match); assertNull(p.commercialName.value); assertNull(p.family.value)
    }
}
