package com.elonext.poco.voice.model

import com.elonext.poco.voice.contracts.ModelGap
import com.elonext.poco.voice.contracts.SpeechRecognizer
import com.elonext.poco.voice.contracts.Transcript
import com.elonext.poco.voice.contracts.VoiceAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/** Por que a segunda etapa rodou ou não, e o que ela rendeu. */
@Serializable
public enum class SecondPass {
    /** Desligada: é o padrão, até haver ganho medido que pague o custo no aparelho. */
    DISABLED,
    /** O primeiro resultado já é confiável e sem dúvida. */
    NOT_NEEDED,
    NOTHING_HEARD, TOO_LONG,
    /** Modelo ausente, sem memória ou não admitido; veja [Refined.gap]. */
    UNAVAILABLE,
    /** Rodou e o texto dela vale. */
    USED,
    FAILED, TIMEOUT, NOTHING_BETTER,
}

public data class TwoPassPolicy(
    val enabled: Boolean = false,
    /** Abaixo desta certeza média a fala é relida. */
    val minConfidence: Float = 0.85f,
    val maxSpeechMillis: Int = 15_000,
    /** Conta carregar o modelo e ler a fala. */
    val timeoutMillis: Long = 6_000,
) {
    init { require(minConfidence in 0f..1f && maxSpeechMillis > 0 && timeoutMillis > 0) { "Política de segunda etapa inválida" } }

    /** null manda rodar; senão, o motivo de não rodar. [ambiguous] vem de quem entendeu o comando. */
    public fun refuse(first: Transcript, ambiguous: Boolean, speechMillis: Long): SecondPass? = when {
        !enabled -> SecondPass.DISABLED
        first.text.isBlank() && !ambiguous -> SecondPass.NOTHING_HEARD
        !ambiguous && first.confidence.let { it == null || it >= minConfidence } -> SecondPass.NOT_NEEDED
        speechMillis > maxSpeechMillis -> SecondPass.TOO_LONG
        else -> null
    }
}

/** Resposta de quem administra a memória ao pedido de carregar o segundo modelo. */
public sealed interface SecondPassRoom {
    /** Cabem os dois carregados, mas só um trabalha por vez. */
    public data object Both : SecondPassRoom

    /** Só cabe depois de fechar o primeiro. */
    public data object AfterRelease : SecondPassRoom
    public data class Denied(val gap: ModelGap) : SecondPassRoom
}

public data class Refined(val transcript: Transcript, val outcome: SecondPass, val gap: ModelGap? = null)

/**
 * Relê com o modelo cuidadoso uma fala que o rápido entendeu mal. Só um reconhecedor grande trabalha por vez: quem usa o rápido passa por
 * [exclusive]. Falha ou demora devolvem o primeiro texto na hora; o modelo atrasado é interrompido e fechado em [scope], e até ele sair
 * [exclusive] espera.
 */
public class TwoPassRecognition(
    private val policy: TwoPassPolicy,
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher,
    private val room: () -> SecondPassRoom,
    /** Fecha o reconhecedor rápido e só volta quando a memória dele saiu. */
    private val releaseFast: () -> Unit,
    private val loadCareful: () -> SpeechRecognizer,
) {
    private val heavy = Mutex()

    /** Usa um reconhecedor grande com a garantia de que o outro está parado. */
    public suspend fun <T> exclusive(block: suspend () -> T): T = heavy.withLock { block() }

    public suspend fun refine(first: Transcript, speech: FloatArray, ambiguous: Boolean = false): Refined {
        policy.refuse(first, ambiguous, VoiceAudio.millis(speech.size.toLong()))?.let { return Refined(first, it) }
        val answer = CompletableDeferred<Refined>()
        val run = Run()
        val job = scope.launch(worker) {
            heavy.withLock { answer.complete(read(first, speech, run)) }
        }
        job.invokeOnCompletion { answer.complete(Refined(first, SecondPass.FAILED)) }
        try {
            return withTimeoutOrNull(policy.timeoutMillis) { answer.await() } ?: Refined(first, SecondPass.TIMEOUT).also { run.abandon(scope) }
        } catch (e: CancellationException) {
            run.abandon(scope)
            throw e
        }
    }

    private fun read(first: Transcript, speech: FloatArray, run: Run): Refined {
        if (run.abandoned) return Refined(first, SecondPass.TIMEOUT)
        return try {
            when (val r = room()) {
                is SecondPassRoom.Denied -> return Refined(first, SecondPass.UNAVAILABLE, r.gap)
                SecondPassRoom.AfterRelease -> releaseFast()
                SecondPassRoom.Both -> Unit
            }
            val careful = loadCareful()
            try {
                if (!run.hold(careful)) return Refined(first, SecondPass.TIMEOUT)
                val second = careful.open().use { it.accept(speech); it.finish() }
                if (second.text.isBlank()) Refined(first, SecondPass.NOTHING_BETTER)
                else Refined(Transcript(second.text, second.confidence, (listOf(first.text) + second.alternatives).filter { it.isNotBlank() && it != second.text }.distinct()), SecondPass.USED)
            } finally {
                careful.close()
            }
        } catch (_: Exception) {
            Refined(first, if (run.abandoned) SecondPass.TIMEOUT else SecondPass.FAILED)
        } catch (_: OutOfMemoryError) {
            Refined(first, SecondPass.UNAVAILABLE, ModelGap.NOT_ENOUGH_RAM)
        } catch (_: LinkageError) {
            Refined(first, SecondPass.UNAVAILABLE, ModelGap.LOAD_FAILED)
        }
    }

    /** O reconhecedor em uso, para poder interrompê-lo de fora. */
    private class Run {
        private var recognizer: SpeechRecognizer? = null
        var abandoned = false
            @Synchronized get
            private set

        @Synchronized fun hold(r: SpeechRecognizer): Boolean { if (abandoned) return false; recognizer = r; return true }

        /** Fechar espera a rede parar, então não acontece em quem está esperando a resposta. */
        fun abandon(scope: CoroutineScope) {
            val r = synchronized(this) { abandoned = true; recognizer } ?: return
            scope.launch(Dispatchers.IO) { r.close() }
        }
    }
}
