package com.elonext.poco.instant.android

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.view.KeyEvent
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.MediaCommand

/** Fala com a sessão de mídia quando há acesso; senão envia a mesma tecla que um fone de ouvido enviaria. */
internal class MediaControl(context: Context, private val listener: ComponentName?) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val sessions = context.getSystemService(MediaSessionManager::class.java)

    suspend fun send(command: MediaCommand): ActionResult {
        val controllers = controllers()
        if (controllers.isNullOrEmpty()) return sendKey(command)
        val playing = controllers.firstOrNull(::isPlaying)
        // A lista vem por prioridade: a primeira é a última sessão usada.
        val controller = playing ?: controllers.first()
        if (command == MediaCommand.PAUSE && playing == null) return refuse(ActionReason.NO_MEDIA_SESSION)
        val controls = controller.transportControls
        when (command) {
            MediaCommand.PLAY -> controls.play()
            MediaCommand.PAUSE -> controls.pause()
            MediaCommand.NEXT -> controls.skipToNext()
            MediaCommand.PREVIOUS -> controls.skipToPrevious()
        }
        return when (command) {
            MediaCommand.PLAY -> proven { isPlaying(controller) }.orSilent()
            MediaCommand.PAUSE -> proven { !isPlaying(controller) }
            else -> result(confirmed = false)
        }
    }

    private suspend fun sendKey(command: MediaCommand): ActionResult {
        val before = audio.isMusicActive
        if (!before && command != MediaCommand.PLAY) return refuse(ActionReason.NO_MEDIA_SESSION)
        val code = when (command) {
            MediaCommand.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaCommand.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaCommand.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaCommand.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return when (command) {
            // Se já havia som, ele não prova que foi este pedido que o iniciou.
            MediaCommand.PLAY -> if (before) result(confirmed = false) else proven { audio.isMusicActive }.orSilent()
            MediaCommand.PAUSE -> proven { !audio.isMusicActive }
            else -> result(confirmed = false)
        }
    }

    /** null sem o acesso que só o usuário concede, nas configurações. */
    private fun controllers(): List<MediaController>? {
        if (listener == null) return null
        return try { sessions.getActiveSessions(listener) } catch (_: SecurityException) { null }
    }

    private fun isPlaying(controller: MediaController) = controller.playbackState?.state == PlaybackState.STATE_PLAYING

    private suspend fun proven(effect: () -> Boolean): ActionResult {
        val accepted = System.nanoTime()
        return result(eventually(EFFECT_MS, effect)).provenAfter(System.nanoTime() - accepted)
    }

    /** Pediu para tocar e nada soou: sem reprodutor ou sem música na fila. */
    private fun ActionResult.orSilent() = if (state == ActionState.CONFIRMED) this else refuse(ActionReason.NO_MEDIA_SESSION, "nothing started").provenAfter(confirmationNs)

    private fun result(confirmed: Boolean) = ActionResult(if (confirmed) ActionState.CONFIRMED else ActionState.DISPATCHED)

    private companion object { const val EFFECT_MS = 1500L }
}
