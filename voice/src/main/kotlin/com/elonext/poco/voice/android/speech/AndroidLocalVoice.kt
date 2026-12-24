package com.elonext.poco.voice.android.speech

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.elonext.poco.voice.contracts.SpeechControl
import com.elonext.poco.voice.contracts.SpeechEnd
import com.elonext.poco.voice.contracts.SpeechProblem
import com.elonext.poco.voice.contracts.SpeechStyle
import com.elonext.poco.voice.contracts.SpeechVoice
import com.elonext.poco.voice.speech.SpeechChunks
import com.elonext.poco.voice.speech.SpokenText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * Voz do Android em português do Brasil, só se ela estiver instalada e funcionar sem rede. Sem voz assim, cada fala termina em
 * [SpeechProblem.NO_LOCAL_VOICE] ou [SpeechProblem.NOT_INSTALLED]; uma voz de rede nunca é usada no lugar.
 */
public class AndroidLocalVoice(
    context: Context,
    /** Pacote do motor de fala; null usa o escolhido pela pessoa nas configurações. */
    private val engine: String? = null,
    private val prepare: (String) -> String = SpokenText()::normalize,
    private val startTimeoutMillis: Long = 8_000,
) : SpeechVoice {
    private val context = context.applicationContext
    private val turn = Mutex()
    private val gate = Any()
    private val numbers = AtomicLong()
    private var speaker: TextToSpeech? = null
    private var current: Utterance? = null
    private var closed = false

    @Volatile private var chosen: String? = null

    override val id: String get() = "android-tts" + (chosen?.let { ":$it" } ?: "")
    override val controls: Set<SpeechControl> = setOf(SpeechControl.RATE, SpeechControl.VOLUME, SpeechControl.PITCH)

    /** null quando há voz local pronta; senão, o que falta. */
    public suspend fun check(): SpeechProblem? = turn.withLock { (ready() as? Ready.Missing)?.problem }

    override suspend fun speak(text: String, style: SpeechStyle, onStart: () -> Unit): SpeechEnd = turn.withLock {
        val tts = when (val r = ready()) { is Ready.Yes -> r.tts; is Ready.Missing -> return SpeechEnd.Failed(r.problem, r.detail) }
        val pieces = SpeechChunks.split(prepare(text), first = 300, max = minOf(1_000, TextToSpeech.getMaxSpeechInputLength()))
        if (pieces.isEmpty()) return SpeechEnd.Completed
        val now = Utterance("poco-${numbers.incrementAndGet()}-", pieces.size)
        synchronized(gate) { if (closed) return FINISHED; current = now }
        try {
            tts.setSpeechRate(style.rate)
            tts.setPitch(style.pitch)
            val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, style.volume) }
            for ((i, piece) in pieces.withIndex()) {
                if (now.end.isCompleted) break
                val code = tts.speak(piece, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, params, now.prefix + i)
                if (code != TextToSpeech.SUCCESS) { now.end.complete(SpeechEnd.Failed(SpeechProblem.ENGINE_ERROR, "speak=$code")); break }
            }
            val began = withTimeoutOrNull(startTimeoutMillis) { now.started.await() }
            if (began == true) onStart()
            // Uma fala lenta tem umas 8 letras por segundo; passou muito disso, o motor travou.
            val limit = if (began == null) 0 else startTimeoutMillis + (pieces.sumOf { it.length } * 250L / style.rate).toLong()
            (if (now.end.isCompleted) now.end.await() else withTimeoutOrNull(limit) { now.end.await() }) ?: SpeechEnd.Failed(SpeechProblem.TIMEOUT)
        } finally {
            synchronized(gate) { current = null }
            // Prazo, erro no meio ou cancelamento: o motor não pode continuar falando sozinho.
            if (!now.finished) quietly { tts.stop() }
        }
    }

    override fun stop() {
        val tts = synchronized(gate) { current?.finish(SpeechEnd.Interrupted) ?: return; speaker }
        quietly { tts?.stop() }
    }

    override fun close() {
        val tts = synchronized(gate) { if (closed) return; closed = true; current?.finish(SpeechEnd.Interrupted); speaker.also { speaker = null } }
        quietly { tts?.stop() }
        quietly { tts?.shutdown() }
    }

    private sealed interface Ready {
        class Yes(val tts: TextToSpeech) : Ready
        class Missing(val problem: SpeechProblem, val detail: String = "") : Ready
    }

    /** Liga o motor na primeira vez e confere a voz a cada fala, porque a pessoa pode removê-la nas configurações. */
    private suspend fun ready(): Ready {
        val old = synchronized(gate) { if (closed) return Ready.Missing(SpeechProblem.ENGINE_ERROR, "fechada"); speaker }
        val tts = old ?: when (val started = connect()) { is Ready.Yes -> started.tts; is Ready.Missing -> return started }
        val all = try { tts.voices.orEmpty().filterNotNull() } catch (_: RuntimeException) { emptyList() }
        val brazilian = all.filter { it.locale.language in setOf("pt", "por") && it.locale.country in setOf("BR", "BRA") }
        val local = brazilian.filter { !it.isNetworkConnectionRequired }
        val installed = local.filter { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
        val best = installed.sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.latency }.thenBy { it.name }).firstOrNull()
        if (best == null) {
            chosen = null
            // Um motor que caiu também não lista vozes; na próxima fala ele é ligado de novo.
            if (all.isEmpty()) discard(tts)
            return if (local.isNotEmpty()) Ready.Missing(SpeechProblem.NOT_INSTALLED, "voz pt-BR não baixada")
            else Ready.Missing(SpeechProblem.NO_LOCAL_VOICE, if (brazilian.isNotEmpty()) "só há voz pt-BR de rede" else "sem voz pt-BR")
        }
        if (tts.setVoice(best) != TextToSpeech.SUCCESS) { discard(tts); return Ready.Missing(SpeechProblem.ENGINE_ERROR, "voz recusada") }
        chosen = best.name
        return Ready.Yes(tts)
    }

    private suspend fun connect(): Ready {
        val status = CompletableDeferred<Int>()
        val tts = TextToSpeech(context, { status.complete(it) }, engine)
        val code = try { withTimeoutOrNull(startTimeoutMillis) { status.await() } } catch (e: Throwable) { quietly { tts.shutdown() }; throw e }
        if (code != TextToSpeech.SUCCESS) {
            quietly { tts.shutdown() }
            return Ready.Missing(if (code == null) SpeechProblem.TIMEOUT else SpeechProblem.NO_LOCAL_VOICE, "motor de fala indisponível")
        }
        tts.setOnUtteranceProgressListener(listener)
        tts.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        val kept = synchronized(gate) { if (closed) false else { speaker = tts; true } }
        if (!kept) { quietly { tts.shutdown() }; return Ready.Missing(SpeechProblem.ENGINE_ERROR, "fechada") }
        return Ready.Yes(tts)
    }

    private fun discard(tts: TextToSpeech) { synchronized(gate) { if (speaker === tts) speaker = null }; quietly { tts.shutdown() } }

    private class Utterance(val prefix: String, val pieces: Int) {
        val started = CompletableDeferred<Boolean>()
        val end = CompletableDeferred<SpeechEnd>()

        /** O motor disse que acabou por conta própria. */
        @Volatile var finished = false

        fun finish(result: SpeechEnd) { end.complete(result); started.complete(false) }
    }

    private val listener = object : UtteranceProgressListener() {
        private fun of(id: String?): Utterance? = synchronized(gate) { current?.takeIf { id != null && id.startsWith(it.prefix) } }
        override fun onStart(id: String?) { of(id)?.started?.complete(true) }
        override fun onDone(id: String?) {
            val now = of(id) ?: return
            if (id == now.prefix + (now.pieces - 1)) { now.finished = true; now.started.complete(true); now.finish(SpeechEnd.Completed) }
        }
        override fun onStop(id: String?, interrupted: Boolean) { of(id)?.finish(SpeechEnd.Interrupted) }

        @Deprecated("O Android ainda exige esta versão", ReplaceWith("onError(id, code)"))
        override fun onError(id: String?) { of(id)?.finish(SpeechEnd.Failed(SpeechProblem.ENGINE_ERROR)) }
        override fun onError(id: String?, code: Int) {
            val problem = when (code) {
                TextToSpeech.ERROR_NOT_INSTALLED_YET -> SpeechProblem.NOT_INSTALLED
                TextToSpeech.ERROR_OUTPUT -> SpeechProblem.AUDIO_OUTPUT
                TextToSpeech.ERROR_NETWORK, TextToSpeech.ERROR_NETWORK_TIMEOUT -> SpeechProblem.NO_LOCAL_VOICE
                else -> SpeechProblem.ENGINE_ERROR
            }
            of(id)?.finish(SpeechEnd.Failed(problem, "erro $code"))
        }
    }

    private companion object {
        val FINISHED = SpeechEnd.Failed(SpeechProblem.ENGINE_ERROR, "fechada")

        /** O motor é outro processo e pode ter morrido; parar ou desligar um morto não é erro. */
        inline fun quietly(block: () -> Unit) { try { block() } catch (_: RuntimeException) { } }
    }
}
