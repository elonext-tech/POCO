package com.elonext.poco.instant.contracts

import kotlinx.serialization.Serializable

/** O que o celular sabe fazer. Cada ação chega ao executor já interpretada, validada e autorizada. */
public sealed interface Action {
    public data class OpenApp(val app: InstalledApp) : Action
    public data class OpenPanel(val panel: SystemPanel) : Action
    public data class Flashlight(val on: Boolean) : Action
    public data class Volume(val stream: AudioStream, val change: VolumeChange) : Action
    public data class Media(val command: MediaCommand) : Action
    public data class Timer(val seconds: Long) : Action
    public data class Alarm(val hour: Int, val minute: Int) : Action

    /** Abre o discador com o número preenchido; quem liga é o usuário. */
    public data class Dial(val number: String?) : Action { override fun toString(): String = "Dial(${if (number == null) "vazio" else "com número"})" }

    /** Destino já conferido pela política de links; ver `deeplink`. */
    public data class OpenLink(val link: SafeLink) : Action
}

@Serializable
public enum class SystemPanel { SETTINGS, CAMERA, WIFI, BLUETOOTH, ALARMS, SOUND, DISPLAY, BATTERY }

@Serializable
public enum class AudioStream { MEDIA, CALL, NOTIFICATION, ALARM }

@Serializable
public enum class MediaCommand { PLAY, PAUSE, NEXT, PREVIOUS }

public sealed interface VolumeChange {
    /** Níveis do próprio aparelho; negativo diminui. */
    public data class Step(val levels: Int) : VolumeChange
    public data class Percent(val value: Int) : VolumeChange { init { require(value in 0..100) { "percent=$value" } } }

    /** Pontos percentuais sobre o volume atual: "aumenta 10%". */
    public data class Points(val value: Int) : VolumeChange { init { require(value in -100..100 && value != 0) { "points=$value" } } }
    public data object Mute : VolumeChange
    public data object Unmute : VolumeChange
}

public data class InstalledApp(val packageName: String, val label: String, val enabled: Boolean = true)

/** Só a política de links cria um destino; nenhum texto recebido vira link diretamente. */
public class SafeLink internal constructor(public val uri: String, public val packageName: String?) {
    override fun equals(other: Any?): Boolean = other is SafeLink && uri == other.uri && packageName == other.packageName
    override fun hashCode(): Int = 31 * uri.hashCode() + packageName.hashCode()
    override fun toString(): String = "SafeLink(${uri.substringBefore('?')})"
}

/** O que se sabe depois de tentar. Só [CONFIRMED] é prova de efeito; [DISPATCHED] diz apenas que o Android aceitou o pedido. */
@Serializable
public enum class ActionState { CONFIRMED, DISPATCHED, NEEDS_USER, UNAVAILABLE, DENIED, FAILED }

public data class ActionResult(
    val state: ActionState,
    /** Obrigatório quando a ação não foi feita. */
    val reason: ActionReason? = null,
    /** Valor lido do sistema depois da ação, por exemplo o volume efetivo em porcentagem. */
    val observed: Int? = null,
    /** Detalhe técnico para o diagnóstico; nunca contém texto do usuário. */
    val detail: String = "",
) {
    init {
        require(reason != null || state == ActionState.CONFIRMED || state == ActionState.DISPATCHED) { "$state exige motivo" }
    }
    val done: Boolean get() = state == ActionState.CONFIRMED || state == ActionState.DISPATCHED

    /** Parte da execução gasta esperando a prova do efeito, depois que o Android já tinha aceitado o pedido. */
    public var confirmationNs: Long = 0
        private set
    public fun provenAfter(ns: Long): ActionResult = copy().also { it.confirmationNs = ns }
}

@Serializable
public enum class ActionReason {
    APP_NOT_INSTALLED, APP_DISABLED, NOT_LAUNCHABLE, BACKGROUND_RESTRICTED, NO_HARDWARE, HARDWARE_BUSY, NO_HANDLER,
    VOLUME_FIXED, AT_LIMIT, POLICY_PROTECTED, PERMISSION_MISSING, NO_MEDIA_SESSION, OPENED_SYSTEM_SCREEN, UNSUPPORTED_VERSION, SYSTEM_ERROR, TIMEOUT
}

/** Implementado no Android. Nunca lança exceção prevista: devolve [ActionResult]. */
public interface ActionExecutor {
    /** null quando a ação pode ser tentada agora; caso contrário, o motivo da indisponibilidade. */
    public fun unavailable(action: Action): ActionResult?
    public suspend fun execute(action: Action): ActionResult
}

/** Aplicativos que o Android deixa este processo enxergar. */
public interface AppCatalog {
    public suspend fun installed(): List<InstalledApp>

    /** Avisa quando um aplicativo é instalado, removido, atualizado, ativado ou desativado. */
    public fun observe(onChange: () -> Unit): AutoCloseable
}
