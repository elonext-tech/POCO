package com.elonext.poco.core.diagnostics

import com.elonext.poco.core.EngineSnapshot
import com.elonext.poco.core.contracts.Component
import com.elonext.poco.core.contracts.EngineError
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.MatchKind
import com.elonext.poco.core.contracts.MemoryPressure
import com.elonext.poco.core.contracts.NeuralKind
import com.elonext.poco.core.contracts.NeuralStatus
import com.elonext.poco.core.contracts.OemKind
import com.elonext.poco.core.contracts.RomSignal
import com.elonext.poco.core.contracts.Severity
import com.elonext.poco.core.profiling.StorageAnalyzer
import com.elonext.poco.core.system.PermissionStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
public data class Finding(
    val code: String,
    val severity: Severity,
    val component: Component,
    val message: String,
    val action: String,
    val evidence: String,
)

@Serializable
public data class DiagnosticReport(
    val schemaVersion: Int = 1,
    val engineVersion: String,
    val catalogVersion: String,
    val createdAtMs: Long,
    val diagnosed: Boolean,
    val summary: Map<String, String>,
    val findings: List<Finding>,
) {
    public fun toJson(): String = PRETTY.encodeToString(this)

    public fun toText(): String = buildString {
        appendLine("POCO Engine $engineVersion | catálogo $catalogVersion | diagnóstico completo: ${if (diagnosed) "sim" else "não"}")
        summary.forEach { (k, v) -> appendLine("$k: $v") }
        appendLine(if (findings.isEmpty()) "Nenhuma ocorrência." else "Ocorrências: ${findings.size}")
        findings.forEach { f ->
            appendLine("[${f.severity}] ${f.code} ${f.component.id} ${f.component.title}: ${f.message}")
            if (f.evidence.isNotBlank()) appendLine("    evidência: ${f.evidence}")
            appendLine("    ação: ${f.action}")
        }
    }

    private companion object {
        val PRETTY = Json { prettyPrint = true; encodeDefaults = true }
    }
}

/** Remove dados pessoais que possam ter vindo em mensagens de exceção. */
public object Redactor {
    private val rules = listOf(
        Regex("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+") to "[email]",
        Regex("\\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b") to "[mac]",
        Regex("\\b\\d{14,16}\\b") to "[imei]",
        Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b") to "[ip]",
        Regex("(/storage/emulated/\\d+|/sdcard|/data/(?:user(?:_de)?/\\d+|data)|content://|file://)\\S*") to "[caminho]",
        Regex("\\+\\d[\\d ()-]{8,18}\\d\\b") to "[telefone]",
        Regex("(?<!\\w)(?:\\d{2}[ -]?)?\\(?\\d{2}\\)?[ -]?9?\\d{4}[ -]\\d{4}\\b") to "[telefone]",
    )

    public fun clean(text: String): String = rules.fold(text) { acc, (pattern, mask) -> pattern.replace(acc, mask) }
}

/** Gera achados identificáveis e acionáveis. Nada é transmitido: o chamador decide o destino. */
public object DiagnosticEngine {
    public fun report(s: EngineSnapshot, extra: List<EngineError> = emptyList()): DiagnosticReport {
        val findings = (inspect(s) + (s.degradations.map { it.error } + listOfNotNull(s.configuration.error) + extra).map { finding(it.code, it.cause) })
            .distinctBy { it.code to it.evidence }
            .sortedWith(compareByDescending<Finding> { it.severity }.thenBy { it.code })
        return DiagnosticReport(
            engineVersion = s.engineVersion, catalogVersion = s.catalogVersion, createdAtMs = s.createdAtMs,
            diagnosed = s.diagnosed, summary = summary(s), findings = findings,
        )
    }

    public fun finding(code: ErrorCode, evidence: String): Finding =
        Finding(code.code, code.severity, code.component, code.message, code.action, Redactor.clean(evidence).take(300))

    private fun inspect(s: EngineSnapshot): List<Finding> = buildList {
        fun add(code: ErrorCode, evidence: String) { add(finding(code, evidence)) }
        val d = s.device
        val hw = s.hardware
        // O estado de cada recurso vem do registro; o perfil só completa a evidência.
        val caps = s.capabilities
        fun items(prefix: String, state: FactState) = caps.items.values.filter { it.id.startsWith(prefix) && it.state == state }.takeIf { it.isNotEmpty() }
        when (d.match) {
            MatchKind.UNREGISTERED_POCO -> add(ErrorCode.DEVICE_UNREGISTERED, "MODEL=${d.modelCode.value} DEVICE=${d.codename.value}")
            MatchKind.CODENAME_ONLY -> add(ErrorCode.DEVICE_UNREGISTERED, "codename ${d.codename.value} conhecido, código ${d.modelCode.value} não cadastrado")
            MatchKind.AMBIGUOUS -> add(ErrorCode.DEVICE_AMBIGUOUS, "candidatos: ${d.candidates.joinToString()}")
            MatchKind.NOT_POCO, MatchKind.SIBLING_OF_POCO -> add(ErrorCode.DEVICE_NOT_POCO, "BRAND=${d.brand.value} MODEL=${d.modelCode.value}")
            MatchKind.NOT_READ -> add(ErrorCode.DATA_INCOMPLETE, "identidade do aparelho")
            MatchKind.EXACT -> Unit
        }
        if (RomSignal.IDENTITY_CONTRADICTION in d.romSignals) {
            add(ErrorCode.DEVICE_CONTRADICTION, "BRAND=${d.brand.value} MODEL=${d.modelCode.value} DEVICE=${d.codename.value}")
        }
        hw.soc.contradiction?.let { add(ErrorCode.DEVICE_CONTRADICTION, it) }
        (d.romSignals - RomSignal.IDENTITY_CONTRADICTION).takeIf { it.isNotEmpty() }?.let { add(ErrorCode.DEVICE_ROM_MODIFIED, it.joinToString()) }
        if (hw.cpu.contradictions.isNotEmpty()) add(ErrorCode.CPU_CONTRADICTION, hw.cpu.contradictions.joinToString())
        items("cpu.", FactState.ERROR)?.let { failed -> add(ErrorCode.CPU_KERNEL_MISMATCH, failed.joinToString { it.name }) }
        val apis = listOf("gpu.opengl-es", "gpu.vulkan").mapNotNull { caps[it] }
        apis.filter { it.state == FactState.ERROR }.forEach { add(if (ErrorCode.GPU_PREVIOUS_CRASH.code in it.restrictions) ErrorCode.GPU_PREVIOUS_CRASH else ErrorCode.GPU_DRIVER_FAILURE, "${it.name}: ${it.evidence}") }
        if (apis.isNotEmpty() && apis.all { it.state == FactState.UNAVAILABLE }) add(ErrorCode.GPU_UNAVAILABLE, "OpenGL ES e Vulkan ausentes")
        if (hw.neural.announced.value != null && hw.neural.discoveryCompleted && hw.neural.status !in setOf(NeuralStatus.AVAILABLE, NeuralStatus.VERIFIED)) {
            add(ErrorCode.NPU_NOT_ACCESSIBLE, "anunciada: ${hw.neural.announced.value}")
        }
        hw.neural.backends.filter { it.failure != null && it.kind != NeuralKind.REFERENCE_CPU }.forEach { add(ErrorCode.NPU_OPERATION_FAILED, "${it.id}: ${it.failure}") }
        if (hw.memory.pressure >= MemoryPressure.LOW) add(ErrorCode.MEMORY_LOW, "disponível: ${hw.memory.availableBytes.value} B, limite: ${hw.memory.lowThresholdBytes.value} B")
        if (caps.state("storage.writable") == FactState.UNAVAILABLE) add(ErrorCode.STORAGE_NOT_WRITABLE, "gravação de teste recusada")
        if (StorageAnalyzer.admit(hw.storage, 0) == StorageAnalyzer.Admission.INSUFFICIENT) add(ErrorCode.STORAGE_INSUFFICIENT, "livre: ${hw.storage.usableBytes.value} B")
        if (s.android.supported == false) add(ErrorCode.ANDROID_UNSUPPORTED, "API ${s.android.apiLevel}")
        if (caps.state("abi.selected") == FactState.UNAVAILABLE) add(ErrorCode.ABI_INCOMPATIBLE, "sistema: ${hw.abi.systemAbis}, pacote: ${hw.abi.packagedAbis}")
        if (s.oem.kind != OemKind.GENERIC && s.oem.version.value == null) add(ErrorCode.OEM_VERSION_UNKNOWN, s.oem.kind.name)
        s.oem.restrictions.firstOrNull { it.id == "background-restricted" && it.active.value == true }?.let { add(ErrorCode.OEM_BACKGROUND_RESTRICTED, it.active.source) }
        items("permission.", FactState.BLOCKED)?.let { denied -> add(ErrorCode.PERMISSION_DENIED, denied.joinToString { it.name }) }
        items("android.", FactState.UNAVAILABLE)?.let { missing -> add(ErrorCode.ANDROID_API_MISSING, missing.joinToString { it.name }) }
        missing(s).takeIf { it.isNotEmpty() }?.let { add(ErrorCode.DATA_INCOMPLETE, it.joinToString()) }
    }

    private fun missing(s: EngineSnapshot): List<String> = listOf(
        "SoC" to s.hardware.soc.code, "núcleos" to s.hardware.cpu.coresConfigured, "RAM física" to s.hardware.memory.physicalBytes,
        "RAM disponível" to s.hardware.memory.availableBytes, "armazenamento" to s.hardware.storage.usableBytes,
        "resolução" to s.hardware.display.widthPx, "GPU" to s.hardware.gpu.renderer,
    ).filter { it.second.value == null }.map { it.first }

    private fun summary(s: EngineSnapshot): Map<String, String> {
        fun v(x: Any?) = x?.toString() ?: "desconhecido"
        val system = "Sistema" to "Android ${v(s.android.release.value)} API ${v(s.android.apiLevel)}, ${s.oem.kind} ${v(s.oem.version.value)}"
        // A versão da MIUI (14.0.5.0) tem o formato de um endereço IP e não passa pela máscara.
        return linkedMapOf(
            "Aparelho" to "${v(s.device.commercialName.value)} (${s.device.match}, ${s.device.homologation})",
            "SoC" to "${v(s.hardware.soc.name.value)} [${v(s.hardware.soc.code.value)}]",
            "GPU" to "${v(s.hardware.gpu.renderer.value)} (GLES ${s.hardware.gpu.openGlEs.stage}, Vulkan ${s.hardware.gpu.vulkan.stage})",
            "NPU" to "${s.hardware.neural.status} (anunciada: ${v(s.hardware.neural.announced.value)})",
            "RAM física" to v(s.hardware.memory.physicalBytes.value?.let { "${it / (1024 * 1024)} MB" }),
            system,
            "Perfil" to "${s.configuration.profile} (limitado por ${s.configuration.limitedBy.joinToString { it.input.name }})",
        ).mapValues { if (it.key == system.first) it.value else Redactor.clean(it.value) }
    }
}
