package com.elonext.poco.instant.android

import android.app.Application
import android.content.ComponentName
import android.content.Context
import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionExecutor
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Executa as ações no aparelho, sempre fora da thread principal.
 *
 * Crie antes da primeira Activity (por exemplo, em `Application.onCreate`): é acompanhando as Activities que se
 * sabe se a abertura de uma tela é permitida e se ela aconteceu. [notificationListener] é o serviço do próprio
 * aplicativo ao qual o usuário já concedeu acesso; sem ele, a mídia é controlada só por teclas.
 */
public class AndroidActionExecutor(context: Context, notificationListener: ComponentName? = null) : ActionExecutor, AutoCloseable {
    private val application = context.applicationContext as Application
    private val foreground = Foreground(application)
    private val screens = ScreenStarter(application, foreground)
    private val apps = AppLauncher(application, screens)
    private val device = DeviceActions(application, screens)
    private val audio = AudioControl(application)
    private val media = MediaControl(application, notificationListener)
    private val links = LinkOpener(application, screens)

    override fun unavailable(action: Action): ActionResult? = when (action) {
        is Action.OpenApp -> if (!action.app.enabled) refuse(ActionReason.APP_DISABLED) else screens.restricted()
        is Action.OpenPanel, is Action.Timer, is Action.Alarm, is Action.Dial, is Action.OpenLink -> screens.restricted()
        is Action.Flashlight -> device.flashlightUnavailable()
        is Action.Volume -> audio.unavailable()
        is Action.Media -> null
    }

    override suspend fun execute(action: Action): ActionResult = withContext(Dispatchers.IO) {
        try {
            unavailable(action) ?: when (action) {
                is Action.OpenApp -> apps.open(action.app)
                is Action.OpenPanel -> device.open(action.panel)
                is Action.Flashlight -> device.flashlight(action.on)
                is Action.Volume -> AudioControl(application).change(action.stream, action.change)
                is Action.Media -> media.send(action.command)
                is Action.Timer -> device.timer(action.seconds)
                is Action.Alarm -> device.alarm(action.hour, action.minute)
                is Action.Dial -> device.dial(action.number)
                is Action.OpenLink -> links.open(action.link)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            ActionResult(ActionState.DENIED, ActionReason.PERMISSION_MISSING, detail = e.javaClass.simpleName)
        } catch (e: RuntimeException) {
            // Serviços do sistema de fabricantes lançam exceções não documentadas; nenhuma pode derrubar o aplicativo.
            ActionResult(ActionState.FAILED, ActionReason.SYSTEM_ERROR, detail = e.javaClass.simpleName)
        }
    }

    /** Deixa de acompanhar as Activities. */
    override fun close(): Unit = foreground.close()
}

internal fun refuse(reason: ActionReason, detail: String = "", observed: Int? = null) =
    ActionResult(ActionState.UNAVAILABLE, reason, observed, detail)
