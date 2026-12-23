package com.elonext.poco.core.capabilities

import com.elonext.poco.core.contracts.AndroidProfile
import com.elonext.poco.core.contracts.Confidence
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.DeviceProfile
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.Fact
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.GraphicsApi
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.HardwareProfile
import com.elonext.poco.core.contracts.NeuralProfile
import com.elonext.poco.core.contracts.NeuralStatus
import com.elonext.poco.core.contracts.OemProfile
import com.elonext.poco.core.system.EnginePermission
import com.elonext.poco.core.system.PermissionMatrix
import com.elonext.poco.core.system.PermissionStatus

/** Traduz os perfis em capacidades. É o único lugar que alimenta o registro a partir da detecção. */
public object CapabilityMapper {
    public fun map(
        device: DeviceProfile,
        hw: HardwareProfile,
        android: AndroidProfile,
        oem: OemProfile,
        permissions: PermissionMatrix,
        nowMs: Long,
    ): List<Capability> = buildList {
        add(fact("device.identity", "Identidade do aparelho", CapabilityCategory.DEVICE, device.commercialName, "perfil genérico"))
        add(fact("soc.identity", "SoC", CapabilityCategory.DEVICE, hw.soc.name, "perfil conservador"))
        for ((feature, state) in hw.cpu.features) add(cpu(feature, state))
        add(fact("cpu.arch", "Arquitetura do processo", CapabilityCategory.CPU, if (hw.cpu.arch == CpuArch.UNKNOWN) Fact.unknown() else Fact.detected(hw.cpu.arch, "processo em execução"), "rotina básica"))
        add(fact("cpu.cores-configured", "Núcleos configurados", CapabilityCategory.CPU, hw.cpu.coresConfigured, "um núcleo"))
        add(fact("cpu.cores-online", "Núcleos ativos", CapabilityCategory.CPU, hw.cpu.coresOnline, "núcleos configurados"))
        add(fact("gpu.family", "Família da GPU", CapabilityCategory.GPU, hw.gpu.family, "CPU"))
        add(accelerator(hw.neural))
        add(graphics("gpu.opengl-es", "OpenGL ES", hw.gpu.openGlEs))
        add(graphics("gpu.vulkan", "Vulkan", hw.gpu.vulkan))
        add(fact("npu.announced", "NPU anunciada", CapabilityCategory.NEURAL, hw.neural.announced, "CPU"))
        for (b in hw.neural.backends) {
            add(Capability(
                id = "npu.backend." + slug(b.id), name = b.id, category = CapabilityCategory.NEURAL, state = b.access,
                source = "descoberta de backends", confidence = if (b.access.carriesValue) Confidence.HIGH else Confidence.NONE,
                evidence = b.verifiedOperations.joinToString(prefix = "", postfix = "").ifEmpty { b.detail },
                restrictions = listOfNotNull(b.failure), fallback = "runtime.cpu-basic",
            ))
        }
        add(fact("memory.physical", "Memória física", CapabilityCategory.MEMORY, hw.memory.physicalBytes, "política conservadora"))
        add(fact("memory.available", "Memória disponível", CapabilityCategory.MEMORY, hw.memory.availableBytes, "política conservadora"))
        add(fact("memory.low-threshold", "Limite de pouca memória do Android", CapabilityCategory.MEMORY, hw.memory.lowThresholdBytes, null))
        add(flag("memory.low-ram-device", "Aparelho de pouca memória", CapabilityCategory.MEMORY, hw.memory.lowRamDevice))
        add(fact("memory.virtual-extension", "Expansão virtual de RAM", CapabilityCategory.MEMORY, hw.memory.virtualExtension, null))
        add(fact("storage.private", "Armazenamento privado", CapabilityCategory.STORAGE, hw.storage.usableBytes, "somente memória"))
        add(flag("storage.writable", "Gravação no diretório privado", CapabilityCategory.STORAGE, hw.storage.privateWritable))
        add(fact("abi.selected", "ABI em uso", CapabilityCategory.SYSTEM, hw.abi.selected, "rotinas Kotlin"))
        add(fact("oem.version", "Interface ${oem.kind}", CapabilityCategory.SYSTEM, oem.version, "adaptador genérico"))
        for ((feature, present) in android.features) {
            add(Capability(
                "android." + slug(feature.name), feature.name, CapabilityCategory.SYSTEM,
                if (present) FactState.DETECTED else FactState.UNAVAILABLE, "Build.VERSION.SDK_INT",
                if (present) Confidence.HIGH else Confidence.NONE, version = "API ${feature.minApi}+",
                fallback = feature.alternative,
            ))
        }
        for ((permission, status) in permissions.entries) add(permission(permission, status))
        addAll(hw.peripherals)
    }.map { it.copy(lastCheckedMs = nowMs) }

    private fun fact(id: String, name: String, category: CapabilityCategory, fact: Fact<*>, fallback: String?) = Capability(
        id, name, category, fact.state, fact.source, fact.confidence,
        evidence = fact.value?.toString().orEmpty(), restrictions = listOf(fact.note).filter { it.isNotEmpty() }, fallback = fallback, amount = (fact.value as? Number)?.toLong(),
    )

    /** Resposta sim/não: "não" é ausência comprovada, diferente de não saber. */
    private fun flag(id: String, name: String, category: CapabilityCategory, fact: Fact<Boolean>): Capability =
        if (fact.value == false) Capability(id, name, category, FactState.UNAVAILABLE, fact.source) else fact(id, name, category, fact, null)

    /** Situação da NPU como um todo; o backend de referência em CPU não conta. */
    private fun accelerator(n: NeuralProfile): Capability {
        val state = when (n.status) {
            NeuralStatus.VERIFIED -> FactState.VERIFIED
            NeuralStatus.AVAILABLE -> FactState.DETECTED
            NeuralStatus.UNAVAILABLE -> FactState.UNAVAILABLE
            NeuralStatus.UNKNOWN -> FactState.UNKNOWN
        }
        return Capability(
            "npu.accelerator", "Acelerador neural", CapabilityCategory.NEURAL, state, "descoberta de backends",
            if (state.carriesValue) Confidence.HIGH else Confidence.NONE, evidence = "situação ${n.status}", fallback = "CPU",
        )
    }

    private fun cpu(feature: CpuFeature, state: FactState) = Capability(
        id = "cpu." + slug(feature.name), name = feature.name, category = CapabilityCategory.CPU, state = state,
        source = "HWCAP e cpu_features", confidence = if (state.carriesValue) Confidence.HIGH else Confidence.NONE,
        evidence = if (state == FactState.VERIFIED) "rotina executada com resultado igual ao da básica" else "",
        version = feature.minArch, fallback = "rotina básica",
    )

    private fun graphics(id: String, name: String, api: GraphicsApi): Capability {
        val state = when (api.stage) {
            GraphicsStage.UNKNOWN -> FactState.UNKNOWN
            GraphicsStage.UNAVAILABLE -> FactState.UNAVAILABLE
            GraphicsStage.ANNOUNCED -> FactState.REPORTED
            GraphicsStage.AVAILABLE, GraphicsStage.INITIALIZED -> FactState.DETECTED
            GraphicsStage.OPERATION_VERIFIED -> FactState.VERIFIED
            GraphicsStage.DRIVER_FAILURE -> FactState.ERROR
        }
        return Capability(
            id, name, CapabilityCategory.GPU, state, "etapa ${api.stage}",
            if (state.carriesValue) Confidence.HIGH else Confidence.NONE,
            evidence = api.detail.ifBlank { if (state == FactState.VERIFIED) "operação de teste concluída" else "" },
            version = api.version, restrictions = if (api.previousCrash) listOf(ErrorCode.GPU_PREVIOUS_CRASH.code) else emptyList(), fallback = "CPU",
        )
    }

    private fun permission(p: EnginePermission, status: PermissionStatus): Capability {
        val state = when (status) {
            PermissionStatus.GRANTED -> FactState.DETECTED
            PermissionStatus.DENIED -> FactState.BLOCKED
            PermissionStatus.NOT_DECLARED, PermissionStatus.NOT_APPLICABLE -> FactState.UNAVAILABLE
            PermissionStatus.UNKNOWN -> FactState.UNKNOWN
        }
        return Capability(
            "permission." + slug(p.name), p.capability, CapabilityCategory.PERMISSION, state, p.manifestName,
            if (state.carriesValue) Confidence.HIGH else Confidence.NONE, restrictions = listOf(p.kind.name),
            fallback = "recurso desligado",
        )
    }

    public fun slug(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "sem-nome" }
}
