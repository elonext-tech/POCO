package com.elonext.poco.core.contracts

import kotlinx.serialization.Serializable

@Serializable
public enum class Severity { INFO, WARNING, ERROR, CRITICAL }

/** Os 25 componentes do pilar 01, com o identificador usado na matriz de requisitos. */
@Serializable
public enum class Component(public val id: String, public val title: String) {
    DEVICE_DETECTOR("PE-001", "Device Detector"),
    HARDWARE_PROFILER("PE-002", "Hardware Profiler"),
    SOC_DETECTOR("PE-003", "SoC Detector"),
    CPU_PROFILER("PE-004", "CPU Profiler"),
    GPU_DETECTOR("PE-005", "GPU Detector"),
    NPU_DETECTOR("PE-006", "NPU Detector"),
    RAM_PROFILER("PE-007", "RAM Profiler"),
    STORAGE_PROFILER("PE-008", "Storage Profiler"),
    ANDROID_DETECTOR("PE-009", "Android Detector"),
    HYPEROS_ADAPTER("PE-010", "HyperOS Adapter"),
    MIUI_ADAPTER("PE-011", "MIUI Adapter"),
    ABI_MANAGER("PE-012", "ABI Manager"),
    CAPABILITY_REGISTRY("PE-013", "Capability Registry"),
    COMPATIBILITY_DATABASE("PE-014", "Compatibility Database"),
    PERFORMANCE_PROFILER("PE-015", "Performance Profiler"),
    ADAPTIVE_CONFIGURATION("PE-016", "Adaptive Configuration"),
    RESOURCE_POLICY("PE-017", "Resource Policy Engine"),
    RUNTIME_SELECTOR("PE-018", "Runtime Selector"),
    SAFE_FALLBACK("PE-019", "Safe Fallback"),
    SYSTEM_MONITOR("PE-020", "System Monitor"),
    PERMISSION_DETECTOR("PE-021", "Permission Detector"),
    HARDWARE_ABSTRACTION("PE-022", "Hardware Abstraction"),
    DIAGNOSTIC_ENGINE("PE-023", "Diagnostic Engine"),
    FUTURE_DEVICE_SUPPORT("PE-024", "Future Device Support"),
    VALIDATION_ENGINE("PE-025", "Validation Engine"),
}

/**
 * Códigos estáveis. Um código publicado nunca muda de significado nem é reutilizado;
 * erros novos recebem números novos.
 */
@Serializable
public enum class ErrorCode(
    public val code: String,
    public val component: Component,
    public val severity: Severity,
    public val message: String,
    public val action: String,
) {
    DEVICE_UNREGISTERED("PE-DEV-001", Component.FUTURE_DEVICE_SUPPORT, Severity.INFO,
        "Aparelho POCO ainda não cadastrado no catálogo.",
        "Atualizar o catálogo; o engine segue com perfil provisório e conservador."),
    DEVICE_AMBIGUOUS("PE-DEV-002", Component.DEVICE_DETECTOR, Severity.WARNING,
        "O codename atende a mais de um modelo comercial.",
        "Conferir Build.MODEL e registrar o código do modelo no catálogo."),
    DEVICE_CONTRADICTION("PE-DEV-003", Component.DEVICE_DETECTOR, Severity.WARNING,
        "MODEL, DEVICE e BRAND descrevem aparelhos diferentes.",
        "Tratar a identidade como não confiável; verificar se a ROM foi modificada."),
    DEVICE_ROM_MODIFIED("PE-DEV-004", Component.DEVICE_DETECTOR, Severity.INFO,
        "Há sinais de ROM modificada.",
        "Não assumir recursos de fábrica; confiar apenas em capacidades verificadas."),
    DEVICE_NOT_POCO("PE-DEV-005", Component.DEVICE_DETECTOR, Severity.INFO,
        "O aparelho não se identifica como POCO.",
        "Usar o perfil genérico; não aplicar dados do catálogo POCO."),
    CATALOG_CORRUPTED("PE-CAT-001", Component.COMPATIBILITY_DATABASE, Severity.ERROR,
        "Catálogo ausente, corrompido ou malformado.",
        "Reinstalar ou restaurar o catálogo embutido; o engine opera sem catálogo."),
    CATALOG_SCHEMA_UNSUPPORTED("PE-CAT-002", Component.COMPATIBILITY_DATABASE, Severity.ERROR,
        "Versão de schema do catálogo não suportada.",
        "Atualizar o engine antes de usar este catálogo."),
    CATALOG_SIGNATURE_REJECTED("PE-CAT-003", Component.COMPATIBILITY_DATABASE, Severity.ERROR,
        "Atualização de catálogo recusada: assinatura ou versão inválida.",
        "Baixar novamente de origem oficial; o catálogo anterior permanece ativo."),
    NATIVE_LIBRARY_UNAVAILABLE("PE-NAT-001", Component.ABI_MANAGER, Severity.ERROR,
        "A biblioteca nativa não carregou.",
        "Verificar a ABI instalada; o engine usa a implementação Kotlin."),
    CPU_CONTRADICTION("PE-CPU-001", Component.CPU_PROFILER, Severity.WARNING,
        "Fontes de recursos da CPU discordam entre si.",
        "Usar apenas a interseção das fontes."),
    CPU_KERNEL_MISMATCH("PE-CPU-002", Component.CPU_PROFILER, Severity.ERROR,
        "Uma rotina otimizada devolveu resultado diferente da rotina básica.",
        "Rotina desativada nesta sessão; usar CPU básica."),
    GPU_UNAVAILABLE("PE-GPU-001", Component.GPU_DETECTOR, Severity.WARNING,
        "Nenhuma API gráfica utilizável foi encontrada.",
        "Usar CPU."),
    GPU_DRIVER_FAILURE("PE-GPU-002", Component.GPU_DETECTOR, Severity.ERROR,
        "O driver gráfico falhou na inicialização ou na operação de teste.",
        "Backend de GPU desativado; usar CPU e repetir o diagnóstico após atualizar o sistema."),
    GPU_PREVIOUS_CRASH("PE-GPU-003", Component.GPU_DETECTOR, Severity.ERROR,
        "O diagnóstico de GPU anterior terminou com queda do processo.",
        "Diagnóstico de GPU bloqueado para este build do sistema."),
    NPU_NOT_ACCESSIBLE("PE-NPU-001", Component.NPU_DETECTOR, Severity.INFO,
        "NPU anunciada, mas sem backend acessível ao aplicativo.",
        "Usar CPU ou GPU verificada; reavaliar com o provider do fabricante no pilar 02."),
    NPU_OPERATION_FAILED("PE-NPU-002", Component.NPU_DETECTOR, Severity.WARNING,
        "O backend neural é acessível, mas falhou na operação de teste.",
        "Backend neural desativado; usar CPU."),
    MEMORY_LOW("PE-MEM-001", Component.RAM_PROFILER, Severity.WARNING,
        "O Android informa pouca memória disponível.",
        "Suspender operações custosas e liberar caches."),
    STORAGE_INSUFFICIENT("PE-STO-001", Component.STORAGE_PROFILER, Severity.WARNING,
        "Espaço insuficiente para a operação solicitada.",
        "Pedir ao usuário que libere espaço; não iniciar downloads."),
    STORAGE_NOT_WRITABLE("PE-STO-002", Component.STORAGE_PROFILER, Severity.ERROR,
        "O diretório privado do aplicativo não aceitou escrita.",
        "Operar somente em memória e orientar o usuário a verificar o armazenamento."),
    ANDROID_API_MISSING("PE-AND-001", Component.ANDROID_DETECTOR, Severity.INFO,
        "API indisponível nesta versão do Android.",
        "Usar a estratégia alternativa registrada para a capacidade."),
    ANDROID_UNSUPPORTED("PE-AND-002", Component.ANDROID_DETECTOR, Severity.CRITICAL,
        "Versão do Android abaixo da mínima suportada.",
        "Não habilitar recursos; informar incompatibilidade."),
    OEM_VERSION_UNKNOWN("PE-OEM-001", Component.MIUI_ADAPTER, Severity.INFO,
        "Não foi possível identificar a versão da interface do fabricante.",
        "Aplicar o comportamento conservador do adaptador."),
    OEM_BACKGROUND_RESTRICTED("PE-OEM-002", Component.HYPEROS_ADAPTER, Severity.WARNING,
        "O sistema restringe a execução em segundo plano deste aplicativo.",
        "Orientar o usuário nas configurações; não tentar contornar."),
    ABI_INCOMPATIBLE("PE-ABI-001", Component.ABI_MANAGER, Severity.ERROR,
        "Nenhuma ABI do sistema é atendida pelas bibliotecas nativas do pacote.",
        "Instalar o pacote que contém a ABI do aparelho."),
    PERMISSION_DENIED("PE-PRM-001", Component.PERMISSION_DETECTOR, Severity.INFO,
        "Permissão necessária não concedida.",
        "Manter o recurso desligado; pedir somente em contexto e sem insistência."),
    BACKEND_NONE("PE-RUN-001", Component.RUNTIME_SELECTOR, Severity.ERROR,
        "Nenhum backend compatível com a operação.",
        "Recusar a operação e informar o motivo."),
    BACKEND_DISABLED("PE-RUN-002", Component.SAFE_FALLBACK, Severity.WARNING,
        "Backend desativado após falhas repetidas.",
        "Usar o próximo backend verificado; reavaliar após o intervalo de proteção."),
    BACKEND_FAILED("PE-RUN-003", Component.RUNTIME_SELECTOR, Severity.WARNING,
        "O backend selecionado falhou durante a execução.",
        "O próximo backend compatível foi usado."),
    TIMEOUT("PE-SYS-001", Component.SAFE_FALLBACK, Severity.WARNING,
        "A operação excedeu o tempo limite.",
        "Resultado parcial; repetir sob demanda, sem laço automático."),
    INITIALIZATION_FAILED("PE-SYS-002", Component.SAFE_FALLBACK, Severity.ERROR,
        "Falha ao inicializar um componente.",
        "Componente em modo degradado; ver a causa registrada."),
    DATA_INCOMPLETE("PE-SYS-003", Component.DIAGNOSTIC_ENGINE, Severity.WARNING,
        "Há informações que o sistema não forneceu.",
        "Tratar como desconhecido; não preencher por suposição."),
    MEMORY_EXHAUSTED("PE-SYS-004", Component.SAFE_FALLBACK, Severity.CRITICAL,
        "Memória esgotada durante a operação.",
        "Reduzir o perfil e não repetir a operação nesta sessão."),
    CONFIGURATION_INVALID("PE-CFG-001", Component.ADAPTIVE_CONFIGURATION, Severity.ERROR,
        "Falha ao calcular a configuração adaptativa.",
        "Configuração Ultra Lite aplicada."),
    CACHE_INVALID("PE-CFG-002", Component.CAPABILITY_REGISTRY, Severity.INFO,
        "Perfil armazenado inválido ou de outra versão do sistema.",
        "O perfil foi descartado e refeito."),
    ;

    public companion object {
        public fun fromCode(code: String): ErrorCode? = entries.firstOrNull { it.code == code }
    }
}

/** Falha tipada, com causa resumida (somente tipo e mensagem técnica; nunca dados do usuário). */
@Serializable
public data class EngineError(val code: ErrorCode, val cause: String = "") {
    public companion object {
        public fun of(code: ErrorCode, t: Throwable): EngineError =
            EngineError(code, (t::class.java.simpleName + ": " + (t.message ?: "")).take(200))
    }
}

/** Resultado explícito: êxito, êxito degradado (com motivo) ou falha. */
public sealed interface Outcome<out T> {
    public data class Ok<T>(val value: T) : Outcome<T>
    public data class Degraded<T>(val value: T, val error: EngineError) : Outcome<T>
    public data class Failed(val error: EngineError) : Outcome<Nothing>

    public fun valueOrNull(): T? = when (this) {
        is Ok -> value
        is Degraded -> value
        is Failed -> null
    }

    public fun errorOrNull(): EngineError? = when (this) {
        is Ok -> null
        is Degraded -> error
        is Failed -> error
    }
}
