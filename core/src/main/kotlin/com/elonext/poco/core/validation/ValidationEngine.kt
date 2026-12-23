package com.elonext.poco.core.validation

import com.elonext.poco.core.EngineSnapshot
import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.catalog.PocoCatalog
import com.elonext.poco.core.contracts.Component
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.Homologation
import com.elonext.poco.core.contracts.MatchKind
import com.elonext.poco.core.contracts.NeuralKind
import com.elonext.poco.core.contracts.NeuralStatus
import com.elonext.poco.core.contracts.OemKind
import com.elonext.poco.core.diagnostics.DiagnosticEngine
import com.elonext.poco.core.policy.ConfigInput
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourcePolicyEngine
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.BasicCpuRuntime
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.RuntimeCapabilities
import com.elonext.poco.core.runtime.RuntimeProvider
import com.elonext.poco.core.runtime.RuntimeSelector
import com.elonext.poco.core.runtime.SelectionContext
import com.elonext.poco.core.system.EnginePermission
import com.elonext.poco.core.system.PermissionStatus
import kotlinx.serialization.Serializable

@Serializable
public enum class CheckResult { PASS, FAIL, NOT_EVALUATED }

@Serializable
public data class Check(val component: Component, val rule: String, val result: CheckResult, val evidence: String)

@Serializable
public data class ComponentValidation(val component: Component, val result: CheckResult, val checks: List<Check>)

@Serializable
public data class ValidationReport(val components: List<ComponentValidation>) {
    val failures: List<Check> get() = components.flatMap { it.checks }.filter { it.result == CheckResult.FAIL }
    public fun of(component: Component): ComponentValidation = components.first { it.component == component }
}

/**
 * Confere um resultado pronto sem usar os detectores que o produziram: cada regra recalcula ou cruza
 * dados entre componentes. NOT_EVALUATED nunca conta como aprovado.
 */
public object ValidationEngine {
    public fun validate(s: EngineSnapshot, catalog: PocoCatalog): ValidationReport {
        val checks = Checks(s, catalog).run()
        return ValidationReport(Component.entries.map { c ->
            val own = checks.filter { it.component == c }
            val result = when {
                own.any { it.result == CheckResult.FAIL } -> CheckResult.FAIL
                own.none { it.result == CheckResult.PASS } -> CheckResult.NOT_EVALUATED
                else -> CheckResult.PASS
            }
            ComponentValidation(c, result, own)
        })
    }

    private class Checks(private val s: EngineSnapshot, private val catalog: PocoCatalog) {
        private val out = mutableListOf<Check>()
        private val hw = s.hardware

        private fun check(c: Component, rule: String, ok: Boolean?, evidence: Any?) {
            out += Check(c, rule, when (ok) { true -> CheckResult.PASS; false -> CheckResult.FAIL; null -> CheckResult.NOT_EVALUATED }, evidence.toString())
        }

        fun run(): List<Check> {
            device(); hardware(); policy(); system()
            return out
        }

        private fun device() {
            val d = s.device
            val entry = d.catalogId?.let(catalog::device)
            check(Component.DEVICE_DETECTOR, "Nome comercial atribuído pelo catálogo confere com a entrada citada",
                if (d.catalogId == null) null else entry != null && entry.name == d.commercialName.value, d.catalogId)
            check(Component.DEVICE_DETECTOR, "Sem entrada no catálogo, nenhum nome com confiança acima de LOW",
                d.catalogId != null || d.commercialName.confidence <= com.elonext.poco.core.contracts.Confidence.LOW, d.commercialName)
            check(Component.FUTURE_DEVICE_SUPPORT, "Aparelho desconhecido não é homologado",
                d.match == MatchKind.EXACT || d.homologation == Homologation.NOT_HOMOLOGATED, "${d.match}/${d.homologation}")
            check(Component.FUTURE_DEVICE_SUPPORT, "SoC desconhecido limita o perfil a BALANCED",
                hw.soc.recognized || s.configuration.profile <= PerformanceProfile.BALANCED, s.configuration.profile)
            check(Component.COMPATIBILITY_DATABASE, "Catálogo carregado e com a versão registrada no perfil",
                catalog.document.devices.isNotEmpty() && catalog.version == s.catalogVersion, catalog.version)
            check(Component.COMPATIBILITY_DATABASE, "Nenhuma entrada declara homologação física sem registro",
                catalog.document.devices.none { it.homologation == Homologation.PHYSICAL && "physical" !in it.sources }, catalog.document.devices.size)
            check(Component.SOC_DETECTOR, "SoC reconhecido existe no catálogo e sem contradição",
                if (!hw.soc.recognized) null else catalog.soc(hw.soc.catalogId) != null && hw.soc.contradiction == null, hw.soc.contradiction ?: hw.soc.catalogId)
            check(Component.SOC_DETECTOR, "SoC desconhecido não recebe nome nem recursos anunciados",
                hw.soc.recognized || (hw.soc.name.value == null && hw.soc.announcedNpu.value == null && hw.soc.announcedGpu.value == null), hw.soc.code)
        }

        private fun hardware() {
            check(Component.HARDWARE_PROFILER, "Schema do perfil suportado", hw.schemaVersion == com.elonext.poco.core.contracts.HardwareProfile.SCHEMA_VERSION, hw.schemaVersion)
            check(Component.HARDWARE_PROFILER, "Periféricos sem identificadores repetidos", hw.peripherals.map { it.id }.toSet().size == hw.peripherals.size, hw.peripherals.size)
            check(Component.HARDWARE_PROFILER, "Câmera e microfone somente detectados, nunca acionados",
                hw.peripherals.filter { it.id.startsWith("camera") || it.id.startsWith("audio.microphone") }.none { it.state == FactState.VERIFIED }, "sem estado VERIFIED")
            val cpu = hw.cpu
            check(Component.CPU_PROFILER, "Recursos em contradição não são usados", cpu.contradictions.none { cpu.has(it) }, cpu.contradictions)
            check(Component.CPU_PROFILER, "Rotina ativa corresponde a recurso confirmado", kernelFeature(cpu.activeKernel)?.let { cpu.has(it) } ?: true, cpu.activeKernel)
            val online = cpu.coresOnline.value
            val configured = cpu.coresConfigured.value
            check(Component.CPU_PROFILER, "Núcleos online não excedem os configurados", if (online == null || configured == null) null else online <= configured, "$online/$configured")
            val apis = listOf(hw.gpu.openGlEs, hw.gpu.vulkan)
            check(Component.GPU_DETECTOR, "Operação comprovada somente após diagnóstico", s.diagnosed || apis.none { it.stage == GraphicsStage.OPERATION_VERIFIED }, apis.map { it.stage })
            check(Component.GPU_DETECTOR, "GPU detectada tem renderer lido do driver",
                hw.gpu.family.state != FactState.DETECTED || hw.gpu.renderer.state == FactState.DETECTED, hw.gpu.renderer)
            val n = hw.neural
            check(Component.NPU_DETECTOR, "NPU funcional exige operação específica comprovada",
                n.status != NeuralStatus.VERIFIED || n.backends.any { it.kind != NeuralKind.REFERENCE_CPU && it.verifiedOperations.isNotEmpty() }, n.status)
            check(Component.NPU_DETECTOR, "Anúncio do fabricante não vira disponibilidade",
                n.status !in setOf(NeuralStatus.AVAILABLE, NeuralStatus.VERIFIED) || n.backends.any { it.kind != NeuralKind.REFERENCE_CPU && it.access.carriesValue }, n.announced)
            val m = hw.memory
            val physical = m.physicalBytes.value
            val nominal = m.nominalGb.value
            check(Component.RAM_PROFILER, "Memória física compatível com a capacidade comercial (sem somar expansão virtual)",
                if (physical == null || nominal == null) null else physical <= (nominal + 1L) shl 30, "$physical B / $nominal GB, swap ${m.swapBytes.value}")
            check(Component.RAM_PROFILER, "Memória disponível não excede a física",
                if (physical == null || m.availableBytes.value == null) null else m.availableBytes.value <= physical, m.availableBytes)
            check(Component.STORAGE_PROFILER, "Espaço utilizável não excede o total",
                if (hw.storage.totalBytes.value == null || hw.storage.usableBytes.value == null) null else hw.storage.usableBytes.value <= hw.storage.totalBytes.value, hw.storage.usableBytes)
            val abi = hw.abi
            check(Component.ABI_MANAGER, "ABI selecionada existe no sistema e no pacote",
                abi.selected.value == null || (abi.selected.value in abi.systemAbis && abi.selected.value in abi.packagedAbis), abi.selected)
            check(Component.ANDROID_DETECTOR, "Recursos por versão coerentes com o nível de API",
                s.android.apiLevel?.let { api -> s.android.features.all { (f, on) -> on == (api >= f.minApi) } }, "API ${s.android.apiLevel}")
        }

        private fun policy() {
            val c = s.configuration
            check(Component.ADAPTIVE_CONFIGURATION, "Perfil não ultrapassa nenhum teto", c.ceilings.all { c.profile <= it.max }, c.limitedBy)
            check(Component.ADAPTIVE_CONFIGURATION, "Decisão considera todas as entradas obrigatórias",
                c.error != null || c.ceilings.map { it.input }.containsAll(ConfigInput.entries - ConfigInput.HYSTERESIS - ConfigInput.FAIL_SAFE), c.ceilings.size)
            val p = s.policy
            val cores = hw.cpu.coresConfigured.value
            check(Component.RESOURCE_POLICY, "Concorrência dentro dos núcleos existentes", if (cores == null) p.maxConcurrency == 1 else p.maxConcurrency <= cores, p.maxConcurrency)
            check(Component.RESOURCE_POLICY, "Orçamento de memória abaixo de um quarto da RAM física",
                hw.memory.physicalBytes.value?.let { p.memoryBudgetMb.toLong() shl 20 <= it / 4 }, p.memoryBudgetMb)
            check(Component.RESOURCE_POLICY, "Condição de suspensão ativa zera operações custosas",
                ResourcePolicyEngine.activeConditions(s.state).none { it in p.suspendWhen } || p.maxHeavyOperations == 0, p.restrictions)
            val selection = RuntimeSelector.select(Operation.DOT_I8, PROBES,
                SelectionContext(s.capabilities, p, hw.abi.selected.value, null))
            check(Component.RUNTIME_SELECTOR, "Todo backend selecionável foi comprovado; CPU básica sempre presente",
                Backend.CPU_BASIC in selection.order && selection.order.all { it == Backend.CPU_BASIC || s.capabilities.verified(RuntimeCapabilities.id(it, Operation.DOT_I8)) }, selection.order)
            check(Component.SAFE_FALLBACK, "Toda degradação tem causa e alternativa", s.degradations.all { it.fallback.isNotBlank() }, s.degradations.size)
        }

        private fun system() {
            val caps = s.capabilities
            check(Component.CAPABILITY_REGISTRY, "Schema suportado e registro preenchido",
                caps.schemaVersion == CapabilitySnapshot.SCHEMA_VERSION && caps.items.isNotEmpty() && caps.items.all { (k, v) -> k == v.id }, caps.items.size)
            check(Component.CAPABILITY_REGISTRY, "Registro concorda com o perfil de CPU",
                CpuFeature.entries.all { caps.state("cpu." + it.name.lowercase()) == (hw.cpu.features[it] ?: FactState.UNKNOWN) }, "cpu.*")
            check(Component.HARDWARE_ABSTRACTION, "Perfis essenciais presentes por contrato", hw.abi.systemAbis.isNotEmpty() || s.degradations.isNotEmpty(), hw.abi.systemAbis)
            val oem = s.oem
            check(Component.HYPEROS_ADAPTER, "Recursos sem API pública permanecem UNKNOWN",
                if (oem.kind != OemKind.HYPEROS) null else oem.restrictions.filter { it.id in NO_API }.all { it.active.state == FactState.UNKNOWN }, oem.kind)
            check(Component.MIUI_ADAPTER, "Recursos sem API pública permanecem UNKNOWN",
                if (oem.kind != OemKind.MIUI) null else oem.restrictions.filter { it.id in NO_API }.all { it.active.state == FactState.UNKNOWN }, oem.kind)
            check(Component.PERMISSION_DETECTOR, "Permissão negada não aparece como capacidade utilizável",
                EnginePermission.entries.all { p ->
                    s.permissions.entries[p] == PermissionStatus.GRANTED || !caps.usable("permission." + p.name.lowercase().replace('_', '-'))
                }, s.permissions.entries.values.groupingBy { it }.eachCount())
            check(Component.SYSTEM_MONITOR, "Estado do sistema dentro dos limites", s.state.batteryPercent?.let { it in 0..100 }, s.state.batteryPercent)
            val report = DiagnosticEngine.report(s)
            check(Component.DIAGNOSTIC_ENGINE, "Achados usam códigos estáveis e trazem ação",
                report.findings.all { ErrorCode.fromCode(it.code) != null && it.action.isNotBlank() }, report.findings.size)
            check(Component.PERFORMANCE_PROFILER, "Etapas do engine cronometradas", if (s.timingsMs.isEmpty()) null else s.timingsMs.values.all { it >= 0 }, s.timingsMs)
            check(Component.VALIDATION_ENGINE, "Todos os componentes têm ao menos uma regra",
                (Component.entries - Component.VALIDATION_ENGINE).all { c -> out.any { it.component == c } }, out.size)
        }

        private fun kernelFeature(kernel: String): CpuFeature? = when (kernel) {
            "neon" -> CpuFeature.NEON
            "dotprod" -> CpuFeature.DOTPROD
            "i8mm" -> CpuFeature.I8MM
            else -> null
        }
    }

    private val NO_API = setOf("autostart", "lock-screen-cleanup")

    /** Providers inertes: a validação exercita a regra de seleção, nunca o hardware. */
    private val PROBES: List<RuntimeProvider> = Backend.entries.map { b ->
        if (b == Backend.CPU_BASIC) BasicCpuRuntime else object : RuntimeProvider {
            override val backend = b
            override fun supports(operation: Operation) = true
            override fun dotI8(a: ByteArray, b: ByteArray): Int = error("não executável")
        }
    }
}
