package com.elonext.poco.core.system

import com.elonext.poco.core.contracts.EngineProvider
import kotlinx.serialization.Serializable

@Serializable
public enum class PermissionKind {
    /** Concedida na instalação. */
    NORMAL,

    /** Exige consentimento em execução. */
    RUNTIME,

    /** Concedida em uma tela do sistema. */
    SPECIAL,
}

@Serializable
public enum class PermissionStatus { GRANTED, DENIED, NOT_DECLARED, NOT_APPLICABLE, UNKNOWN }

/** Uma linha da matriz central. [maxApi] limita permissões substituídas em versões novas. */
@Serializable
public enum class EnginePermission(
    public val manifestName: String,
    public val kind: PermissionKind,
    public val capability: String,
    public val minApi: Int = 1,
    public val maxApi: Int = Int.MAX_VALUE,
) {
    NETWORK_STATE("android.permission.ACCESS_NETWORK_STATE", PermissionKind.NORMAL, "connectivity.state"),
    CAMERA("android.permission.CAMERA", PermissionKind.RUNTIME, "camera.use"),
    MICROPHONE("android.permission.RECORD_AUDIO", PermissionKind.RUNTIME, "microphone.use"),
    NOTIFICATIONS("android.permission.POST_NOTIFICATIONS", PermissionKind.RUNTIME, "notifications.post", minApi = 33),
    BLUETOOTH_CONNECT("android.permission.BLUETOOTH_CONNECT", PermissionKind.RUNTIME, "bluetooth.connect", minApi = 31),
    BLUETOOTH_LEGACY("android.permission.BLUETOOTH", PermissionKind.NORMAL, "bluetooth.connect", maxApi = 30),
    CONTACTS("android.permission.READ_CONTACTS", PermissionKind.RUNTIME, "contacts.read"),
    LOCATION("android.permission.ACCESS_COARSE_LOCATION", PermissionKind.RUNTIME, "location.coarse"),
    SMS("android.permission.READ_SMS", PermissionKind.RUNTIME, "messages.read"),
    MEDIA_IMAGES("android.permission.READ_MEDIA_IMAGES", PermissionKind.RUNTIME, "media.read", minApi = 33),
    MEDIA_LEGACY("android.permission.READ_EXTERNAL_STORAGE", PermissionKind.RUNTIME, "media.read", maxApi = 32),
    FOREGROUND_SERVICE("android.permission.FOREGROUND_SERVICE", PermissionKind.NORMAL, "service.foreground", minApi = 28),
    OVERLAY("android.permission.SYSTEM_ALERT_WINDOW", PermissionKind.SPECIAL, "overlay.draw"),
    EXACT_ALARM("android.permission.SCHEDULE_EXACT_ALARM", PermissionKind.SPECIAL, "alarm.exact", minApi = 31),
    IGNORE_BATTERY("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", PermissionKind.SPECIAL, "battery.unrestricted"),
    ;

    public fun appliesTo(api: Int): Boolean = api in minApi..maxApi
}

public interface PermissionProvider : EngineProvider {
    /** Consulta o estado sem pedir nada. */
    public fun status(permission: EnginePermission): PermissionStatus
}

@Serializable
public data class PermissionMatrix(val apiLevel: Int?, val entries: Map<EnginePermission, PermissionStatus>) {
    /** Uma capacidade só está liberada quando a permissão aplicável a esta versão foi concedida. */
    public fun allows(capability: String): Boolean {
        val applicable = entries.filterKeys { it.capability == capability && apiLevel != null && it.appliesTo(apiLevel) }
        return applicable.isNotEmpty() && applicable.values.all { it == PermissionStatus.GRANTED }
    }

    public companion object {
        public fun build(apiLevel: Int?, provider: PermissionProvider): PermissionMatrix = PermissionMatrix(
            apiLevel,
            EnginePermission.entries.associateWith {
                when {
                    apiLevel == null -> PermissionStatus.UNKNOWN
                    it.appliesTo(apiLevel) -> provider.status(it)
                    else -> PermissionStatus.NOT_APPLICABLE
                }
            },
        )
    }
}

/** Histórico mínimo de um pedido; o armazenamento fica com o aplicativo. */
public data class RequestHistory(val timesDenied: Int = 0, val permanentlyDenied: Boolean = false, val featureTriggeredByUser: Boolean = false)

public enum class RequestAdvice { NOT_NEEDED, ASK_WITH_CONTEXT, OPEN_SETTINGS_IF_USER_WANTS, DO_NOT_ASK, UNAVAILABLE }

/** Regra para os pilares futuros: pedir em contexto, uma segunda vez no máximo, e nunca insistir. */
public object PermissionRequestPolicy {
    public const val MAX_REQUESTS: Int = 2

    public fun advise(permission: EnginePermission, status: PermissionStatus, history: RequestHistory): RequestAdvice = when {
        status == PermissionStatus.GRANTED || status == PermissionStatus.NOT_APPLICABLE -> RequestAdvice.NOT_NEEDED
        status == PermissionStatus.NOT_DECLARED || permission.kind == PermissionKind.NORMAL -> RequestAdvice.UNAVAILABLE
        !history.featureTriggeredByUser -> RequestAdvice.DO_NOT_ASK
        history.permanentlyDenied || history.timesDenied >= MAX_REQUESTS || permission.kind == PermissionKind.SPECIAL ->
            RequestAdvice.OPEN_SETTINGS_IF_USER_WANTS
        else -> RequestAdvice.ASK_WITH_CONTEXT
    }
}
