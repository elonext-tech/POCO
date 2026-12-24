package com.elonext.poco.voice.onnx

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val RATE = 16_000
private const val SHIFT = 160
private const val WINDOW = 400
private const val FFT = 512

/** Potência de |FFT|² de 512 pontos reais, reaproveitando os vetores. */
internal class PowerSpectrum {
    private val re = DoubleArray(FFT)
    private val im = DoubleArray(FFT)
    private val cosines = DoubleArray(FFT / 2) { cos(2 * PI * it / FFT) }
    private val sines = DoubleArray(FFT / 2) { -sin(2 * PI * it / FFT) }
    private val swap = IntArray(FFT) { Integer.reverse(it) ushr (32 - 9) }

    /** [out] recebe 257 valores. */
    fun compute(frame: FloatArray, out: DoubleArray) {
        for (i in 0 until FFT) { re[swap[i]] = frame[i].toDouble(); im[i] = 0.0 }
        var size = 2
        while (size <= FFT) {
            val half = size / 2
            val step = FFT / size
            var start = 0
            while (start < FFT) {
                for (k in 0 until half) {
                    val a = start + k
                    val b = a + half
                    val wr = cosines[k * step]
                    val wi = sines[k * step]
                    val tr = wr * re[b] - wi * im[b]
                    val ti = wr * im[b] + wi * re[b]
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                start += size
            }
            size *= 2
        }
        for (i in 0..FFT / 2) out[i] = re[i] * re[i] + im[i] * im[i]
    }
}

/** Filtros mel triangulares. */
internal class MelBank private constructor(private val first: IntArray, private val weights: Array<DoubleArray>) {
    fun energy(bin: Int, power: DoubleArray): Double {
        val w = weights[bin]
        val at = first[bin]
        var sum = 0.0
        for (i in w.indices) sum += w[i] * power[at + i]
        return sum
    }

    companion object {
        /** Kaldi: triângulos na escala mel do HTK. */
        fun kaldi(bins: Int, low: Double, high: Double): MelBank {
            fun mel(f: Double) = 1127.0 * ln(1.0 + f / 700.0)
            val from = mel(low)
            val step = (mel(high) - from) / (bins + 1)
            return build(bins, FFT / 2) { bin, i ->
                val left = from + bin * step
                triangle(mel(i * RATE.toDouble() / FFT), left, left + step, left + 2 * step)
            }
        }

        /** NeMo e librosa: triângulos em hertz, escala e área de Slaney. */
        fun slaney(bins: Int, low: Double, high: Double): MelBank {
            val logStep = ln(6.4) / 27
            fun mel(f: Double) = if (f < 1000) f * 3 / 200 else 15 + ln(f / 1000) / logStep
            fun hertz(m: Double) = if (m < 15) m * 200 / 3 else 1000 * exp((m - 15) * logStep)
            val from = mel(low)
            val step = (mel(high) - from) / (bins + 1)
            return build(bins, FFT / 2 + 1) { bin, i ->
                val left = hertz(from + bin * step)
                val right = hertz(from + (bin + 2) * step)
                triangle(i * RATE.toDouble() / FFT, left, hertz(from + (bin + 1) * step), right) * 2 / (right - left)
            }
        }

        private fun triangle(x: Double, left: Double, center: Double, right: Double) =
            if (x <= left || x >= right) 0.0 else if (x <= center) (x - left) / (center - left) else (right - x) / (right - center)

        private fun build(bins: Int, points: Int, weight: (Int, Int) -> Double): MelBank {
            val first = IntArray(bins)
            val weights = Array(bins) { bin ->
                val all = DoubleArray(points) { weight(bin, it) }
                val a = all.indexOfFirst { it > 0 }
                if (a < 0) DoubleArray(0) else { first[bin] = a; all.copyOfRange(a, all.indexOfLast { it > 0 } + 1) }
            }
            return MelBank(first, weights)
        }
    }
}

/**
 * Fbank do Kaldi em tempo real, como o Zipformer e o CAM++ foram treinados: 25 ms a cada 10 ms, janela povey, sem ruído artificial e com as
 * bordas espelhadas. Só guarda o áudio que ainda falta usar.
 */
internal class KaldiFbank(private val bins: Int = 80) {
    private val bank = MelBank.kaldi(bins, 20.0, RATE / 2 - 400.0)
    private val spectrum = PowerSpectrum()
    private val power = DoubleArray(FFT / 2 + 1)
    private val frame = FloatArray(FFT)
    private val window = DoubleArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1))).pow(0.85) }

    private var audio = FloatArray(RATE)
    private var held = 0

    /** Posição na fala de audio[0]. */
    private var origin = 0L
    private val total get() = origin + held

    private var features = FloatArray(bins * 200)

    /** Quadros prontos que ainda não foram descartados. */
    var ready: Int = 0
        private set
    private var discarded = 0L

    fun accept(samples: FloatArray) {
        if (held + samples.size > audio.size) audio = audio.copyOf(max(audio.size * 2, held + samples.size))
        samples.copyInto(audio, held)
        held += samples.size
        while (nextStart() + WINDOW <= total) compute()
        val drop = (nextStart() - origin).coerceIn(0, held.toLong()).toInt()
        if (drop > RATE / 2) { audio.copyInto(audio, 0, drop, held); held -= drop; origin += drop }
    }

    /** Completa os últimos quadros espelhando o fim. Depois disso não entra mais áudio. */
    fun flush() { val last = (total + SHIFT / 2) / SHIFT; while (discarded + ready < last) compute() }

    /** Copia os [count] primeiros quadros guardados. */
    fun peek(count: Int): FloatArray { require(count <= ready); return features.copyOf(count * bins) }

    fun discard(count: Int) {
        require(count <= ready)
        features.copyInto(features, 0, count * bins, ready * bins)
        ready -= count
        discarded += count
    }

    private fun nextStart(): Long = (discarded + ready) * SHIFT + SHIFT / 2 - WINDOW / 2

    private fun compute() {
        val from = nextStart()
        var sum = 0f
        for (i in 0 until WINDOW) {
            var at = from + i
            while (at < 0 || at >= total) at = if (at < 0) -at - 1 else 2 * total - 1 - at
            val v = audio[(at - origin).toInt()]
            frame[i] = v
            sum += v
        }
        val mean = sum / WINDOW
        for (i in 0 until WINDOW) frame[i] -= mean
        for (i in WINDOW - 1 downTo 1) frame[i] -= 0.97f * frame[i - 1]
        frame[0] -= 0.97f * frame[0]
        for (i in 0 until WINDOW) frame[i] = (frame[i] * window[i]).toFloat()
        frame.fill(0f, WINDOW, FFT)
        spectrum.compute(frame, power)
        if ((ready + 1) * bins > features.size) features = features.copyOf(features.size * 2)
        for (b in 0 until bins) features[ready * bins + b] = ln(max(bank.energy(b, power), EPSILON)).toFloat()
        ready++
    }

    private companion object { const val EPSILON = 1.1920928955078125e-7 }
}

/** Entrada do Parakeet como no NeMo: pré-ênfase no sinal inteiro, quadros centrados, janela hann simétrica e cada faixa com média 0 e desvio 1. */
internal object NemoFeatures {
    private const val GUARD = 5.9604644775390625e-8

    fun frames(samples: Int): Int = samples / SHIFT

    /** Faixas por quadros, na ordem que o modelo espera; vazio quando o áudio não chega a dois quadros. */
    fun compute(samples: FloatArray, bins: Int): FloatArray {
        val frames = frames(samples.size)
        if (frames < 2) return FloatArray(0)
        val bank = MelBank.slaney(bins, 0.0, RATE / 2.0)
        val spectrum = PowerSpectrum()
        val power = DoubleArray(FFT / 2 + 1)
        val frame = FloatArray(FFT)
        val window = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1)) }
        val out = FloatArray(bins * frames)
        for (t in 0 until frames) {
            frame.fill(0f)
            val from = t * SHIFT - WINDOW / 2
            for (i in 0 until WINDOW) {
                val at = from + i
                if (at < 0 || at >= samples.size) continue
                val v = if (at == 0) samples[0] else samples[at] - 0.97f * samples[at - 1]
                frame[(FFT - WINDOW) / 2 + i] = (v * window[i]).toFloat()
            }
            spectrum.compute(frame, power)
            for (b in 0 until bins) out[b * frames + t] = ln(bank.energy(b, power) + GUARD).toFloat()
        }
        for (b in 0 until bins) {
            val at = b * frames
            var mean = 0.0
            for (t in 0 until frames) mean += out[at + t]
            mean /= frames
            var spread = 0.0
            for (t in 0 until frames) { val d = out[at + t] - mean; spread += d * d }
            val deviation = sqrt(spread / (frames - 1)) + 1e-5
            for (t in 0 until frames) out[at + t] = ((out[at + t] - mean) / deviation).toFloat()
        }
        return out
    }
}
