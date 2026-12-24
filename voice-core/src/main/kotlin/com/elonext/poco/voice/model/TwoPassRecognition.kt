package com.elonext.poco.voice.model

import com.elonext.poco.voice.Reread
import com.elonext.poco.voice.SecondReader
import com.elonext.poco.voice.contracts.ModelGap
import com.elonext.poco.voice.contracts.SpeechRecognizer
import com.elonext.poco.voice.contracts.Transcript
import com.elonext.poco.voice.contracts.VoiceAudio
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.governor.ModelUse
import com.elonext.poco.voice.governor.VoiceModels
import com.elonext.poco.voice.governor.VoicePlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
    /** Modelo ausente, sem memória ou não admitido; veja [Reread.gap]. */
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

/**
 * Relê com o modelo cuidadoso uma fala que o rápido entendeu mal. O modelo passa por [VoiceModels], que solta o rápido antes de carregar:
 * nunca há dois reconhecedores na memória. Falha ou demora devolvem o primeiro texto na hora; o modelo atrasado é interrompido e fechado
 * em [scope].
 */
public class TwoPassRecognition(
    private val policy: TwoPassPolicy,
    private val models: VoiceModels,
    private val careful: VoiceModel,
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher,
    /** O texto admite mais de um pedido. */
    private val ambiguous: (String) -> Boolean = { false },
    private val load: () -> SpeechRecognizer,
) : SecondReader {

    override suspend fun refine(first: Transcript, samples: FloatArray, plan: VoicePlan): Reread {
        policy.refuse(first, policy.enabled && ambiguous(first.text), VoiceAudio.millis(samples.size.toLong()))?.let { return Reread(first, it) }
        if (plan.careful != careful.id) return Reread(first, SecondPass.UNAVAILABLE, ModelGap.NOT_ADMITTED)
        val answer = CompletableDeferred<Reread>()
        val run = Run()
        val job = scope.launch(worker) { answer.complete(read(first, samples, plan, run)) }
        job.invokeOnCompletion { answer.complete(Reread(first, SecondPass.FAILED)) }
        try {
            return withTimeoutOrNull(policy.timeoutMillis) { answer.await() } ?: Reread(first, SecondPass.TIMEOUT).also { run.abandon(scope) }
        } catch (e: CancellationException) {
            run.abandon(scope)
            throw e
        }
    }

    private suspend fun read(first: Transcript, speech: FloatArray, plan: VoicePlan, run: Run): Reread = try {
        val use = models.use(careful, plan.threads, keepWarmMs = 0, exclusive = !plan.together, load = load) { reader ->
            if (run.hold(reader)) reader.open().use { it.accept(speech); it.finish() } else null
        }
        when (use) {
            is ModelUse.Missing -> Reread(first, SecondPass.UNAVAILABLE, use.gap)
            is ModelUse.Done -> {
                val second = use.value
                when {
                    second == null -> Reread(first, SecondPass.TIMEOUT)
                    second.text.isBlank() -> Reread(first, SecondPass.NOTHING_BETTER)
                    else -> Reread(Transcript(second.text, second.confidence, (listOf(first.text) + second.alternatives).filter { it.isNotBlank() && it != second.text }.distinct()), SecondPass.USED)
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Reread(first, if (run.abandoned) SecondPass.TIMEOUT else SecondPass.FAILED)
    } catch (_: OutOfMemoryError) {
        Reread(first, SecondPass.UNAVAILABLE, ModelGap.NOT_ENOUGH_RAM)
    } catch (_: LinkageError) {
        Reread(first, SecondPass.UNAVAILABLE, ModelGap.LOAD_FAILED)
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
