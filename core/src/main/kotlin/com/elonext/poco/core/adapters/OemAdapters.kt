package com.elonext.poco.core.adapters

import com.elonext.poco.core.contracts.BackgroundState
import com.elonext.poco.core.contracts.BuildInfo
import com.elonext.poco.core.contracts.Confidence
import com.elonext.poco.core.contracts.Fact
import com.elonext.poco.core.contracts.OemAdapter
import com.elonext.poco.core.contracts.OemKind
import com.elonext.poco.core.contracts.OemProfile
import com.elonext.poco.core.contracts.OemRestriction
import com.elonext.poco.core.contracts.PublicProperty

/** Parte comum: leitura de estado por APIs públicas e orientações. Nenhum adaptador altera configuração. */
internal object OemCommon {
    val INCREMENTAL = Regex("^(OS|V)(\\d+(?:\\.\\d+)+)(?:\\.([A-Z0-9]{7}))?", RegexOption.IGNORE_CASE)

    /** Letras 4 e 5 do sufixo do build (ex.: VNA**MI**XM). Só regiões conhecidas são aceitas. */
    private val REGIONS = mapOf(
        "MI" to "GLOBAL", "IN" to "INDIA", "EU" to "EUROPE", "RU" to "RUSSIA", "ID" to "INDONESIA",
        "TR" to "TURKEY", "TW" to "TAIWAN", "CN" to "CHINA", "JP" to "JAPAN", "KR" to "KOREA",
    )

    fun region(build: BuildInfo): Fact<String> {
        val incremental = build.properties[PublicProperty.HYPEROS_INCREMENTAL] ?: build.incremental
        val suffix = INCREMENTAL.find(incremental)?.groupValues?.get(3)?.uppercase().orEmpty()
        val region = suffix.takeIf { it.length == 7 }?.substring(3, 5)?.let(REGIONS::get)
        return if (region == null) Fact.unknown("sufixo regional não identificado")
        else Fact.detected(region, "Build.VERSION.INCREMENTAL", Confidence.MEDIUM)
    }

    fun restrictions(state: BackgroundState, oemName: String?): List<OemRestriction> = buildList {
        add(OemRestriction(
            "battery-optimization",
            Fact.ofNullable(state.ignoringBatteryOptimizations?.not(), "PowerManager.isIgnoringBatteryOptimizations"),
            "Configurações > Bateria: escolha 'Sem restrições' para o aplicativo, se quiser recursos em segundo plano.",
        ))
        add(OemRestriction(
            "background-restricted",
            Fact.ofNullable(state.backgroundRestricted, "ActivityManager.isBackgroundRestricted"),
            "Informações do app > Bateria: permita uso em segundo plano.",
        ))
        add(OemRestriction(
            "standby-bucket-limited",
            // RARE = 40, RESTRICTED = 45
            Fact.ofNullable(state.standbyBucket?.let { it >= 40 }, "UsageStatsManager.getAppStandbyBucket"),
            "O Android reduz tarefas de aplicativos pouco usados; o uso normal do aplicativo desfaz a restrição.",
        ))
        add(OemRestriction(
            "power-save",
            Fact.ofNullable(state.powerSaveMode, "PowerManager.isPowerSaveMode"),
            "A economia de bateria está sob controle do usuário; o engine reduz o próprio consumo.",
        ))
        add(OemRestriction(
            "notifications-disabled",
            Fact.ofNullable(state.notificationsEnabled?.not(), "NotificationManager.areNotificationsEnabled"),
            "Notificações são necessárias para serviços visíveis; peça somente quando o recurso for ligado.",
        ))
        if (oemName != null) {
            add(OemRestriction("autostart", Fact.unknown("sem API pública"),
                "$oemName: em Segurança > Permissões > Início automático, o usuário decide se o aplicativo pode iniciar sozinho."))
            add(OemRestriction("lock-screen-cleanup", Fact.unknown("sem API pública"),
                "$oemName: o sistema pode encerrar aplicativos ao bloquear a tela; fixar o aplicativo nos recentes reduz isso."))
        }
    }

    val FORCE_STOP = "Depois de 'Forçar parada', nada roda até o usuário abrir o aplicativo novamente."
}

/** ro.miui.ui.version.name = V816 (ou superior) identifica o HyperOS mesmo sem as propriedades novas. */
internal fun miuiCode(build: BuildInfo): Int? =
    build.properties[PublicProperty.MIUI_NAME]?.trim()?.removePrefix("V")?.removePrefix("v")?.toIntOrNull()
        // Sem propriedades (biblioteca nativa ausente), o incremental "V816.0.5.0..." ainda denuncia o HyperOS 1.
        ?: build.incremental.takeIf { isXiaomiGroup(build) }?.let { INCREMENTAL_CODE.find(it)?.groupValues?.get(1)?.toIntOrNull() }

private val INCREMENTAL_CODE = Regex("^V(\\d{3,})\\.", RegexOption.IGNORE_CASE)

private fun isXiaomiGroup(b: BuildInfo) = b.manufacturer.trim().lowercase() in setOf("xiaomi", "poco", "redmi")

public class HyperOsAdapter : OemAdapter {
    override val kind: OemKind = OemKind.HYPEROS

    override fun matches(build: BuildInfo): Boolean =
        version(build) != null || (miuiCode(build) ?: 0) >= HYPEROS_MIUI_CODE

    private fun version(build: BuildInfo): String? =
        listOfNotNull(
            build.properties[PublicProperty.HYPEROS_INCREMENTAL],
            build.incremental,
            build.properties[PublicProperty.HYPEROS_NAME],
        ).firstNotNullOfOrNull { VERSION.find(it.trim())?.groupValues?.get(1) }

    override fun profile(build: BuildInfo, state: BackgroundState): OemProfile = OemProfile(
        kind = kind,
        version = Fact.ofNullable(version(build), "propriedades públicas do HyperOS"),
        region = OemCommon.region(build),
        restrictions = OemCommon.restrictions(state, "HyperOS"),
        limitations = listOf(
            OemCommon.FORCE_STOP,
            "Início automático e limpeza ao bloquear a tela não têm API pública: estado UNKNOWN.",
            "Após suspensão longa, alarmes e trabalhos podem atrasar; recursos devem retomar estado persistido.",
        ),
    )

    private companion object {
        const val HYPEROS_MIUI_CODE = 816
        val VERSION = Regex("^OS(\\d+(?:\\.\\d+)*)", RegexOption.IGNORE_CASE)
    }
}

public class MiuiAdapter : OemAdapter {
    override val kind: OemKind = OemKind.MIUI

    override fun matches(build: BuildInfo): Boolean {
        val code = miuiCode(build)
        return when {
            code != null -> code < 816
            build.properties.containsKey(PublicProperty.MIUI_NAME) || build.properties.containsKey(PublicProperty.MIUI_CODE) -> true
            else -> isXiaomiGroup(build) && VERSION.containsMatchIn(build.incremental)
        }
    }

    override fun profile(build: BuildInfo, state: BackgroundState): OemProfile {
        val version = VERSION.find(build.incremental)?.groupValues?.get(1)
            ?: miuiCode(build)?.toString()?.let { if (it.length == 3) it.take(2) + "." + it.last() else it }
        return OemProfile(
            kind = kind,
            version = version?.let { Fact.detected(it, "Build.VERSION.INCREMENTAL/ro.miui.ui.version.name", Confidence.MEDIUM) }
                ?: Fact.unknown("versão da MIUI não identificável"),
            region = OemCommon.region(build),
            restrictions = OemCommon.restrictions(state, "MIUI"),
            limitations = listOf(
                OemCommon.FORCE_STOP,
                "Início automático, exibição na tela de bloqueio e janelas em segundo plano não têm API pública: estado UNKNOWN.",
                "Aparelhos com pouca memória encerram processos em segundo plano com mais frequência.",
            ),
        )
    }

    private companion object {
        val VERSION = Regex("^V(\\d+(?:\\.\\d+)+)", RegexOption.IGNORE_CASE)
    }
}

public class GenericAndroidFallback : OemAdapter {
    override val kind: OemKind = OemKind.GENERIC
    override fun matches(build: BuildInfo): Boolean = true
    override fun profile(build: BuildInfo, state: BackgroundState): OemProfile = OemProfile(
        kind = kind,
        version = Fact.unknown("interface do fabricante não identificada"),
        region = Fact.unknown(),
        restrictions = OemCommon.restrictions(state, null),
        limitations = listOf(OemCommon.FORCE_STOP),
    )
}

/** Escolhe o primeiro adaptador que reconhece o sistema; o genérico garante que sempre há um. */
public class OemAdapters(
    private val specific: List<OemAdapter> = listOf(HyperOsAdapter(), MiuiAdapter()),
    private val fallback: OemAdapter = GenericAndroidFallback(),
) {
    public fun select(build: BuildInfo): OemAdapter = specific.firstOrNull { it.matches(build) } ?: fallback
}
