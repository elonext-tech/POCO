package com.elonext.poco.voice.android.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import com.elonext.poco.voice.audio.Resampler
import com.elonext.poco.voice.contracts.AudioFrame
import com.elonext.poco.voice.contracts.CaptureEffects
import com.elonext.poco.voice.contracts.CaptureProblem
import com.elonext.poco.voice.contracts.CaptureRequest
import com.elonext.poco.voice.contracts.CaptureSession
import com.elonext.poco.voice.contracts.CaptureStart
import com.elonext.poco.voice.contracts.Captured
import com.elonext.poco.voice.contracts.EffectState
import com.elonext.poco.voice.contracts.Microphone
import com.elonext.poco.voice.contracts.VoiceAudio
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Microfone do Android em 16 kHz mono. A permissão é conferida a cada abertura e nunca pedida aqui. Abrir e fechar falam com o
 * serviço de áudio: chame fora da thread de interface.
 */
public class AndroidMicrophone internal constructor(
    private val recorders: RecorderFactory,
    private val timing: CaptureTiming = CaptureTiming(),
    private val permitted: () -> Boolean,
) : Microphone {
    public constructor(context: Context) : this(
        AndroidRecorderFactory(context),
        permitted = { context.applicationContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED },
    )

    override fun open(request: CaptureRequest): CaptureStart {
        if (!permitted()) return refused(CaptureProblem.NO_PERMISSION)
        if (!OPEN.compareAndSet(false, true)) return refused(CaptureProblem.ALREADY_CAPTURING)
        val lease = Lease { OPEN.set(false) }
        try {
            return start(request, lease)
        } catch (_: SecurityException) {
            lease.end()
            return refused(CaptureProblem.NO_PERMISSION, "Permissão negada durante a abertura")
        } catch (e: RuntimeException) {
            lease.end()
            return refused(CaptureProblem.SYSTEM_ERROR, e.javaClass.simpleName)
        } catch (e: Error) {
            // Falta de memória ou de thread também não pode prender o microfone.
            lease.end()
            throw e
        }
    }

    private fun start(request: CaptureRequest, lease: Lease): CaptureStart {
        fun refuse(problem: CaptureProblem, detail: String): CaptureStart { lease.end(); return refused(problem, detail) }

        val formats = recorders.formats()
        if (formats.isEmpty()) return refuse(CaptureProblem.UNSUPPORTED, "Nenhum formato mono aceito")
        if (request.deviceId?.let(recorders::hasDevice) == false) return refuse(CaptureProblem.DISCONNECTED, "O microfone escolhido não está ligado")
        // Sem cancelador, a fonte de conversa só traria tratamento sem o benefício.
        val conversation = request.echoCanceller && recorders.echoCancellerAvailable()
        val recorder = formats.firstNotNullOfOrNull { recorders.create(it, conversation, request.deviceId) }
            ?: return if (request.deviceId?.let(recorders::hasDevice) == false) refuse(CaptureProblem.DISCONNECTED, "O microfone escolhido saiu durante a abertura")
            else refuse(CaptureProblem.BUSY, "O Android aceita o formato, mas não entregou o microfone")
        lease.recorder = recorder
        for (kind in Effect.entries) recorders.effect(kind, recorder)?.let { lease.effects[kind] = it }
        lease.effects[Effect.ECHO]?.set(request.echoCanceller)
        lease.effects[Effect.NOISE]?.set(request.noiseSuppressor)
        val started = try { recorder.start() } catch (_: IllegalStateException) { false }
        if (!started) return refuse(CaptureProblem.BUSY, "A gravação não começou")
        return CaptureStart.Open(Session(recorder, lease, request.deviceId, timing).apply { begin() })
    }

    private fun refused(problem: CaptureProblem, detail: String = "") = CaptureStart.Refused(problem, detail)

    private companion object { val OPEN = AtomicBoolean(false) }
}

internal data class CaptureTiming(
    /** Quadros guardados para um consumidor atrasado: cerca de 2 s. */
    val queueFrames: Int = 64,
    /** Sem nenhum quadro por este tempo, a captura travou e é encerrada. */
    val stallMs: Long = 3_000,
    /** Espera pela thread de leitura ao fechar, antes de liberar assim mesmo. */
    val joinMs: Long = 500,
    /** Em Android 8.1 e 9, zeros exatos por este tempo significam microfone silenciado. */
    val zerosMs: Long = 2_000,
)

/** Tudo que uma captura aberta segura. [end] devolve uma única vez, na ordem certa, e nenhum erro impede o próximo passo. */
private class Lease(private val free: () -> Unit) {
    @Volatile var recorder: Recorder? = null
    val effects = HashMap<Effect, EffectControl>()
    private var ended = false

    @Synchronized fun state(kind: Effect): EffectState = effects[kind]?.let { if (ended) EffectState.OFF else it.state() } ?: EffectState.UNSUPPORTED

    @Synchronized fun set(kind: Effect, on: Boolean): EffectState = effects[kind]?.let { if (ended) EffectState.OFF else it.set(on) } ?: EffectState.UNSUPPORTED

    @Synchronized fun end() {
        if (ended) return
        ended = true
        try {
            for (effect in effects.values) runCatching { effect.release() }
            recorder?.let { r -> runCatching { r.stop() }; runCatching { r.release() } }
        } finally { free() }
    }
}

private class Session(private val recorder: Recorder, private val lease: Lease, private val deviceId: Int?, private val timing: CaptureTiming) : CaptureSession {
    private class Chunk(val samples: FloatArray, val position: Long)

    private val queue = Channel<Chunk>(timing.queueFrames)
    private val problem = AtomicReference<CaptureProblem?>()
    private val reader = Thread(::readAll, "elonext-voice-capture").apply { isDaemon = true }

    /** Fim do último quadro entregue: a diferença até o próximo é o que se perdeu. */
    private var delivered = 0L

    fun begin(): Unit = reader.start()

    override val effects: CaptureEffects get() = CaptureEffects(lease.state(Effect.ECHO), lease.state(Effect.NOISE), lease.state(Effect.GAIN))
    override fun noiseSuppressor(on: Boolean): EffectState = lease.set(Effect.NOISE, on)

    override suspend fun next(): Captured {
        val chunk = queue.tryReceive().getOrNull() ?: withTimeoutOrNull(timing.stallMs) { queue.receiveCatching() }.let { received ->
            if (received == null) shutdown(CaptureProblem.READ_ERROR)
            received?.getOrNull()
        } ?: return Captured.Ended(problem.get() ?: CaptureProblem.SYSTEM_ERROR)
        val lost = (chunk.position - delivered).toInt()
        delivered = chunk.position + chunk.samples.size
        return Captured.Frame(AudioFrame(chunk.samples, chunk.position, lost))
    }

    override fun close(): Unit = shutdown(CaptureProblem.CLOSED)

    private fun shutdown(reason: CaptureProblem) {
        problem.compareAndSet(null, reason)
        queue.cancel()
        // Parar faz a leitura bloqueada voltar; a própria thread de leitura libera tudo ao sair.
        runCatching { recorder.stop() }
        if (Thread.currentThread() !== reader) {
            var interrupted = false
            try { reader.join(timing.joinMs) } catch (_: InterruptedException) { interrupted = true }
            if (interrupted) Thread.currentThread().interrupt()
        }
        // Se a leitura travou dentro do Android, o microfone é liberado mesmo assim.
        lease.end()
    }

    private fun readAll() {
        try {
            // Fora do Android a prioridade não existe; a captura funciona sem ela.
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
            problem.compareAndSet(null, pump())
        } catch (_: SecurityException) {
            problem.compareAndSet(null, CaptureProblem.NO_PERMISSION)
        } catch (_: Throwable) {
            problem.compareAndSet(null, CaptureProblem.READ_ERROR)
        } finally {
            try { lease.end() } finally { queue.close() }
        }
    }

    /** Lê até haver um motivo para parar. */
    private fun pump(): CaptureProblem {
        val rate = recorder.format.sampleRate
        val resampler = if (rate == VoiceAudio.SAMPLE_RATE) null else Resampler(rate)
        val buffer = FloatArray(rate * VoiceAudio.FRAME_MS / 1_000)
        var frame = FloatArray(VoiceAudio.FRAME_SAMPLES)
        var filled = 0
        var position = 0L
        var empty = 0
        var zeros = 0L
        var reads = 0
        var routed = false
        while (true) {
            problem.get()?.let { return it }
            val count = recorder.read(buffer)
            problem.get()?.let { return it }
            if (count < 0) return if (count == DEAD_OBJECT) CaptureProblem.DISCONNECTED else CaptureProblem.READ_ERROR
            if (count == 0) {
                if (++empty >= MAX_EMPTY_READS) return CaptureProblem.READ_ERROR
                Thread.sleep(EMPTY_WAIT_MS)
                continue
            }
            empty = 0
            if (reads++ % CHECK_EVERY == 0) {
                val silenced = recorder.silenced()
                if (silenced == true) return CaptureProblem.SILENCED
                if (silenced != null) zeros = Long.MIN_VALUE
                if (deviceId != null) recorder.routedDevice().let { now ->
                    if (now == deviceId) routed = true else if (routed && now != null) return CaptureProblem.DISCONNECTED
                }
            }
            if (zeros >= 0) {
                zeros = if ((0 until count).all { buffer[it] == 0f }) zeros + count else 0
                if (zeros * 1_000 / rate >= timing.zerosMs) return CaptureProblem.SILENCED
            }
            val samples = resampler?.process(buffer, count) ?: buffer
            val available = if (resampler == null) count else samples.size
            var used = 0
            while (used < available) {
                val part = minOf(available - used, frame.size - filled)
                samples.copyInto(frame, filled, used, used + part)
                used += part
                filled += part
                if (filled < frame.size) continue
                // Fila cheia: o quadro se perde, mas a posição avança e o próximo entregue conta a perda.
                queue.trySend(Chunk(frame, position))
                position += frame.size
                frame = FloatArray(VoiceAudio.FRAME_SAMPLES)
                filled = 0
            }
        }
    }

    private companion object {
        /** `AudioRecord.ERROR_DEAD_OBJECT`: o serviço de áudio ou a rota caiu. */
        const val DEAD_OBJECT = -6
        const val MAX_EMPTY_READS = 100
        const val EMPTY_WAIT_MS = 10L
        const val CHECK_EVERY = 8
    }
}
