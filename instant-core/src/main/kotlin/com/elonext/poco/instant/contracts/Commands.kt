package com.elonext.poco.instant.contracts

import kotlinx.serialization.Serializable

/** Catálogo versionado em JSON. Um pacote novo acrescenta comandos sem recompilar o núcleo. */
@Serializable
public data class CommandPack(
    val version: Int,
    /** Classes de sinônimos usadas nas frases: `<abrir> {app}` aceita qualquer palavra de `words["abrir"]`. */
    val words: Map<String, List<String>> = emptyMap(),
    val commands: List<CommandDefinition>,
)

@Serializable
public data class CommandDefinition(
    val id: String,
    /**
     * Texto já normalizado. `<classe>` usa sinônimos, `[opcional]` pode faltar, `{nome}` captura um parâmetro, `{nome!}` só aceita
     * nome conhecido, `{nome=100}` fixa o valor e `*`, permitido só em comando protegido, aceita qualquer resto.
     */
    val phrases: List<String>,
    val parameters: List<ParameterSpec> = emptyList(),
    /** Permissões do Android que o executor usa; vazio quando nenhuma é necessária. */
    val permissions: List<String> = emptyList(),
    val risk: RiskLevel = RiskLevel.SIMPLE,
    val executor: ExecutorKind,
    /** Valores fixos do executor, por exemplo `{"panel": "WIFI"}`. */
    val arguments: Map<String, String> = emptyMap(),
    val minSdk: Int = 27,
    /** Recursos do aparelho usados, para consulta. Quem confere é o executor, na hora: a lista não bloqueia nada. */
    val dependencies: List<String> = emptyList(),
    /** Modelos de resposta: `dispatched`, `confirmed` e `confirm`; `{nome}` recebe o parâmetro. */
    val responses: Map<String, String> = emptyMap(),
)

@Serializable
public data class ParameterSpec(
    val name: String,
    val type: ParameterType,
    val required: Boolean = true,
    val min: Double? = null,
    val max: Double? = null,
)

@Serializable
public enum class ParameterType { TEXT, NUMBER, PERCENT, DURATION, CLOCK, STREAM }

@Serializable
public enum class ExecutorKind {
    APP, PANEL, LIGHT, VOLUME, MEDIA, TIMER, ALARM, DIAL, LINK, MESSAGE, UTILITY, CONTROL,

    /** Reconhecido para poder recusar ou explicar; nenhum código executa. */
    NONE,
}

/** Aplicativo conhecido pelo dicionário. [packages] só contém nomes de pacote reais, na ordem de preferência. */
@Serializable
public data class KnownApp(val id: String, val name: String, val aliases: List<String>, val packages: List<String>)

/** [exact] é falso quando só a semelhança do texto levou ao aplicativo. */
public data class AppMatch(val app: KnownApp, val exact: Boolean, val similarity: Float = 1f)

/** Dicionário de apelidos. */
public fun interface AppNames { public fun find(name: String): List<AppMatch> }

/** Semelhança entre dois textos já normalizados, de 0 a 1. */
public fun interface Similarity { public fun of(a: String, b: String): Float }

public sealed interface AppResolution {
    public data class Found(val app: InstalledApp, val match: MatchKind) : AppResolution

    /** Mais de um instalado atende, por exemplo Free Fire e Free Fire MAX. */
    public data class Several(val apps: List<InstalledApp>) : AppResolution
    public data class Disabled(val app: InstalledApp) : AppResolution

    /** [name] é o nome do dicionário, ou null quando o aplicativo é desconhecido. */
    public data class NotInstalled(val name: String?) : AppResolution
}
