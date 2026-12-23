package com.elonext.poco.neural.hardware

import com.elonext.poco.core.EngineSnapshot
import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.GpuFamily
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.NeuralStatus
import com.elonext.poco.core.contracts.SocVendor
import kotlinx.serialization.Serializable

/**
 * O que o Neural Engine usa do retrato do POCO Engine. Marca, modelo e nome comercial ficam de fora de
 * propósito: nenhuma decisão pode depender deles. null significa "o sistema não informou".
 */
@Serializable
public data class NeuralHardware(
    val arch: CpuArch = CpuArch.UNKNOWN,
    val cores: Int? = null,
    val cpuFeatures: Set<CpuFeature> = emptySet(),
    val gpuFamily: GpuFamily? = null,
    val gpuDriver: String? = null,
    val openGlEs: GraphicsStage = GraphicsStage.UNKNOWN,
    val vulkan: GraphicsStage = GraphicsStage.UNKNOWN,
    val socVendor: SocVendor? = null,
    val neuralStatus: NeuralStatus = NeuralStatus.UNKNOWN,
    val physicalMemoryMb: Long? = null,
    val androidApi: Int? = null,
    val pageSize: Int? = null,
    /** Operações que o POCO Engine comprovou, no formato runtime.<backend>.<operação>. */
    val verifiedOperations: Set<String> = emptySet(),
) {
    val gpuProven: Boolean
        get() = openGlEs == GraphicsStage.OPERATION_VERIFIED || vulkan == GraphicsStage.OPERATION_VERIFIED

    public companion object {
        public val UNKNOWN: NeuralHardware = NeuralHardware()

        public fun from(snapshot: EngineSnapshot?, capabilities: CapabilitySnapshot? = snapshot?.capabilities): NeuralHardware {
            val hw = snapshot?.hardware ?: return UNKNOWN
            return NeuralHardware(
                arch = hw.cpu.arch,
                cores = hw.cpu.coresOnline.value ?: hw.cpu.coresConfigured.value,
                cpuFeatures = CpuFeature.entries.filterTo(sortedSetOf(), hw.cpu::has),
                gpuFamily = hw.gpu.family.value,
                gpuDriver = hw.gpu.driver.value,
                openGlEs = hw.gpu.openGlEs.stage,
                vulkan = hw.gpu.vulkan.stage,
                socVendor = hw.soc.vendor.value,
                neuralStatus = hw.neural.status,
                physicalMemoryMb = hw.memory.physicalBytes.value?.div(1L shl 20),
                androidApi = snapshot.android.apiLevel,
                pageSize = hw.cpu.pageSize.value,
                verifiedOperations = capabilities?.verifiedRuntimes().orEmpty(),
            )
        }

        private fun CapabilitySnapshot.verifiedRuntimes(): Set<String> =
            items.keys.filterTo(sortedSetOf()) { it.startsWith("runtime.") && verified(it) }
    }
}
