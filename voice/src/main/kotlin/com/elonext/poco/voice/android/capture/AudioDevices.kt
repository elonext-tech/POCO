package com.elonext.poco.voice.android.capture

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper

public enum class InputKind { BUILT_IN, BLUETOOTH_CLASSIC, BLUETOOTH_LE, WIRED, USB, OTHER }

/** O que o aparelho respondeu. Sem resposta é [UNKNOWN], nunca [YES]. */
public enum class Support { YES, NO, UNKNOWN }

/**
 * Microfone que o Android informa agora. [id] só vale enquanto o dispositivo está ligado e serve para
 * [com.elonext.poco.voice.contracts.CaptureRequest.deviceId]. Nome e endereço ficam de fora: o nome costuma trazer o da pessoa.
 */
public data class AudioInput(
    val id: Int,
    val kind: InputKind,
    /** Listas informadas pelo dispositivo. Vazia significa desconhecido. */
    val sampleRates: Set<Int>,
    val channelCounts: Set<Int>,
    val encodings: Set<Int>,
) {
    public fun supportsRate(hz: Int): Support = support(sampleRates, hz)
    public fun supportsChannels(count: Int): Support = support(channelCounts, count)
    public fun supportsEncoding(encoding: Int): Support = support(encodings, encoding)

    private fun support(known: Set<Int>, value: Int) = if (known.isEmpty()) Support.UNKNOWN else if (value in known) Support.YES else Support.NO
}

/** Formato mono que o Android aceita gravar, com o menor buffer que ele pede. */
public data class CaptureFormat(val sampleRate: Int, val floatSamples: Boolean, val minBufferBytes: Int)

public data class AudioCapabilities(
    val hasMicrophone: Boolean,
    val inputs: List<AudioInput>,
    /** Aceitos pelo sistema, que pode converter a taxa do microfone. */
    val formats: List<CaptureFormat>,
    /** O aparelho oferece o efeito; se liga de fato, só a captura aberta sabe. */
    val echoCanceller: Boolean,
    val noiseSuppressor: Boolean,
    val automaticGain: Boolean,
)

/** Descobre microfones e formatos perguntando ao Android, sem tabela por modelo e sem abrir o microfone. */
public class AudioDevices(context: Context) {
    private val packages = context.applicationContext.packageManager
    private val manager = context.applicationContext.getSystemService(AudioManager::class.java)

    public fun inputs(): List<AudioInput> = manager.getDevices(AudioManager.GET_DEVICES_INPUTS).mapNotNull(::describe)

    public fun capabilities(): AudioCapabilities = AudioCapabilities(
        hasMicrophone = packages.hasSystemFeature(PackageManager.FEATURE_MICROPHONE),
        inputs = inputs(),
        formats = formats(),
        echoCanceller = AcousticEchoCanceler.isAvailable(),
        noiseSuppressor = NoiseSuppressor.isAvailable(),
        automaticGain = AutomaticGainControl.isAvailable(),
    )

    /** Avisa agora e a cada dispositivo ligado ou retirado. Fechar para de avisar; não vem mais nada depois. */
    public fun watch(handler: Handler = Handler(Looper.getMainLooper()), onChange: (List<AudioInput>) -> Unit): AutoCloseable = Watch(handler, onChange)

    private inner class Watch(handler: Handler, private val onChange: (List<AudioInput>) -> Unit) : AudioDeviceCallback(), AutoCloseable {
        private var last: List<AudioInput>? = null
        @Volatile private var closed = false

        init { manager.registerAudioDeviceCallback(this, handler) }

        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>): Unit = check()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>): Unit = check()

        // Alto-falante também gera aviso; só a mudança de microfone interessa.
        private fun check() {
            if (closed) return
            val now = inputs()
            if (now == last) return
            last = now
            onChange(now)
        }

        override fun close() { closed = true; manager.unregisterAudioDeviceCallback(this) }
    }

    internal companion object {
        val RATES = intArrayOf(16_000, 48_000, 44_100)
        val ENCODINGS = intArrayOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)

        /** Na ordem de preferência: 16 kHz sem conversão nossa primeiro. */
        fun formats(): List<CaptureFormat> = RATES.flatMap { rate ->
            ENCODINGS.map { encoding -> CaptureFormat(rate, encoding == AudioFormat.ENCODING_PCM_FLOAT, minBuffer(rate, encoding)) }
        }.filter { it.minBufferBytes > 0 }

        /** Zero ou negativo quando o Android recusa a combinação. */
        private fun minBuffer(rate: Int, encoding: Int): Int =
            try { AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, encoding) } catch (_: RuntimeException) { 0 }

        fun kind(type: Int): InputKind? = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> InputKind.BUILT_IN
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> InputKind.BLUETOOTH_CLASSIC
            AudioDeviceInfo.TYPE_BLE_HEADSET -> InputKind.BLUETOOTH_LE
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> InputKind.WIRED
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> InputKind.USB
            // Entradas que não são microfone.
            AudioDeviceInfo.TYPE_REMOTE_SUBMIX -> null
            AudioDeviceInfo.TYPE_TELEPHONY, AudioDeviceInfo.TYPE_FM_TUNER, AudioDeviceInfo.TYPE_TV_TUNER -> null
            else -> InputKind.OTHER
        }

        fun describe(info: AudioDeviceInfo): AudioInput? = kind(info.type)?.let {
            AudioInput(info.id, it, known(info.sampleRates), known(info.channelCounts), known(info.encodings))
        }

        private fun known(values: IntArray?): Set<Int> = values?.toSet().orEmpty()
    }
}
