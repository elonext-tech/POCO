package com.elonext.poco.voice.android.capture

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import com.elonext.poco.voice.contracts.EffectState

/** O mínimo do AudioRecord que a captura usa. Existe para testar corrida, erro e liberação sem aparelho. */
internal interface Recorder {
    val format: CaptureFormat

    /** Verdadeiro só quando o Android confirma que está gravando. */
    fun start(): Boolean

    /** Espera encher [into]. Devolve quantas amostras vieram, ou um código negativo do AudioRecord. */
    fun read(into: FloatArray): Int

    /** O Android está entregando silêncio no lugar do som. Null quando a versão não informa. */
    fun silenced(): Boolean?

    /** Microfone em uso; null enquanto o Android não informa. */
    fun routedDevice(): Int?

    /** Faz uma leitura em andamento voltar. */
    fun stop()
    fun release()
}

internal enum class Effect { ECHO, NOISE, GAIN }

internal interface EffectControl {
    /** Lido do Android agora. */
    fun state(): EffectState
    fun set(on: Boolean): EffectState
    fun release()
}

internal interface RecorderFactory {
    fun formats(): List<CaptureFormat>
    fun echoCancellerAvailable(): Boolean
    fun hasDevice(id: Int): Boolean

    /** Null quando o Android não conseguiu iniciar este formato. */
    fun create(format: CaptureFormat, forConversation: Boolean, deviceId: Int?): Recorder?

    /** Null quando o aparelho não oferece o efeito. */
    fun effect(kind: Effect, recorder: Recorder): EffectControl?
}

internal class AndroidRecorderFactory(context: Context) : RecorderFactory {
    private val manager = context.applicationContext.getSystemService(AudioManager::class.java)

    override fun formats(): List<CaptureFormat> = AudioDevices.formats()
    override fun echoCancellerAvailable(): Boolean = AcousticEchoCanceler.isAvailable()
    override fun hasDevice(id: Int): Boolean = device(id) != null
    private fun device(id: Int) = manager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.id == id }

    // A permissão é conferida por quem chama, no momento do uso; se cair no meio, vem SecurityException.
    @SuppressLint("MissingPermission")
    override fun create(format: CaptureFormat, forConversation: Boolean, deviceId: Int?): Recorder? {
        val sampleBytes = if (format.floatSamples) 4 else 2
        val record = try {
            AudioRecord.Builder()
                .setAudioSource(if (forConversation) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(format.sampleRate).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(if (format.floatSamples) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT).build(),
                )
                // Meio segundo: uma pausa curta da thread de leitura não perde áudio.
                .setBufferSizeInBytes(maxOf(format.minBufferBytes * 2, format.sampleRate * sampleBytes / 2)).build()
        } catch (_: UnsupportedOperationException) { return null } catch (_: IllegalArgumentException) { return null }
        var ready = false
        try {
            ready = record.state == AudioRecord.STATE_INITIALIZED && (deviceId == null || device(deviceId)?.let(record::setPreferredDevice) == true)
        } finally { if (!ready) record.release() }
        return if (ready) AndroidRecorder(record, format) else null
    }

    override fun effect(kind: Effect, recorder: Recorder): EffectControl? {
        val session = (recorder as AndroidRecorder).session
        val effect: AudioEffect? = when (kind) {
            Effect.ECHO -> if (!AcousticEchoCanceler.isAvailable()) return null else AcousticEchoCanceler.create(session)
            Effect.NOISE -> if (!NoiseSuppressor.isAvailable()) return null else NoiseSuppressor.create(session)
            Effect.GAIN -> if (!AutomaticGainControl.isAvailable()) return null else AutomaticGainControl.create(session)
        }
        return AndroidEffect(effect)
    }
}

private class AndroidRecorder(private val record: AudioRecord, override val format: CaptureFormat) : Recorder {
    private var shorts = ShortArray(0)
    val session: Int get() = record.audioSessionId

    override fun start(): Boolean { record.startRecording(); return record.recordingState == AudioRecord.RECORDSTATE_RECORDING }

    override fun read(into: FloatArray): Int {
        if (format.floatSamples) return record.read(into, 0, into.size, AudioRecord.READ_BLOCKING)
        if (shorts.size != into.size) shorts = ShortArray(into.size)
        val count = record.read(shorts, 0, shorts.size, AudioRecord.READ_BLOCKING)
        for (i in 0 until count) into[i] = shorts[i] / 32_768f
        return count
    }

    // Falha só da consulta não derruba uma gravação que está funcionando: fica desconhecido.
    override fun silenced(): Boolean? = if (Build.VERSION.SDK_INT < 29) null else try { record.activeRecordingConfiguration?.isClientSilenced } catch (_: RuntimeException) { null }
    override fun routedDevice(): Int? = try { record.routedDevice?.id } catch (_: RuntimeException) { null }
    override fun stop() { try { record.stop() } catch (_: IllegalStateException) { /* Já parado ou liberado. */ } }
    override fun release(): Unit = record.release()
}

/** [effect] null: o aparelho oferece, mas não conseguiu criar. */
private class AndroidEffect(private val effect: AudioEffect?) : EffectControl {
    override fun state(): EffectState = when {
        effect == null -> EffectState.FAILED
        else -> try { if (effect.enabled) EffectState.ON else EffectState.OFF } catch (_: IllegalStateException) { EffectState.FAILED }
    }

    override fun set(on: Boolean): EffectState {
        try { effect?.setEnabled(on) } catch (_: IllegalStateException) { return EffectState.FAILED }
        val real = state()
        return if (on && real != EffectState.ON) EffectState.FAILED else real
    }

    override fun release() { effect?.release() }
}
