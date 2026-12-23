package com.elonext.poco.core

import com.elonext.poco.core.benchmark.BoundedBenchmark
import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.*
import com.elonext.poco.core.profiling.*
import org.junit.Assert.*
import org.junit.Test

private fun throwsIae(block: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { block() } }

class FactTest {
    @Test fun `estado sem informacao nao aceita valor nem confianca, e o contrario exige valor`() {
        for (s in FactState.entries) {
            if (s.carriesValue) throwsIae { Fact<String>(null, s) }
            else { throwsIae { Fact("x", s) }; throwsIae { Fact<String>(null, s, confidence = Confidence.LOW) } }
        }
    }
}

class CpuAnalyzerTest {
    @Test fun `so a intersecao das fontes e utilizavel e a divergencia fica registrada`() {
        val p = CpuAnalyzer.analyze(cpu().copy(libraryFeatures = setOf(CpuFeature.NEON, CpuFeature.DOTPROD), hwcapFeatures = setOf(CpuFeature.NEON, CpuFeature.I8MM)))
        assertEquals(setOf(CpuFeature.DOTPROD, CpuFeature.I8MM), p.contradictions)
        assertTrue(p.has(CpuFeature.NEON))
        for (f in p.contradictions) { assertFalse(p.has(f)); assertEquals(FactState.UNKNOWN, p.features[f]) }
        assertEquals(FactState.UNAVAILABLE, p.features[CpuFeature.SVE])
    }

    @Test fun `contradicao nao vira VERIFIED nem com relatorio de rotina`() {
        val r = cpu().copy(libraryFeatures = setOf(CpuFeature.DOTPROD), hwcapFeatures = emptySet())
        assertFalse(CpuAnalyzer.analyze(r, KernelReport("basic", setOf(CpuFeature.DOTPROD))).has(CpuFeature.DOTPROD))
    }

    @Test fun `sem nenhuma fonte tudo e UNKNOWN, nunca UNAVAILABLE`() {
        val p = CpuAnalyzer.analyze(cpu(features = null, cores = null))
        assertEquals(setOf(FactState.UNKNOWN), p.features.values.toSet())
        assertEquals(CpuFeature.entries.toSet(), p.features.keys)
        assertEquals("basic", p.activeKernel); assertNull(p.coresConfigured.value)
        assertEquals(FactState.BLOCKED, p.clusters.state)
    }

    @Test fun `rotina divergente vira ERROR e deixa de ser usada`() {
        val p = CpuAnalyzer.analyze(cpu(), KernelReport("dotprod", setOf(CpuFeature.NEON, CpuFeature.DOTPROD), setOf(CpuFeature.I8MM)))
        assertEquals(FactState.ERROR, p.features[CpuFeature.I8MM]); assertFalse(p.has(CpuFeature.I8MM))
        assertEquals(FactState.VERIFIED, p.features[CpuFeature.DOTPROD])
        assertEquals(FactState.DETECTED, p.features[CpuFeature.FP16])
    }

    @Test fun `rotina ativa nunca e uma que divergiu`() {
        val p = CpuAnalyzer.analyze(cpu(), KernelReport("i8mm", setOf(CpuFeature.NEON), setOf(CpuFeature.I8MM)))
        assertNotEquals("i8mm", p.activeKernel)
    }

    @Test fun `clusters agrupam por frequencia e valores invalidos somem`() {
        assertEquals(listOf(CpuCluster(4, 1_800_000), CpuCluster(4, 2_900_000)), CpuAnalyzer.analyze(cpu()).clusters.value)
        val p = CpuAnalyzer.analyze(cpu().copy(coresConfigured = 0, coresOnline = -1, pageSize = 0))
        listOf(p.coresConfigured, p.coresOnline, p.pageSize).forEach { assertEquals(FactState.UNKNOWN, it.state) }
    }
}

class GpuAnalyzerTest {
    private val soc = hardware().soc

    @Test fun `nome anunciado pelo catalogo fica REPORTED, renderer lido fica DETECTED`() {
        val a = GpuAnalyzer.analyze(announcedGpu, soc)
        assertEquals(GpuFamily.ADRENO, a.family.value); assertEquals(FactState.REPORTED, a.family.state); assertNotEquals(FactState.DETECTED, a.renderer.state)
        val d = GpuAnalyzer.analyze(verifiedGpu, soc)
        assertEquals(FactState.DETECTED, d.renderer.state); assertEquals("Adreno (TM) 725", d.renderer.value)
    }

    @Test fun `sem renderer e sem anuncio e UNKNOWN`() {
        val unknown = hardware(Builds.future).soc
        for (r in listOf(null, "", "  ")) assertEquals(FactState.UNKNOWN, GpuAnalyzer.analyze(announcedGpu.copy(renderer = r), unknown).family.state)
    }

    @Test fun `familias por renderer`() {
        val table = mapOf("Adreno (TM) 740" to GpuFamily.ADRENO, "Mali-G57 MC2" to GpuFamily.MALI, "Mali-G615-Immortalis MC11" to GpuFamily.IMMORTALIS,
            "Immortalis-G720" to GpuFamily.IMMORTALIS, "PowerVR Rogue GE8320" to GpuFamily.POWERVR, "Google SwiftShader" to GpuFamily.SOFTWARE,
            "llvmpipe (LLVM 15)" to GpuFamily.SOFTWARE, "Samsung Xclipse 940" to GpuFamily.XCLIPSE, "Coisa Nova 9000" to GpuFamily.OTHER)
        for ((r, f) in table) assertEquals(r, f, GpuAnalyzer.familyOf(r))
    }
}

class NeuralProfileTest {
    private val announced = Fact.reported("Hexagon", "catálogo", Confidence.HIGH)

    @Test fun `anuncio isolado nunca vira AVAILABLE`() {
        assertEquals(NeuralStatus.UNKNOWN, NeuralProfile(announced).status)
        assertEquals(NeuralStatus.UNKNOWN, NeuralProfile(announced, discoveryCompleted = true).status)
        assertEquals(NeuralStatus.UNKNOWN, NeuralProfile(Fact.unknown()).status)
        assertEquals(NeuralStatus.UNAVAILABLE, NeuralProfile(Fact.unknown(), discoveryCompleted = true).status)
    }

    @Test fun `referencia em CPU nunca conta como NPU`() {
        val ref = NeuralBackend("nnapi-reference", NeuralKind.REFERENCE_CPU, FactState.VERIFIED, setOf("dot-i8"))
        assertEquals(NeuralStatus.UNAVAILABLE, NeuralProfile(Fact.unknown(), listOf(ref), true).status)
        assertEquals(NeuralStatus.UNKNOWN, NeuralProfile(announced, listOf(ref), true).status)
        assertEquals(NeuralStatus.VERIFIED, NeuralProfile(announced, listOf(ref, npuVerified), true).status)
    }

    @Test fun `apenas acesso DETECTED e AVAILABLE, falha nao`() {
        assertEquals(NeuralStatus.AVAILABLE, NeuralProfile(announced, listOf(npuDetected), true).status)
        for (s in listOf(FactState.ERROR, FactState.BLOCKED, FactState.REPORTED, FactState.UNKNOWN))
            assertEquals(NeuralStatus.UNKNOWN, NeuralProfile(announced, listOf(NeuralBackend("x", NeuralKind.MEDIATEK, s)), true).status)
    }

    @Test fun `VERIFIED sem operacao e operacao sem VERIFIED sao recusados`() {
        throwsIae { NeuralBackend("x", NeuralKind.QUALCOMM, FactState.VERIFIED) }
        throwsIae { NeuralBackend("x", NeuralKind.QUALCOMM, FactState.DETECTED, setOf("dot-i8")) }
    }
}

class MemoryAnalyzerTest {
    @Test fun `capacidade comercial estimada a partir da memoria visivel realista`() {
        for ((visible, gb) in listOf(1.85 to 2, 2.75 to 3, 3.62 to 4, 5.45 to 6, 7.4 to 8, 11.1 to 12, 15.1 to 16)) {
            val p = MemoryAnalyzer.analyze(mem(visible))
            assertEquals("$visible GiB", gb, p.nominalGb.value); assertEquals(Confidence.LOW, p.nominalGb.confidence)
            assertEquals(gib(visible), p.physicalBytes.value)
        }
    }

    @Test fun `memoria anunciada em GB decimais vira a capacidade comercial`() {
        // ro.boot.ddr_size "8GB" é convertido pelo Android em 8 * 10^9 bytes.
        for (gb in listOf(2, 3, 4, 6, 8, 12, 16)) {
            for (bytes in listOf(gb * 1_000_000_000L, gb * GIB))
                assertEquals("$bytes bytes", gb, MemoryAnalyzer.analyze(mem(gb * 0.92).copy(advertisedBytes = bytes)).nominalGb.value)
        }
    }

    @Test fun `advertisedMem igual ao total (sem ddr_size) tambem vira capacidade comercial`() =
        assertEquals(8, MemoryAnalyzer.analyze(mem(7.4).copy(advertisedBytes = gib(7.4))).nominalGb.value)

    @Test fun `swap e expansao virtual nunca somam na memoria fisica nem no nivel`() {
        val plain = MemoryAnalyzer.analyze(mem(3.62))
        val ext = MemoryAnalyzer.analyze(mem(3.62).copy(swapTotalBytes = 8 * GIB, extensionEnabled = true))
        assertEquals(plain.physicalBytes, ext.physicalBytes); assertEquals(plain.nominalGb, ext.nominalGb); assertEquals(plain.tier, ext.tier)
        assertEquals(8 * GIB, ext.swapBytes.value); assertEquals(true, ext.virtualExtension.value)
        assertEquals(decide(hardware(memory = mem(3.62))).profile, decide(hardware(memory = mem(3.62).copy(swapTotalBytes = 8 * GIB, extensionEnabled = true))).profile)
    }

    @Test fun `niveis por memoria fisica`() {
        for ((g, t) in listOf(1.85 to MemoryTier.ENTRY, 3.62 to MemoryTier.ENTRY, 5.45 to MemoryTier.MID, 7.4 to MemoryTier.MID, 11.1 to MemoryTier.HIGH, 15.1 to MemoryTier.FLAGSHIP))
            assertEquals(t, MemoryAnalyzer.analyze(mem(g)).tier)
        assertEquals(MemoryTier.ENTRY, MemoryAnalyzer.analyze(mem(7.4).copy(lowRamDevice = true)).tier)
        assertEquals(MemoryTier.UNKNOWN, MemoryAnalyzer.analyze(mem(null)).tier)
    }

    @Test fun `pressao de memoria`() {
        val t = 200 * MIB
        fun p(a: Long?, low: Boolean?) = MemoryAnalyzer.pressure(a, t, low)
        assertEquals(MemoryPressure.CRITICAL, p(50 * MIB, true)); assertEquals(MemoryPressure.LOW, p(150 * MIB, true)); assertEquals(MemoryPressure.LOW, p(null, true))
        assertEquals(MemoryPressure.LOW, p(150 * MIB, false)); assertEquals(MemoryPressure.MODERATE, p(300 * MIB, false)); assertEquals(MemoryPressure.NORMAL, p(3 * GIB, false))
        assertEquals(MemoryPressure.UNKNOWN, p(null, null)); assertEquals(MemoryPressure.UNKNOWN, MemoryAnalyzer.pressure(1, null, false))
    }

    @Test fun `leituras invalidas viram UNKNOWN`() {
        val p = MemoryAnalyzer.analyze(MemoryReading(0, -1, 0, null, advertisedBytes = 0, swapTotalBytes = -1))
        listOf(p.physicalBytes, p.nominalGb, p.availableBytes, p.lowThresholdBytes, p.swapBytes).forEach { assertEquals(FactState.UNKNOWN, it.state) }
    }
}

class StorageAnalyzerTest {
    private fun admit(r: StorageReading, bytes: Long) = StorageAnalyzer.admit(StorageAnalyzer.analyze(r), bytes)

    @Test fun `reserva do sistema nunca e oferecida`() {
        val exact = disk(free = 1.0)
        assertEquals(StorageAnalyzer.Admission.FITS, admit(exact, GIB - StorageAnalyzer.RESERVE_BYTES))
        assertEquals(StorageAnalyzer.Admission.INSUFFICIENT, admit(exact, GIB - StorageAnalyzer.RESERVE_BYTES + 1))
        assertEquals(StorageAnalyzer.Admission.INSUFFICIENT, admit(disk(free = 0.1), 0))
        assertEquals(StorageAnalyzer.Admission.INSUFFICIENT, admit(disk(free = 0.0), 0))
    }

    @Test fun `tamanhos extremos nao estouram`() {
        assertEquals(StorageAnalyzer.Admission.INSUFFICIENT, admit(disk(), Long.MAX_VALUE))
        assertEquals(StorageAnalyzer.Admission.FITS, admit(disk().copy(freeBytes = Long.MAX_VALUE, allocatableBytes = null), GIB))
        throwsIae { admit(disk(), -1) }
    }

    @Test fun `sem escrita ou sem informacao nunca cabe`() {
        assertEquals(StorageAnalyzer.Admission.NOT_WRITABLE, admit(disk(writable = false), 1))
        assertEquals(StorageAnalyzer.Admission.UNKNOWN, admit(disk(free = null), 1))
        assertEquals(StorageAnalyzer.Admission.UNKNOWN, admit(disk().copy(freeBytes = -1, allocatableBytes = -5), 1))
    }

    @Test fun `usa o menor entre livre e alocavel`() =
        assertEquals(gib(2.0), StorageAnalyzer.analyze(disk().copy(freeBytes = gib(2.0), allocatableBytes = gib(9.0))).usableBytes.value)
}

class AndroidAnalyzerTest {
    private fun at(api: Int) = AndroidAnalyzer.analyze(BuildInfo(sdkInt = api, release = "x"), true)

    @Test fun `matriz de recursos da API 26 a 37`() {
        // Níveis conferidos na documentação do Android, escritos à mão (não derivados do enum).
        val since = mapOf(AndroidFeature.THERMAL_STATUS to 29, AndroidFeature.THERMAL_HEADROOM to 30, AndroidFeature.NNAPI_DEVICE_SELECTION to 29,
            AndroidFeature.PROCESS_EXIT_REASONS to 30, AndroidFeature.SOC_FIELDS to 31, AndroidFeature.PERFORMANCE_CLASS to 31, AndroidFeature.PERFORMANCE_HINTS to 31,
            AndroidFeature.EXACT_NATIVE_LIBRARIES to 31, AndroidFeature.NOTIFICATION_RUNTIME_PERMISSION to 33, AndroidFeature.ADVERTISED_MEMORY to 34,
            AndroidFeature.FOREGROUND_SERVICE_TYPES_REQUIRED to 34, AndroidFeature.PAGE_SIZE_16K to 35)
        assertEquals(AndroidFeature.entries.toSet(), since.keys)
        for (api in 26..37) for ((f, min) in since) assertEquals("$f@$api", api >= min, at(api).features[f])
        assertTrue(AndroidFeature.entries.all { it.alternative.isNotBlank() })
    }

    @Test fun `minimo suportado e versoes futuras`() {
        assertEquals(false, at(26).supported); assertNull(at(0).supported); assertNull(at(0).apiLevel); assertTrue(at(0).features.isEmpty())
        for (api in 27..37) assertEquals(true, at(api).supported)
        assertTrue(at(99).features.values.all { it })
        assertEquals(true, AndroidAnalyzer.analyze(BuildInfo(sdkInt = 36, previewSdk = 1), true).preview)
    }

    @Test fun `restricoes so crescem com a versao`() { for (api in 26..36) assertTrue(at(api + 1).restrictions.containsAll(at(api).restrictions)) }
}

class AbiAnalyzerTest {
    private val soc = hardware().soc
    private fun abi(system: List<String>, packaged: List<String>, arch: CpuArch = CpuArch.ARM32, s: SocProfile = soc) =
        AbiAnalyzer.analyze(Builds.f5.copy(abis = system), packaged, cpu(arch = arch), s)

    @Test fun `ordem do sistema decide a ABI`() {
        assertEquals("arm64-v8a", abi(listOf("arm64-v8a", "armeabi-v7a"), listOf("armeabi-v7a", "arm64-v8a")).selected.value)
        assertEquals("armeabi-v7a", abi(listOf("arm64-v8a", "armeabi-v7a"), listOf("armeabi-v7a")).selected.value)
    }

    @Test fun `sem ABI em comum e UNAVAILABLE, sem lista e UNKNOWN`() {
        assertEquals(FactState.UNAVAILABLE, abi(listOf("arm64-v8a"), listOf("x86_64")).selected.state)
        assertEquals(FactState.UNKNOWN, abi(emptyList(), listOf("arm64-v8a")).selected.state)
        assertEquals(FactState.UNKNOWN, abi(listOf("arm64-v8a"), emptyList()).selected.state)
    }

    @Test fun `sistema de 32 bits em chip de 64 bits nao e tratado como chip de 32`() {
        val known = abi(listOf("armeabi-v7a"), listOf("armeabi-v7a"))
        assertEquals(true, known.hardware64Bit.value); assertEquals(FactState.REPORTED, known.hardware64Bit.state)
        assertEquals(FactState.UNKNOWN, abi(listOf("armeabi-v7a"), listOf("armeabi-v7a"), s = hardware(Builds.future).soc).hardware64Bit.state)
    }
}

class BoundedBenchmarkTest {
    private val ctx = MeasurementContext(MeasurementEnvironment.HOST_JVM, "simulado", "sim", "0")

    @Test fun `iteracoes e tempo sao limitados`() {
        val clock = VirtualClock(); var n = 0
        val m = BoundedBenchmark(ctx, clock, warmup = 10, iterations = 100, budgetMs = 100).measure("lento") { n++; clock.advanceMs(30) }
        assertTrue(m.truncated); assertTrue("$n chamadas", n <= 6); assertTrue(m.iterations >= 1)
        n = 0
        val fast = BoundedBenchmark(ctx, clock, 10, 100, 100).measure("rapido") { n++ }
        assertEquals(111, n); assertFalse(fast.truncated); assertEquals(100, fast.iterations)
    }

    @Test fun `estatisticas conferem com conta manual`() {
        assertEquals(3, BoundedBenchmark.percentile(listOf(1, 2, 3, 4, 5), 50)); assertEquals(5, BoundedBenchmark.percentile(listOf(1, 2, 3, 4, 5), 95))
        assertEquals(95, BoundedBenchmark.percentile((1L..100L).toList(), 95)); assertEquals(7, BoundedBenchmark.percentile(listOf(7), 1))
        val clock = VirtualClock(); val times = ArrayDeque(listOf(100L, 5, 1, 3, 2, 4))
        val m = BoundedBenchmark(ctx, clock, 0, 5, 5_000).measure("x") { clock.advanceMs(times.removeFirst()) }
        assertEquals(100_000_000, m.coldNs); assertEquals(3_000_000, m.medianNs); assertEquals(5_000_000, m.p95Ns); assertEquals(1_000_000, m.minNs); assertEquals(5_000_000, m.maxNs)
    }

    @Test fun `medicao fora de aparelho fisico nunca representa um POCO`() {
        for (e in MeasurementEnvironment.entries)
            for (poco in listOf(true, false)) assertEquals(poco && e == MeasurementEnvironment.PHYSICAL_DEVICE, BoundedBenchmark(ctx.copy(environment = e, isPoco = poco), VirtualClock(), 0, 5, 10).measure("x") {}.representsPhysicalPoco)
    }

    @Test fun `limites invalidos sao recusados`() {
        throwsIae { BoundedBenchmark(ctx, iterations = 0) }; throwsIae { BoundedBenchmark(ctx, iterations = 1_000_000) }
        throwsIae { BoundedBenchmark(ctx, budgetMs = 0) }; throwsIae { BoundedBenchmark(ctx, budgetMs = Long.MAX_VALUE) }; throwsIae { BoundedBenchmark(ctx, warmup = -1) }
    }
}
