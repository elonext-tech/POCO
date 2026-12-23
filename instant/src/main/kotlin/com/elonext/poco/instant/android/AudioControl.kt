package com.elonext.poco.instant.android

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.AudioStream
import com.elonext.poco.instant.contracts.VolumeChange
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.math.sign

/** Volume por fluxo. O resultado vem sempre do valor lido depois da mudança, nunca do valor pedido. */
internal class AudioControl(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    fun unavailable(): ActionResult? = if (audio.isVolumeFixed) refuse(ActionReason.VOLUME_FIXED) else null

    suspend fun change(target: AudioStream, change: VolumeChange): ActionResult {
        val stream = when (target) {
            AudioStream.MEDIA -> AudioManager.STREAM_MUSIC
            AudioStream.CALL -> AudioManager.STREAM_VOICE_CALL
            AudioStream.NOTIFICATION -> AudioManager.STREAM_NOTIFICATION
            AudioStream.ALARM -> AudioManager.STREAM_ALARM
        }
        val min = minimum(stream)
        val max = audio.getStreamMaxVolume(stream)
        if (max <= min) return refuse(ActionReason.VOLUME_FIXED)
        if (stream == AudioManager.STREAM_NOTIFICATION && protectedNow()) return protectedResult()
        val result = try {
            when (change) {
                VolumeChange.Mute -> mute(stream, min, max)
                VolumeChange.Unmute -> unmute(stream, min, max)
                is VolumeChange.Percent -> set(stream, min + ((max - min) * change.value / 100f).roundToInt(), min, max, percent = true)
                is VolumeChange.Step -> step(stream, change.levels, min, max)
                is VolumeChange.Points -> step(stream, levels(change.value, min, max), min, max)
            }
        } catch (_: SecurityException) {
            // O Android só recusa por exceção quando a mudança mexeria no Não perturbe.
            protectedResult()
        }
        return result.provenAfter(waitedNs)
    }

    /** Um pedido pequeno num fluxo de poucos níveis ainda muda pelo menos um. */
    private fun levels(points: Int, min: Int, max: Int): Int {
        val levels = ((max - min) * points / 100f).roundToInt()
        return if (levels == 0) points.sign else levels
    }

    private suspend fun step(stream: Int, levels: Int, min: Int, max: Int): ActionResult {
        if (levels > 0 && audio.isStreamMute(stream)) audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
        val now = audio.getStreamVolume(stream)
        if (levels == 0) return ActionResult(ActionState.CONFIRMED, observed = percent(now, min, max))
        val wanted = (now.toLong() + levels).coerceIn(min.toLong(), max.toLong()).toInt()
        val atLimit = if (levels > 0) wanted <= now else wanted >= now
        return if (atLimit) refuse(ActionReason.AT_LIMIT, observed = percent(now, min, max)) else set(stream, wanted, min, max, percent = false)
    }

    private suspend fun set(stream: Int, wanted: Int, min: Int, max: Int, percent: Boolean): ActionResult {
        val before = audio.getStreamVolume(stream)
        audio.setStreamVolume(stream, wanted, 0)
        val reached = settles { audio.getStreamVolume(stream) == wanted }
        val now = audio.getStreamVolume(stream)
        val observed = percent(now, min, max)
        // O limite de audição segura pode aceitar só parte do pedido.
        val partial = if (wanted > before) now > before else now < before
        return when {
            reached && (percent || now != before) -> ActionResult(ActionState.CONFIRMED, observed = observed)
            partial -> ActionResult(ActionState.CONFIRMED, ActionReason.AT_LIMIT, observed, "partial change")
            protectedNow() -> protectedResult(observed)
            else -> ActionResult(ActionState.FAILED, ActionReason.SYSTEM_ERROR, observed, "volume unchanged")
        }
    }

    private suspend fun mute(stream: Int, min: Int, max: Int): ActionResult {
        audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
        val silent = settles { audio.isStreamMute(stream) || audio.getStreamVolume(stream) == 0 }
        val observed = percent(audio.getStreamVolume(stream), min, max)
        // Ligação e alarme podem não aceitar silêncio, para a pessoa não perder o som sem perceber.
        return if (silent) ActionResult(ActionState.CONFIRMED, observed = 0) else ActionResult(ActionState.DENIED, ActionReason.POLICY_PROTECTED, observed)
    }

    private suspend fun unmute(stream: Int, min: Int, max: Int): ActionResult {
        audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
        if (!settles { !audio.isStreamMute(stream) }) return if (protectedNow()) protectedResult(0) else ActionResult(ActionState.FAILED, ActionReason.SYSTEM_ERROR, 0, "still muted")
        // Reativar um fluxo que estava no zero não devolve som; sobe um nível, como faz a tecla de volume.
        if (audio.getStreamVolume(stream) == 0) return set(stream, maxOf(min, 1), min, max, percent = false)
        return ActionResult(ActionState.CONFIRMED, observed = percent(audio.getStreamVolume(stream), min, max))
    }

    private fun protectedNow() = !notifications.isNotificationPolicyAccessGranted &&
        (notifications.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL || audio.ringerMode == AudioManager.RINGER_MODE_SILENT)

    private fun protectedResult(observed: Int? = null) =
        ActionResult(ActionState.DENIED, ActionReason.POLICY_PROTECTED, observed, "do not disturb")

    private fun minimum(stream: Int): Int = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> audio.getStreamMinVolume(stream)
        // Antes da API 28 o mínimo não é público; no AOSP, só ligação e alarme não chegam a zero.
        stream == AudioManager.STREAM_VOICE_CALL || stream == AudioManager.STREAM_ALARM -> 1
        else -> 0
    }

    private fun percent(value: Int, min: Int, max: Int) = ((value - min) * 100f / (max - min)).roundToInt().coerceIn(0, 100)

    private var waitedNs = 0L

    private suspend fun settles(condition: () -> Boolean): Boolean {
        val accepted = System.nanoTime()
        return eventually(SETTLE_MS, condition).also { waitedNs += System.nanoTime() - accepted }
    }

    private companion object { const val SETTLE_MS = 300L }
}

/** Alguns serviços do sistema aplicam a mudança depois de responder. */
internal suspend fun eventually(timeoutMs: Long, condition: () -> Boolean): Boolean =
    condition() || withTimeoutOrNull(timeoutMs) { while (!condition()) delay(POLL_MS); true } == true

private const val POLL_MS = 25L
