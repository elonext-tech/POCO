package com.elonext.poco.voice.android.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.elonext.poco.voice.contracts.SpeechControl
import com.elonext.poco.voice.contracts.SpeechEnd
import com.elonext.poco.voice.contracts.SpeechProblem
import com.elonext.poco.voice.contracts.SpeechStyle
import com.elonext.poco.voice.contracts.SpeechVoice
import com.elonext.poco.voice.speech.SpeechSynthesizer
import com.elonext.poco.voice.speech.SpokenText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/** Saída de som de uma fala. [silence] pode vir de outra thread e destrava [write]. */
internal interface PcmOutput : AutoCloseable {
    /** Bloqueia até aceitar tudo. Falso quando a saída falhou ou foi calada. */
    fun write(samples: FloatArray): Boolean
    fun silence()

    /** Empurra o que ainda está parado na memória do som para o alto-falante. */
    fun drain()

    /** Quanto do que foi aceito já tocou, em amostras. */
    fun played(): Long
}

/** Voz neural local: gera e toca ao mesmo tempo, frase por frase. Não muda o tom, e [controls] diz isso. */
public class NeuralVoice internal constructor(
    private val synthesizer: SpeechSynthesizer,
    private val prepare: (String) -> String,
    private val worker: CoroutineDispatcher,
    /** Do pedido até o primeiro som. */
    private val startTimeoutMillis: Long,
    private val output: (rate: Int, volume: Float) -> PcmOutput?,
) : SpeechVoice {
    /** Fecha o [synthesizer] junto com a voz. */
    public constructor(synthesizer: SpeechSynthesizer, prepare: (String) -> String = SpokenText()::normalize) :
        this(synthesizer, prepare, Dispatchers.IO, 15_000, { rate, volume -> TrackOutput.open(rate, volume) })

    override val id: String get() = synthesizer.id
    override val controls: Set<SpeechControl> = setOf(SpeechControl.RATE, SpeechControl.VOLUME)

    private val turn = Mutex()
    private val gate = Any()
    private var current: Turn? = null
    private var closed = false

    private inner class Turn {
        private var out: PcmOutput? = null
        var end: SpeechEnd? = null
            @Synchronized get
            private set

        /** O primeiro fim vale; os seguintes são consequência dele. */
        fun halt(result: SpeechEnd) {
            val o = synchronized(this) { if (end != null) return; end = result; out }
            synthesizer.cancel()
            o?.silence()
        }

        @Synchronized fun attach(o: PcmOutput): Boolean { if (end != null) return false; out = o; return true }
        @Synchronized fun detach() { out = null }
    }

    override suspend fun speak(text: String, style: SpeechStyle, onStart: () -> Unit): SpeechEnd = turn.withLock {
        val written = prepare(text)
        if (written.none { it.isLetterOrDigit() }) return SpeechEnd.Completed
        val now = Turn()
        synchronized(gate) { if (closed) return SpeechEnd.Failed(SpeechProblem.ENGINE_ERROR, "fechada"); current = now }
        try {
            coroutineScope {
                val sounding = AtomicBoolean()
                val job = async(worker) { perform(now, written, style) { sounding.set(true); onStart() } }
                val watch = launch(worker) { delay(startTimeoutMillis); if (!sounding.get()) now.halt(SpeechEnd.Failed(SpeechProblem.TIMEOUT)) }
                try {
                    job.await()
                } finally {
                    watch.cancel()
                    // Cancelado: as chamadas bloqueantes só saem se a rede e o som pararem.
                    if (!job.isCompleted) { now.halt(SpeechEnd.Interrupted); withContext(NonCancellable) { job.join() } }
                }
            }
        } finally {
            synchronized(gate) { current = null }
        }
    }

    private suspend fun perform(now: Turn, text: String, style: SpeechStyle, onStart: () -> Unit): SpeechEnd = coroutineScope {
        // Uma frase de folga: gerar mais do que isso seria trabalho jogado fora se a pessoa interromper.
        val ready = Channel<FloatArray>(1)
        val maker = launch(worker) {
            try {
                synthesizer.synthesize(text, style.rate) { now.end == null && ready.trySendBlocking(it).isSuccess }
            } catch (e: OutOfMemoryError) {
                now.halt(SpeechEnd.Failed(SpeechProblem.NO_MEMORY))
            } catch (e: Exception) {
                now.halt(SpeechEnd.Failed(SpeechProblem.ENGINE_ERROR, e.javaClass.simpleName))
            } finally {
                ready.close()
            }
        }
        var out: PcmOutput? = null
        try {
            var written = 0L
            for (sound in ready) {
                val o = out ?: output(synthesizer.sampleRate, style.volume)?.also { out = it }
                if (o == null) { now.halt(SpeechEnd.Failed(SpeechProblem.AUDIO_OUTPUT, "saída recusada")); break }
                if (written == 0L && !now.attach(o)) break
                if (written == 0L) onStart()
                if (!o.write(sound)) { now.halt(SpeechEnd.Failed(SpeechProblem.AUDIO_OUTPUT, "saída interrompida")); break }
                written += sound.size
            }
            val o = out
            if (now.end == null && o != null) finishPlaying(now, o, written)
            now.end ?: if (written > 0) SpeechEnd.Completed else SpeechEnd.Failed(SpeechProblem.ENGINE_ERROR, "sem som")
        } finally {
            ready.cancel()
            now.detach()
            out?.close()
            withContext(NonCancellable) { maker.join() }
        }
    }

    /** Aceito não é ouvido: a fala só acaba quando o alto-falante alcança a última amostra. */
    private suspend fun finishPlaying(now: Turn, o: PcmOutput, written: Long) {
        o.drain()
        val limit = 2_000 + (written - o.played()).coerceAtLeast(0) * 1_000 / synthesizer.sampleRate
        withTimeoutOrNull(limit) { while (now.end == null && o.played() < written) delay(20) }
    }

    override fun stop() { synchronized(gate) { current }?.halt(SpeechEnd.Interrupted) }

    override fun close() {
        val now = synchronized(gate) { if (closed) return; closed = true; current }
        now?.halt(SpeechEnd.Interrupted)
        synthesizer.close()
    }
}

internal class TrackOutput private constructor(private val track: AudioTrack) : PcmOutput {
    private var silent = false
    private var released = false

    override fun write(samples: FloatArray): Boolean {
        var at = 0
        while (at < samples.size) {
            synchronized(this) { if (silent) return false }
            val n = track.write(samples, at, minOf(SLICE, samples.size - at), AudioTrack.WRITE_BLOCKING)
            if (n <= 0) return false
            at += n
        }
        return true
    }

    @Synchronized
    override fun silence() {
        silent = true
        if (released) return
        try { track.pause(); track.flush() } catch (_: IllegalStateException) { }
    }

    /** O Android só toca com a memória cheia: um pouco de silêncio empurra o fim da última frase. */
    override fun drain() { write(FloatArray(track.bufferSizeInFrames)) }

    @Synchronized
    override fun played(): Long = if (released) 0 else track.playbackHeadPosition.toLong() and 0xFFFFFFFFL

    @Synchronized
    override fun close() { if (!released) { released = true; track.release() } }

    companion object {
        private const val SLICE = 2_048

        fun open(rate: Int, volume: Float): TrackOutput? {
            val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            if (min <= 0) return null
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(format).setBufferSizeInBytes(maxOf(min, rate / 5 * Float.SIZE_BYTES)).setTransferMode(AudioTrack.MODE_STREAM).build()
            } catch (_: UnsupportedOperationException) { return null } catch (_: IllegalArgumentException) { return null }
            if (track.state != AudioTrack.STATE_INITIALIZED) { track.release(); return null }
            track.setVolume(volume)
            try { track.play() } catch (_: IllegalStateException) { track.release(); return null }
            return TrackOutput(track)
        }
    }
}
