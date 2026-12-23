package com.elonext.poco.instant.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.SystemPanel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Lanterna, telas do sistema, relógio e discador. */
internal class DeviceActions(private val context: Context, private val screens: ScreenStarter) {
    fun flashlightUnavailable(): ActionResult? =
        if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)) null else refuse(ActionReason.NO_HARDWARE)

    /** Usa só o modo lanterna: não abre a câmera nem precisa da permissão dela. */
    suspend fun flashlight(on: Boolean): ActionResult {
        val cameras = context.getSystemService(CameraManager::class.java) ?: return refuse(ActionReason.NO_HARDWARE)
        val reached = CompletableDeferred<Unit>()
        var callback: CameraManager.TorchCallback? = null
        return try {
            val id = flashCamera(cameras) ?: return refuse(ActionReason.NO_HARDWARE)
            callback = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == id && enabled == on) reached.complete(Unit)
                }
            }
            cameras.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
            cameras.setTorchMode(id, on)
            val accepted = System.nanoTime()
            val lit = withTimeoutOrNull(TORCH_MS) { reached.await() } != null
            (if (lit) ActionResult(ActionState.CONFIRMED) else ActionResult(ActionState.DISPATCHED, detail = "torch state not reported")).provenAfter(System.nanoTime() - accepted)
        } catch (e: CameraAccessException) {
            when (e.reason) {
                CameraAccessException.CAMERA_IN_USE, CameraAccessException.MAX_CAMERAS_IN_USE -> refuse(ActionReason.HARDWARE_BUSY)
                CameraAccessException.CAMERA_DISABLED -> ActionResult(ActionState.DENIED, ActionReason.POLICY_PROTECTED)
                else -> ActionResult(ActionState.FAILED, ActionReason.SYSTEM_ERROR, detail = "camera reason ${e.reason}")
            }
        } finally {
            callback?.let(cameras::unregisterTorchCallback)
        }
    }

    private fun flashCamera(cameras: CameraManager): String? {
        val withFlash = cameras.cameraIdList.map { it to cameras.getCameraCharacteristics(it) }
            .filter { (_, traits) -> traits.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        return (withFlash.firstOrNull { (_, traits) -> traits.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
            ?: withFlash.firstOrNull())?.first
    }

    suspend fun open(panel: SystemPanel): ActionResult {
        val result = screens.start(
            Intent(
                when (panel) {
                    SystemPanel.SETTINGS -> Settings.ACTION_SETTINGS
                    SystemPanel.CAMERA -> MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
                    SystemPanel.WIFI -> Settings.ACTION_WIFI_SETTINGS
                    SystemPanel.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
                    SystemPanel.ALARMS -> AlarmClock.ACTION_SHOW_ALARMS
                    SystemPanel.SOUND -> Settings.ACTION_SOUND_SETTINGS
                    SystemPanel.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS
                    SystemPanel.BATTERY -> Intent.ACTION_POWER_USAGE_SUMMARY
                },
            ),
        )
        // A tela de uso da bateria é opcional no Android; a de economia existe em quase todos.
        return when {
            panel == SystemPanel.BATTERY && result.reason == ActionReason.NO_HANDLER -> screens.start(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            // Aplicativo comum não liga nem desliga estes dois: abrir a tela não conclui o pedido.
            result.done && (panel == SystemPanel.WIFI || panel == SystemPanel.BLUETOOTH) ->
                ActionResult(ActionState.NEEDS_USER, ActionReason.OPENED_SYSTEM_SCREEN).provenAfter(result.confirmationNs)
            else -> result
        }
    }

    /** O relógio não informa se criou o temporizador: o máximo que se sabe é que recebeu o pedido. */
    fun timer(seconds: Long): ActionResult {
        if (seconds !in 1..MAX_TIMER_SECONDS) return ActionResult(ActionState.FAILED, ActionReason.SYSTEM_ERROR, detail = "timer out of range")
        return screens.dispatch(
            Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds.toInt()).putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        )
    }

    fun alarm(hour: Int, minute: Int): ActionResult {
        if (hour !in 0..23 || minute !in 0..59) return ActionResult(ActionState.FAILED, ActionReason.SYSTEM_ERROR, detail = "alarm out of range")
        return screens.dispatch(
            Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        )
    }

    suspend fun dial(number: String?): ActionResult {
        // Só dígitos: alguns discadores executam códigos com * e # assim que são preenchidos.
        if (number != null && !NUMBER.matches(number)) return ActionResult(ActionState.DENIED, ActionReason.POLICY_PROTECTED)
        return screens.start(Intent(Intent.ACTION_DIAL).apply { if (number != null) data = Uri.fromParts("tel", number, null) })
    }

    private companion object {
        const val TORCH_MS = 1000L
        const val MAX_TIMER_SECONDS = 86_400L
        val NUMBER = Regex("\\+?[0-9]{1,20}")
    }
}
