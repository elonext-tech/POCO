package com.elonext.poco.instant.runtime

import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.AudioStream
import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.MediaCommand
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.SystemPanel
import com.elonext.poco.instant.contracts.VolumeChange
import com.elonext.poco.instant.deeplink.DeepLinks

/** Transforma a definição do catálogo em ação. Só dados: um comando novo que use um executor existente não exige código. */
internal object ActionPlanner {
    /** null quando o catálogo pede algo que nenhum executor atende. */
    fun plan(command: CommandDefinition, parameters: Map<String, Parameter>, app: InstalledApp?, messenger: String? = null): Action? {
        val arguments = command.arguments
        return when (command.executor) {
            ExecutorKind.APP -> app?.let(Action::OpenApp)
            ExecutorKind.PANEL -> constant<SystemPanel>(arguments["panel"])?.let(Action::OpenPanel)
            ExecutorKind.LIGHT -> arguments["on"]?.toBooleanStrictOrNull()?.let(Action::Flashlight)
            ExecutorKind.MEDIA -> constant<MediaCommand>(arguments["command"])?.let(Action::Media)
            ExecutorKind.VOLUME -> volume(arguments["change"], parameters)
            ExecutorKind.TIMER -> (parameters["duration"] as? Parameter.Duration)?.let { Action.Timer(it.seconds) }
            ExecutorKind.ALARM -> (parameters["time"] as? Parameter.Clock)?.let { Action.Alarm(it.hour, it.minute) }
            ExecutorKind.DIAL -> Action.Dial(text(parameters["number"])?.filter { it.isDigit() || it == '+' }?.ifEmpty { null })
            // Mensagem só pelo executor próprio, que sempre pede confirmação.
            ExecutorKind.LINK -> DeepLinks.build(arguments["target"].orEmpty().takeUnless { it.endsWith("_message") }.orEmpty(), raw(parameters["query"]).orEmpty())?.let(Action::OpenLink)
            // Só abre a tela de composição: quem escolhe o contato e envia é o usuário.
            ExecutorKind.MESSAGE -> messenger?.let { DeepLinks.build(it, raw(parameters["body"]).orEmpty()) }?.let(Action::OpenLink)
            ExecutorKind.UTILITY, ExecutorKind.CONTROL, ExecutorKind.NONE -> null
        }
    }

    private fun volume(change: String?, parameters: Map<String, Parameter>): Action? {
        val stream = text(parameters["stream"])?.let { constant<AudioStream>(it) ?: return null } ?: AudioStream.MEDIA
        val percent = (parameters["percent"] as? Parameter.Percent)?.value?.let(Math::round)?.toInt()
        val levels = (parameters["levels"] as? Parameter.Number)?.value?.toInt() ?: 1
        val sign = if (change == "down") -1 else 1
        val what = when (change) {
            "up", "down" -> if (percent != null && percent in 1..100) VolumeChange.Points(sign * percent) else VolumeChange.Step(sign * levels)
            "set" -> percent?.takeIf { it in 0..100 }?.let(VolumeChange::Percent)
            "mute" -> VolumeChange.Mute
            "unmute" -> VolumeChange.Unmute
            else -> null
        }
        return what?.let { Action.Volume(stream, it) }
    }

    private inline fun <reified T : Enum<T>> constant(name: String?): T? = enumValues<T>().firstOrNull { it.name == name }
    private fun text(parameter: Parameter?): String? = (parameter as? Parameter.Text)?.value
    private fun raw(parameter: Parameter?): String? = (parameter as? Parameter.Text)?.raw
}
