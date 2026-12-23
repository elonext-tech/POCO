package com.elonext.poco.core.profiling

import com.elonext.poco.core.contracts.AbiProfile
import com.elonext.poco.core.contracts.AndroidFeature
import com.elonext.poco.core.contracts.AndroidProfile
import com.elonext.poco.core.contracts.BuildInfo
import com.elonext.poco.core.contracts.Confidence
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuCluster
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.CpuProfile
import com.elonext.poco.core.contracts.CpuReading
import com.elonext.poco.core.contracts.Fact
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.GpuFamily
import com.elonext.poco.core.contracts.GpuProfile
import com.elonext.poco.core.contracts.GpuReading
import com.elonext.poco.core.contracts.KernelReport
import com.elonext.poco.core.contracts.MemoryPressure
import com.elonext.poco.core.contracts.MemoryProfile
import com.elonext.poco.core.contracts.MemoryReading
import com.elonext.poco.core.contracts.MemoryTier
import com.elonext.poco.core.contracts.SocProfile
import com.elonext.poco.core.contracts.StorageProfile
import com.elonext.poco.core.contracts.StorageReading

public object CpuAnalyzer {
    public const val BASIC_KERNEL: String = "basic"

    public fun analyze(reading: CpuReading, kernels: KernelReport? = null): CpuProfile {
        val library = reading.libraryFeatures
        val kernel = reading.hwcapFeatures
        val contradictions = if (library != null && kernel != null) (library - kernel) + (kernel - library) else emptySet()
        val sources = listOfNotNull(library, kernel)
        // Só entra o que todas as fontes disponíveis confirmam.
        val confirmed = if (sources.isEmpty()) null else sources.reduce { a, b -> a intersect b }
        val features = CpuFeature.entries.associateWith { f ->
            when {
                confirmed == null -> FactState.UNKNOWN
                kernels != null && f in kernels.mismatched -> FactState.ERROR
                f in confirmed && kernels != null && f in kernels.verified -> FactState.VERIFIED
                f in confirmed -> FactState.DETECTED
                f in contradictions -> FactState.UNKNOWN
                else -> FactState.UNAVAILABLE
            }
        }
        return CpuProfile(
            arch = reading.arch,
            coresConfigured = Fact.ofNullable(reading.coresConfigured?.takeIf { it > 0 }, "sysconf"),
            coresOnline = Fact.ofNullable(reading.coresOnline?.takeIf { it > 0 }, "sysconf"),
            pageSize = Fact.ofNullable(reading.pageSize?.takeIf { it > 0 }, "sysconf"),
            clusters = if (reading.arch == CpuArch.UNKNOWN) Fact.unknown() else clusters(reading.maxFrequenciesKhz),
            features = features,
            activeKernel = kernels?.active?.takeUnless { active -> kernels.mismatched.any { slug(it.name) == slug(active) } } ?: BASIC_KERNEL,
            contradictions = contradictions,
        )
    }

    private fun slug(name: String) = name.lowercase().filter(Char::isLetterOrDigit)

    private fun clusters(frequencies: List<Long>?): Fact<List<CpuCluster>> {
        if (frequencies.isNullOrEmpty()) return Fact.blocked("sysfs", "topologia não exposta ao aplicativo")
        val groups = frequencies.groupingBy { it }.eachCount().map { CpuCluster(it.value, it.key) }
        return Fact.detected(groups.sortedBy { it.maxFrequencyKhz }, "sysfs cpufreq", Confidence.MEDIUM)
    }
}

public object GpuAnalyzer {
    public fun analyze(reading: GpuReading, soc: SocProfile): GpuProfile {
        val renderer = reading.renderer?.trim()?.takeIf { it.isNotEmpty() }
        val announced = soc.announcedGpu
        val family: Fact<GpuFamily> = when {
            renderer != null -> Fact.detected(familyOf(renderer), "GL_RENDERER/VkPhysicalDevice")
            announced.value != null -> Fact.reported(familyOf(announced.value), announced.source, announced.confidence)
            else -> Fact.unknown("diagnóstico gráfico não executado")
        }
        return GpuProfile(
            family = family,
            renderer = when {
                renderer != null -> Fact.detected(renderer, "GL_RENDERER/VkPhysicalDevice")
                else -> announced
            },
            vendor = Fact.ofNullable(reading.vendor?.takeIf { it.isNotBlank() }, "GL_VENDOR"),
            driver = Fact.ofNullable(reading.driver?.takeIf { it.isNotBlank() }, "GL_VERSION/driverVersion"),
            openGlEs = reading.openGlEs,
            vulkan = reading.vulkan,
        )
    }

    public fun familyOf(renderer: String): GpuFamily {
        val r = renderer.lowercase()
        return when {
            "swiftshader" in r || "llvmpipe" in r || "lavapipe" in r || "software" in r -> GpuFamily.SOFTWARE
            "adreno" in r -> GpuFamily.ADRENO
            "immortalis" in r -> GpuFamily.IMMORTALIS
            "mali" in r -> GpuFamily.MALI
            "powervr" in r || "img " in r || "rogue" in r -> GpuFamily.POWERVR
            "xclipse" in r -> GpuFamily.XCLIPSE
            else -> GpuFamily.OTHER
        }
    }
}

public object MemoryAnalyzer {
    private const val GIB = 1024L * 1024 * 1024
    private val COMMERCIAL_GB = listOf(1, 2, 3, 4, 6, 8, 12, 16, 18, 24, 32)

    public fun analyze(r: MemoryReading): MemoryProfile {
        val total = r.totalBytes?.takeIf { it > 0 }
        val advertised = r.advertisedBytes?.takeIf { it > 0 }?.let(::commercial)
        val estimated = total?.let(::estimateNominal)
        val nominal: Fact<Int> = when {
            // O Android pode arredondar para potência de dois quando o fabricante não informa; a RAM visível confere.
            advertised != null && (estimated == null || estimated == advertised) -> Fact.detected(advertised, "MemoryInfo.advertisedMem")
            total != null -> estimated
                ?.let { Fact.detected(it, "estimativa por MemoryInfo.totalMem", Confidence.LOW, "kernel reserva parte da RAM") }
                ?: Fact.unknown()
            else -> Fact.unknown()
        }
        return MemoryProfile(
            physicalBytes = Fact.ofNullable(total, "MemoryInfo.totalMem"),
            nominalGb = nominal,
            availableBytes = Fact.ofNullable(r.availableBytes?.takeIf { it >= 0 }, "MemoryInfo.availMem"),
            lowThresholdBytes = Fact.ofNullable(r.thresholdBytes?.takeIf { it > 0 }, "MemoryInfo.threshold"),
            memoryClassMb = Fact.ofNullable(r.memoryClassMb?.takeIf { it > 0 }, "ActivityManager.getMemoryClass"),
            processPssKb = Fact.ofNullable(r.processPssKb?.takeIf { it > 0 }, "Debug.MemoryInfo"),
            lowRamDevice = Fact.ofNullable(r.lowRamDevice, "ActivityManager.isLowRamDevice"),
            swapBytes = Fact.ofNullable(r.swapTotalBytes?.takeIf { it >= 0 }, "/proc/meminfo SwapTotal", Confidence.MEDIUM),
            virtualExtension = Fact.ofNullable(r.extensionEnabled, "propriedade pública do fabricante", Confidence.LOW),
            pressure = pressure(r.availableBytes, r.thresholdBytes, r.lowMemory),
            tier = tier(total, r.lowRamDevice),
        )
    }

    /** Capacidade comercial mais próxima, em GB decimais ou GiB (fabricantes usam os dois). */
    private fun commercial(bytes: Long): Int =
        COMMERCIAL_GB.minBy { gb -> minOf(kotlin.math.abs(bytes - gb * GIB), kotlin.math.abs(bytes - gb * 1_000_000_000L)) }

    /** Menor capacidade comercial que comporta a memória visível; o kernel nunca mostra mais do que existe. */
    internal fun estimateNominal(total: Long): Int? = COMMERCIAL_GB.firstOrNull { it * GIB >= total }

    public fun pressure(available: Long?, threshold: Long?, low: Boolean?): MemoryPressure = when {
        low == true -> if (available != null && threshold != null && available < threshold / 2) MemoryPressure.CRITICAL else MemoryPressure.LOW
        available == null || threshold == null || threshold <= 0 -> MemoryPressure.UNKNOWN
        available < threshold -> MemoryPressure.LOW
        available < threshold * 2 -> MemoryPressure.MODERATE
        else -> MemoryPressure.NORMAL
    }

    private fun tier(total: Long?, lowRam: Boolean?): MemoryTier = when {
        lowRam == true -> MemoryTier.ENTRY
        total == null -> MemoryTier.UNKNOWN
        total <= 4 * GIB -> MemoryTier.ENTRY
        total <= 8 * GIB -> MemoryTier.MID
        total <= 12 * GIB -> MemoryTier.HIGH
        else -> MemoryTier.FLAGSHIP
    }
}

public object StorageAnalyzer {
    /** Margem que nunca é oferecida a módulos, para o sistema continuar saudável. */
    public const val RESERVE_BYTES: Long = 500L * 1024 * 1024

    public fun analyze(r: StorageReading): StorageProfile {
        // O menor dos dois: o espaço "alocável" inclui caches que só são liberados por allocateBytes().
        val usable = listOfNotNull(r.freeBytes, r.allocatableBytes).filter { it >= 0 }.minOrNull()
        return StorageProfile(
            totalBytes = Fact.ofNullable(r.totalBytes?.takeIf { it > 0 }, "StatFs"),
            usableBytes = Fact.ofNullable(usable, "StatFs/StorageManager.getAllocatableBytes"),
            cacheBytes = Fact.ofNullable(r.cacheBytes?.takeIf { it >= 0 }, "StorageManager"),
            cacheQuotaBytes = Fact.ofNullable(r.cacheQuotaBytes?.takeIf { it >= 0 }, "StorageManager"),
            privateWritable = Fact.ofNullable(r.privateWritable, "gravação de teste no diretório privado"),
            external = Fact.ofNullable(r.externalState, "Environment.getExternalStorageState"),
            scopedStorage = Fact.ofNullable(r.scopedStorage, "Environment.isExternalStorageLegacy"),
        )
    }

    public enum class Admission { FITS, INSUFFICIENT, NOT_WRITABLE, UNKNOWN }

    /** Contrato para o futuro gerenciador de módulos: consulta antes de qualquer download. */
    public fun admit(profile: StorageProfile, requiredBytes: Long): Admission {
        require(requiredBytes >= 0) { "requiredBytes negativo" }
        val usable = profile.usableBytes.value
        return when {
            profile.privateWritable.value == false -> Admission.NOT_WRITABLE
            usable == null -> Admission.UNKNOWN
            // Subtração em vez de soma: requiredBytes pode ser arbitrariamente grande.
            usable - RESERVE_BYTES >= requiredBytes -> Admission.FITS
            else -> Admission.INSUFFICIENT
        }
    }
}

public object AndroidAnalyzer {
    public const val MIN_API: Int = 27

    public fun analyze(build: BuildInfo, process64Bit: Boolean?): AndroidProfile = build.sdkInt.takeIf { it > 0 }.let { api ->
        AndroidProfile(
            release = Fact.ofNullable(build.release.takeIf { it.isNotBlank() }, "Build.VERSION.RELEASE"),
            apiLevel = api,
            preview = api?.let { build.previewSdk > 0 },
            supported = api?.let { it >= MIN_API },
            process64Bit = Fact.ofNullable(process64Bit, "arquitetura do processo"),
            features = if (api == null) emptyMap() else AndroidFeature.entries.associateWith { api >= it.minApi },
            restrictions = api?.let(::restrictions).orEmpty(),
        )
    }

    private fun restrictions(api: Int): List<String> = buildList {
        add("Serviços em segundo plano limitados (API 26+)")
        if (api >= 28) add("App Standby Buckets (API 28+)")
        if (api >= 29) add("Início de telas em segundo plano restrito (API 29+)")
        if (api >= 30) add("Scoped Storage obrigatório e visibilidade de pacotes (API 30+)")
        if (api >= 31) add("Início de serviço em primeiro plano restrito em segundo plano; alarmes exatos com autorização (API 31+)")
        if (api >= 33) add("Notificações exigem permissão em execução (API 33+)")
        if (api >= 34) add("Serviço em primeiro plano exige tipo declarado (API 34+)")
        if (api >= 35) add("Tempo limite para serviços dataSync/mediaProcessing (API 35+)")
    }
}

public object AbiAnalyzer {
    public fun analyze(build: BuildInfo, packaged: List<String>, cpu: CpuReading, soc: SocProfile): AbiProfile {
        val isa = soc.isa
        val hardware64: Fact<Boolean> = when {
            build.abis.any { it == "arm64-v8a" || it == "x86_64" } -> Fact.detected(true, "Build.SUPPORTED_64_BIT_ABIS")
            cpu.arch == CpuArch.ARM64 || cpu.arch == CpuArch.X86_64 -> Fact.detected(true, "processo de 64 bits")
            isa.value != null -> Fact.reported(!isa.value.startsWith("armv7"), isa.source, isa.confidence, "sistema opera em 32 bits")
            else -> Fact.unknown("o sistema só expõe ABIs de 32 bits; o processador pode ser de 64")
        }
        val selected = build.abis.firstOrNull { it in packaged }
        return AbiProfile(
            systemAbis = build.abis,
            packagedAbis = packaged,
            hardware64Bit = hardware64,
            selected = when {
                build.abis.isEmpty() || packaged.isEmpty() -> Fact.unknown("lista de ABIs não informada")
                selected != null -> Fact.detected(selected, "Build.SUPPORTED_ABIS x pacote")
                else -> Fact.unavailable("Build.SUPPORTED_ABIS x pacote", "nenhuma ABI em comum")
            },
            pageSize = Fact.ofNullable(cpu.pageSize?.takeIf { it > 0 }, "sysconf(_SC_PAGESIZE)"),
        )
    }
}
