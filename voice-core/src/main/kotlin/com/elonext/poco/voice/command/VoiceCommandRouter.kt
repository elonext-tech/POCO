package com.elonext.poco.voice.command

import com.elonext.poco.instant.InstantEngine
import com.elonext.poco.instant.InstantErrorCode
import com.elonext.poco.instant.InstantResult
import com.elonext.poco.instant.InstantState
import com.elonext.poco.instant.contracts.InputSource
import com.elonext.poco.instant.contracts.InstantRequest
import com.elonext.poco.voice.contracts.Transcript
import com.elonext.poco.voice.language.SpokenLanguage

/**
 * Leva a transcrição final direto ao Instant Response, sem modelo de linguagem. A autorização, o risco e a execução continuam sendo
 * dele; aqui só se corrige a transcrição e se traduz o resultado. Não guarda o que foi dito.
 */
public class VoiceCommandRouter(private val instant: InstantEngine, private val language: SpokenLanguage, @Volatile public var scale: ConfidenceScale = ConfidenceScale.CAUTIOUS) {
    private val lock = Any()
    /** Impressão da última dúvida, para não fazer a mesma pergunta duas vezes seguidas. */
    private var lastDoubt: Int? = null

    /** [turnId] identifica a fala: o mesmo turno nunca executa duas vezes. */
    public suspend fun route(transcript: Transcript, turnId: String): VoiceOutcome {
        if (transcript.text.none { it.isLetterOrDigit() }) return reject(VoiceReason.NO_WORDS, "Não consegui entender as palavras. Pode repetir?")
        // Nunca truncar hipóteses: a primeira descartada pode negar a ação.
        if (transcript.alternatives.size > MAX_ALTERNATIVES) {
            return reject(VoiceReason.SEVERAL_MEANINGS, "Ouvi várias possibilidades. Pode repetir?")
        }
        val spoken = language.prepare(transcript.text)
        val certainty = scale.certainty(transcript.confidence)?.times(spoken.trust) ?: spoken.trust.takeIf { it < 1f }
        val others = transcript.alternatives.map { language.prepare(it).text }.filter { it != spoken.text }.distinct()
        // A aproximação de "luzes" para "luz" pode ligar a lanterna em vez da iluminação da casa.
        if (LIGHTS.matches(spoken.text.trim()) || others.any { LIGHTS.matches(it.trim()) }) {
            return reject(VoiceReason.NOT_A_COMMAND, "Só controlo a lanterna do aparelho. Diga lanterna para usá-la.")
        }
        return outcome(instant.handle(InstantRequest(spoken.text, turnId, InputSource.SPEECH, others, certainty)))
    }

    private fun reject(reason: VoiceReason, message: String): VoiceOutcome {
        // O Instant não recebeu este turno. Uma resposta futura não pode confirmar a pergunta anterior.
        cancel()
        return VoiceOutcome.NotRecognized(reason, message)
    }

    public suspend fun confirm(token: String, accepted: Boolean): VoiceOutcome = outcome(instant.confirm(token, accepted))

    /** Para o que estiver em andamento e descarta a pergunta pendente. */
    public fun cancel(): Boolean { synchronized(lock) { lastDoubt = null }; return instant.cancel() }

    private fun outcome(result: InstantResult): VoiceOutcome {
        val code = result.error?.code
        val outcome = when (result.state) {
            InstantState.DONE, InstantState.DISPATCHED -> VoiceOutcome.Understood(result.commandId, true, result.response, result = result)
            InstantState.NEEDS_CONFIRMATION -> VoiceOutcome.Ambiguous(if (code == InstantErrorCode.LOW_CONFIDENCE) VoiceReason.LOW_CONFIDENCE else VoiceReason.SEVERAL_MEANINGS, result.response, result.options, result.confirmation, result.commandId)
            InstantState.NEEDS_CLARIFICATION -> when {
                code == InstantErrorCode.PARAMETER -> VoiceOutcome.Ambiguous(VoiceReason.MISSING_VALUE, result.response, commandId = result.commandId)
                code == InstantErrorCode.NOT_UNDERSTOOD -> VoiceOutcome.NotRecognized(VoiceReason.NOT_A_COMMAND, result.response)
                code == InstantErrorCode.LOW_CONFIDENCE && result.confirmation == null -> VoiceOutcome.NotRecognized(VoiceReason.LOW_CONFIDENCE, result.response)
                else -> VoiceOutcome.Ambiguous(if (code == InstantErrorCode.LOW_CONFIDENCE) VoiceReason.LOW_CONFIDENCE else VoiceReason.SEVERAL_MEANINGS, result.response, result.options, result.confirmation, result.commandId)
            }
            InstantState.NEEDS_USER -> VoiceOutcome.Understood(result.commandId, false, result.response, VoiceReason.RESOURCE, result)
            InstantState.REFUSED -> VoiceOutcome.Unavailable(VoiceReason.FORBIDDEN, result.response)
            InstantState.UNAVAILABLE -> VoiceOutcome.Unavailable(VoiceReason.RESOURCE, result.response)
            InstantState.CANCELLED -> VoiceOutcome.NotRecognized(VoiceReason.CANCELLED, result.response)
            InstantState.IGNORED -> if (code == InstantErrorCode.DUPLICATE) VoiceOutcome.Understood(result.commandId, false, "", VoiceReason.REPEATED, result) else VoiceOutcome.Understood(result.commandId, false, result.response, VoiceReason.NEGATED, result)
            InstantState.FAILED -> VoiceOutcome.Unavailable(if (code == InstantErrorCode.SPECIALIST_UNAVAILABLE) VoiceReason.RESOURCE else VoiceReason.FAILED, result.response)
        }
        return once(outcome, result)
    }

    /** A segunda dúvida igual vira orientação em vez de pergunta. Confirmação de ação sensível é segurança, não dúvida, e sempre volta. */
    private fun once(outcome: VoiceOutcome, result: InstantResult): VoiceOutcome = synchronized(lock) {
        val doubt = when (outcome) {
            is VoiceOutcome.Ambiguous -> listOf(result.commandId, outcome.reason, outcome.response, outcome.options).hashCode().takeIf { result.state != InstantState.NEEDS_CONFIRMATION }
            is VoiceOutcome.NotRecognized -> outcome.reason.hashCode()
            else -> null
        }
        val repeated = doubt != null && doubt == lastDoubt
        lastDoubt = if (repeated) null else doubt
        if (!repeated) return outcome
        instant.cancel()
        VoiceOutcome.NotRecognized(VoiceReason.STILL_UNCLEAR, "Ainda não entendi. Diga o pedido completo, por exemplo: abre o WhatsApp.")
    }

    private companion object {
        const val MAX_ALTERNATIVES = 20
        val LIGHTS = Regex("""(?:ligar?|ligue|desligar?|desligue|acend[ae]|acender|apagar?|apague)\s+(?:as\s+)?luzes[.!?]*""", RegexOption.IGNORE_CASE)
    }
}
