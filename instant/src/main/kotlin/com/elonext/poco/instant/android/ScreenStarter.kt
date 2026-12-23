package com.elonext.poco.instant.android

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference

/** Qual Activity nossa está retomada e quantas vezes alguma saiu do primeiro plano. */
internal class Foreground(private val application: Application) : Application.ActivityLifecycleCallbacks, AutoCloseable {
    @Volatile private var resumed: WeakReference<Activity>? = null
    @Volatile private var seen = false
    val pauses = MutableStateFlow(0)
    val activity: Activity? get() = resumed?.get()

    init { application.registerActivityLifecycleCallbacks(this) }

    /** Criado com a Activity já aberta, nenhum evento chegou ainda: vale o que o sistema diz do processo. */
    fun visible(): Boolean {
        if (activity != null) return true
        if (seen) return false
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    override fun onActivityResumed(activity: Activity) {
        seen = true
        resumed = WeakReference(activity)
    }

    override fun onActivityPaused(activity: Activity) {
        seen = true
        // Em várias janelas, a pausa de uma Activity não tira a outra do primeiro plano.
        if (this.activity.let { it == null || it === activity }) resumed = null
        pauses.update { it + 1 }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
    override fun close() = application.unregisterActivityLifecycleCallbacks(this)
}

/** Único ponto que chama startActivity. */
internal class ScreenStarter(private val application: Application, private val foreground: Foreground) {
    /** Desde o Android 10 o início em segundo plano é bloqueado sem erro: melhor recusar que fingir sucesso. */
    fun restricted(): ActionResult? =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || foreground.visible()) null else refuse(ActionReason.BACKGROUND_RESTRICTED)

    /** startActivity sem erro é só [ActionState.DISPATCHED]; a prova é a nossa tela sair do primeiro plano. */
    suspend fun start(intent: Intent): ActionResult {
        val activity = foreground.activity
        val pauses = foreground.pauses.value
        dispatch(intent).let { if (!it.done || activity == null) return it }
        val accepted = System.nanoTime()
        val paused = withTimeoutOrNull(CONFIRMATION_MS) { foreground.pauses.first { it != pauses } } != null
        // Perder só o foco não prova nada: a cortina de notificações também o tira.
        val left = paused && foreground.activity == null
        return ActionResult(if (left) ActionState.CONFIRMED else ActionState.DISPATCHED).provenAfter(System.nanoTime() - accepted)
    }

    /** Sem confirmação possível, por exemplo quando a tela que abre não prova que o pedido foi atendido. */
    fun dispatch(intent: Intent): ActionResult {
        restricted()?.let { return it }
        return try {
            application.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionResult(ActionState.DISPATCHED)
        } catch (_: ActivityNotFoundException) {
            refuse(ActionReason.NO_HANDLER)
        } catch (_: SecurityException) {
            ActionResult(ActionState.DENIED, ActionReason.PERMISSION_MISSING)
        }
    }

    private companion object { const val CONFIRMATION_MS = 1500L }
}
