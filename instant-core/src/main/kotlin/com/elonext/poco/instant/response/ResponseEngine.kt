package com.elonext.poco.instant.response

import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.ComplexKind
import com.elonext.poco.instant.contracts.MediaCommand
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.ParameterProblem
import com.elonext.poco.instant.contracts.SystemPanel

/** Implementado pelo Voice Engine (pilar 07). Sem ele, a resposta fica só no texto. */
public fun interface SpeechOutput { public fun speak(text: String) }

/** Frases curtas. Só existe texto de sucesso para um [ActionResult] já devolvido pelo executor. */
public object ResponseEngine {
    public const val CANCELLED: String = "Cancelado."
    public const val INTERRUPTED: String = "Parei o pedido. O que já tinha aberto continua aberto."
    public const val CONFIRM_AGAIN: String = "Não ouvi bem. Confirma, sim ou não?"
    public const val SYSTEM_FAILED: String = "O celular recusou o pedido. Tente de novo."
    public const val NOTHING_TO_CANCEL: String = "Não há nada em andamento para cancelar."
    public const val NEGATED: String = "Certo, não vou fazer isso."
    public const val NOT_UNDERSTOOD: String = "Não entendi. Pode repetir?"
    public const val BUSY: String = "Ainda estou terminando o pedido anterior."
    public const val TIMEOUT: String = "O celular demorou para responder. Tente de novo."
    public const val FORBIDDEN: String = "Isso eu não faço, para proteger seu celular."
    public const val EXPIRED: String = "Essa confirmação venceu. Peça de novo."
    public const val CLOSED: String = "O assistente foi encerrado."
    public const val BROKEN: String = "Não consegui carregar os comandos."
    public const val NOTHING_TO_REPEAT: String = "Não há comando recente para repetir."
    public const val INCREASE_WHAT: String = "O que você quer aumentar?"
    public const val DECREASE_WHAT: String = "O que você quer diminuir?"
    public const val NO_OTHER_APP: String = "Não sei qual é o outro. Diga o nome do aplicativo."
    public const val SEVERAL_COMMANDS: String = "Entendi mais de um pedido. Qual faço primeiro?"
    public const val NOT_IMPLEMENTED: String = "Isso eu ainda não faço por comando."
    public const val UNKNOWN_APP: String = "Esse aplicativo não está instalado."

    public fun acted(command: CommandDefinition, action: Action, parameters: Map<String, Parameter>, result: ActionResult): String {
        result.reason?.let { if (!result.done) return refused(action, it) }
        // Chegou ao limite: nada mudou, e dizer "ajustado" seria falso.
        if (result.reason == ActionReason.AT_LIMIT) return refused(action, ActionReason.AT_LIMIT)
        val template = command.responses[if (result.state == ActionState.CONFIRMED) "confirmed" else "dispatched"] ?: command.responses["dispatched"] ?: return "Certo."
        return fill(template, action, parameters, result) ?: "Certo."
    }

    public fun confirm(command: CommandDefinition, parameters: Map<String, Parameter>, action: Action? = null): String = messageQuestion(action, parameters)
        ?: command.responses["confirm"]?.let { fill(it, null, parameters, null) } ?: "Você confirma?"

    private fun messageQuestion(action: Action?, parameters: Map<String, Parameter>): String? {
        val link = (action as? Action.OpenLink)?.link ?: return null
        val body = (parameters["body"] as? Parameter.Text)?.raw ?: return null
        return "Abro ${if (link.uri.startsWith("smsto:")) "o SMS" else "o WhatsApp"} com a mensagem \"$body\"? Você escolhe o contato e envia."
    }

    public fun didYouMean(command: CommandDefinition, parameters: Map<String, Parameter>): String {
        val phrase = command.responses["ask"]?.let { fill(it, null, parameters, null) }
        return phrase ?: "Não tenho certeza. Quis dizer \"${example(command, parameters)}\"?"
    }

    public fun choose(options: List<String>): String = "Qual deles: ${options.dropLast(1).joinToString(", ")} ou ${options.last()}?"

    public fun notInstalled(name: String?): String = if (name == null) UNKNOWN_APP else "O $name não está instalado."

    public fun disabled(name: String): String = "O $name está desativado no celular."

    public fun parameter(parameter: String, problem: ParameterProblem): String = when (parameter) {
        "app" -> "Qual aplicativo?"
        "percent" -> if (problem == ParameterProblem.MISSING) "Em quanto, de 0 a 100?" else "O volume vai de 0 a 100%."
        "levels" -> "Quantos níveis, de 1 a 15?"
        "duration" -> if (problem == ParameterProblem.MISSING) "De quanto tempo?" else "O temporizador vai de 1 segundo a 24 horas."
        "time" -> if (problem == ParameterProblem.MISSING) "Para que horas?" else "Esse horário não existe."
        "query" -> "O que devo procurar?"
        "expression" -> "Qual é a conta?"
        "number" -> "Qual número?"
        "body" -> "O que devo escrever? Diga o pedido e a mensagem juntos."
        "date", "from", "to" -> "Qual data ou unidade?"
        else -> "Faltou uma informação. Pode completar?"
    }

    public fun specialistMissing(kind: ComplexKind): String = when (kind) {
        ComplexKind.INFERENCE -> "Isso precisa da inteligência local, que ainda não está instalada."
        ComplexKind.KNOWLEDGE -> "Isso precisa da base de conhecimento, que ainda não está instalada."
    }

    public const val SPECIALIST_FAILED: String = "Não consegui responder agora."

    private fun refused(action: Action, reason: ActionReason): String = when (reason) {
        ActionReason.APP_NOT_INSTALLED -> UNKNOWN_APP
        ActionReason.APP_DISABLED -> "Esse aplicativo está desativado no celular."
        ActionReason.NOT_LAUNCHABLE -> "O Android não deixa abrir esse aplicativo diretamente."
        ActionReason.BACKGROUND_RESTRICTED -> "O Android só me deixa abrir isso com o assistente na tela."
        ActionReason.NO_HARDWARE -> if (action is Action.Flashlight) "Este celular não tem lanterna." else "Este celular não tem esse recurso."
        ActionReason.HARDWARE_BUSY -> if (action is Action.Flashlight) "A câmera está usando a lanterna agora." else "Esse recurso está em uso agora."
        ActionReason.NO_HANDLER -> "Não há aplicativo no celular que faça isso."
        ActionReason.VOLUME_FIXED -> "Este aparelho não permite mudar esse volume."
        ActionReason.AT_LIMIT -> "O volume já está no limite."
        ActionReason.POLICY_PROTECTED -> "O modo Não perturbe protege esse volume."
        ActionReason.PERMISSION_MISSING -> "Falta uma permissão do Android para isso."
        ActionReason.NO_MEDIA_SESSION -> if ((action as? Action.Media)?.command == MediaCommand.PLAY) "Nenhum som começou. Abra o aplicativo de música." else "Não há nada tocando agora."
        ActionReason.OPENED_SYSTEM_SCREEN -> when ((action as? Action.OpenPanel)?.panel) {
            SystemPanel.WIFI -> "Abri a tela do Wi-Fi. O Android só deixa você ligar ou desligar."
            SystemPanel.BLUETOOTH -> "Abri a tela do Bluetooth. O Android só deixa você ligar ou desligar."
            else -> "Abri a tela do Android para você concluir."
        }
        ActionReason.UNSUPPORTED_VERSION -> "Esta versão do Android não permite isso."
        ActionReason.SYSTEM_ERROR -> SYSTEM_FAILED
        ActionReason.TIMEOUT -> TIMEOUT
    }

    /** null quando falta um valor: melhor uma frase genérica do que uma chave à mostra. */
    private fun fill(template: String, action: Action?, parameters: Map<String, Parameter>, result: ActionResult?): String? {
        var complete = true
        val text = SLOT.replace(template) { slot ->
            when (val name = slot.groupValues[1]) {
                "app" -> (action as? Action.OpenApp)?.app?.label ?: spoken(parameters["app"])
                "observed" -> result?.observed?.toString()
                else -> spoken(parameters[name])
            } ?: "".also { complete = false }
        }
        return text.takeIf { complete }
    }

    private fun example(command: CommandDefinition, parameters: Map<String, Parameter>): String =
        SLOT.replace(command.responses["name"] ?: command.id.substringAfter('.').replace('_', ' ')) { spoken(parameters[it.groupValues[1]]).orEmpty() }

    private fun spoken(value: Parameter?): String? = when (value) {
        null -> null
        is Parameter.Text -> value.raw
        is Parameter.Number -> plain(value.value)
        is Parameter.Percent -> plain(value.value)
        is Parameter.Clock -> "%dh%02d".format(java.util.Locale.ROOT, value.hour, value.minute)
        is Parameter.Duration -> duration(value.seconds)
    }

    private fun plain(value: Double) = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString().replace('.', ',')

    internal fun duration(seconds: Long): String {
        val parts = listOf(seconds / 3600 to "hora", seconds % 3600 / 60 to "minuto", seconds % 60 to "segundo")
            .filter { it.first > 0 }.map { (n, unit) -> "$n $unit${if (n == 1L) "" else "s"}" }
        return if (parts.size < 2) parts.joinToString() else parts.dropLast(1).joinToString(", ") + " e " + parts.last()
    }

    private val SLOT = Regex("""\{(\w+)\}""")
}
