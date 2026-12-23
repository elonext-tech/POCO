package com.elonext.poco.engine.nativelayer

import android.os.Build
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.CpuProvider
import com.elonext.poco.core.contracts.CpuReading
import com.elonext.poco.core.contracts.CrashSentinel
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.KernelReport
import com.elonext.poco.core.contracts.NeuralBackend
import com.elonext.poco.core.contracts.NeuralCapabilityProvider
import com.elonext.poco.core.contracts.NeuralKind
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.RuntimeProvider
import java.io.File

internal class NativeCpuProvider : CpuProvider {
    override fun read(): CpuReading {
        val v = if (NativeBridge.available) NativeBridge.nCpu() else null
        if (v == null || v.size < 8) return kotlinFallback()
        return CpuReading(
            arch = when (v[5].toInt()) {
                1 -> CpuArch.ARM32
                2 -> CpuArch.ARM64
                3 -> CpuArch.X86
                4 -> CpuArch.X86_64
                else -> CpuArch.UNKNOWN
            },
            nativeAvailable = true,
            coresConfigured = v[2].toInt(), coresOnline = v[3].toInt(), pageSize = v[4].toInt(),
            hwcap = v[0], hwcap2 = v[1],
            libraryFeatures = features(v[6]), hwcapFeatures = features(v[7]),
            maxFrequenciesKhz = frequencies(v[2].toInt()),
        )
    }

    /** Sem biblioteca nativa os recursos opcionais ficam desconhecidos, nunca presumidos. */
    private fun kotlinFallback(): CpuReading {
        val process64 = android.os.Process.is64Bit()
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        return CpuReading(
            arch = when {
                abi.startsWith("x86") -> if (process64) CpuArch.X86_64 else CpuArch.X86
                abi.startsWith("arm") -> if (process64) CpuArch.ARM64 else CpuArch.ARM32
                else -> CpuArch.UNKNOWN
            },
            nativeAvailable = false,
            coresOnline = Runtime.getRuntime().availableProcessors(),
        )
    }

    /** -1 = a camada nativa não sabe responder nesta arquitetura. */
    private fun features(mask: Long): Set<CpuFeature>? =
        if (mask < 0) null else CpuFeature.entries.filterTo(mutableSetOf()) { mask and (1L shl it.ordinal) != 0L }

    /** sysfs é opcional: qualquer núcleo ilegível anula a leitura inteira para não gerar topologia parcial. */
    private fun frequencies(cores: Int): List<Long>? {
        if (cores !in 1..64) return null
        return (0 until cores).map { cpu ->
            try {
                File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").bufferedReader().use { it.readLine() }
                    ?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
            } catch (_: java.io.IOException) {
                return null
            }
        }
    }

    override fun verifyKernels(): KernelReport {
        val v = NativeBridge.requireLoaded().nVerifyKernels()
        check(v != null && v.size >= 3) { "verificação de rotinas sem resultado" }
        val name = when (v[0].toInt()) { 1 -> "neon"; 2 -> "dotprod"; 3 -> "i8mm"; else -> "basic" }
        return KernelReport(name, features(v[1]).orEmpty(), features(v[2]).orEmpty())
    }
}

/** Rotina nativa com despacho dinâmico (I8MM → DotProd → NEON → básica). */
internal class NativeCpuRuntime : RuntimeProvider {
    override val backend: Backend = Backend.CPU_OPTIMIZED
    override fun supports(operation: Operation): Boolean = operation.id == Operation.DOT_I8.id && NativeBridge.available
    override fun dotI8(a: ByteArray, b: ByteArray): Int = NativeBridge.requireLoaded().nDotI8(a, b)
}

/**
 * Descobre aceleradores por NNAPI (API 29+) e pelas bibliotecas públicas dos fabricantes.
 * NNAPI foi descontinuada no Android 15: por isso não é a única fonte e a falta dela não significa ausência de NPU.
 */
internal class NativeNeuralProvider(private val sentinel: CrashSentinel) : NeuralCapabilityProvider {
    override fun discover(): List<NeuralBackend>? {
        val bridge = NativeBridge.requireLoaded()
        check(!sentinel.crashedBefore(KEY)) { "queda anterior registrada; teste não repetido neste sistema" }
        val nnapi = if (Build.VERSION.SDK_INT >= 29) sentinel.guard(KEY) { bridge.nNeuralDevices() } else null
        val vendors = VENDOR_LIBRARIES.filter { bridge.nLoadable(it.key) }.map { (library, kind) ->
            NeuralBackend(library, kind, FactState.DETECTED, detail = "biblioteca pública do fabricante carregável")
        }
        if (nnapi == null && vendors.isEmpty()) return null
        return nnapi.orEmpty().mapNotNull(::parseNnapiDevice) + vendors
    }

    override fun verify(backends: List<NeuralBackend>): List<NeuralBackend> = backends.map { b ->
        if (!b.detail.startsWith("NNAPI") || b.kind == NeuralKind.REFERENCE_CPU) return@map b
        when (val result = sentinel.guard(KEY) { NativeBridge.requireLoaded().nNeuralVerify(b.id) }) {
            "OK" -> b.copy(access = FactState.VERIFIED, verifiedOperations = setOf("add-f32"))
            else -> b.copy(access = FactState.ERROR, failure = (result ?: "sem resposta").take(120))
        }
    }

    private companion object {
        const val KEY = "npu"
        val VENDOR_LIBRARIES = mapOf(
            "libcdsprpc.so" to NeuralKind.QUALCOMM,
            "libneuronusdk_adapter.mtk.so" to NeuralKind.MEDIATEK,
            "libneuron_adapter_mgvi.so" to NeuralKind.MEDIATEK,
        )
    }
}

private const val NNAPI_TYPE_CPU = 2
private const val NNAPI_TYPE_ACCELERATOR = 4

/**
 * Só o tipo ACCELERATOR conta como NPU. Tipo desconhecido, GPU e despachantes genéricos (qti-default, mtk-gpu)
 * podem executar em outro lugar, então uma operação correta neles não comprovaria uma NPU.
 */
internal fun parseNnapiDevice(line: String): NeuralBackend? {
    val parts = line.split('|')
    val name = parts.first().takeIf { it.isNotBlank() } ?: return null
    val type = parts.getOrNull(1)?.toIntOrNull()
    val lower = name.lowercase()
    val kind = when {
        type == NNAPI_TYPE_CPU || lower.startsWith("nnapi-reference") -> NeuralKind.REFERENCE_CPU
        type != NNAPI_TYPE_ACCELERATOR || "gpu" in lower || "default" in lower -> return null
        lower.startsWith("qti-") || "hexagon" in lower -> NeuralKind.QUALCOMM
        lower.startsWith("mtk") || "neuron" in lower -> NeuralKind.MEDIATEK
        else -> NeuralKind.OTHER
    }
    return NeuralBackend(name, kind, FactState.DETECTED, detail = "NNAPI versão ${parts.getOrNull(2).orEmpty()}, nível ${parts.getOrNull(3).orEmpty()}")
}
