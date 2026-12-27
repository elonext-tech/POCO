package tech.elonext.ai.app

import com.elonext.poco.instant.InstantConfig
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.intent.FastIntentEngine
import com.elonext.poco.instant.language.AliasDictionary
import com.elonext.poco.instant.registry.CommandRegistry
import tech.elonext.ai.agent.OtherWords

/**
 * Leitura do pilar 03 para os pedidos que o assistente não reconheceu. Só entende: quem executa, confirma e confere é o
 * assistente. Ficam de fora os comandos que saem do aparelho e tudo o que só pareceu um comando.
 */
class InstantWords : OtherWords {
    private val intents by lazy { FastIntentEngine(CommandRegistry.bundled(), AliasDictionary.bundled()) }

    override fun read(said: String): OtherWords.Reading? = when (val heard = intents.interpret(said)) {
        is Interpretation.Negated -> OtherWords.Reading.refused()
        is Interpretation.Command -> if (heard.confidence < SURE || heard.match == MatchKind.FUZZY) null else order(heard)
        else -> null
    }

    private fun order(heard: Interpretation.Command): OtherWords.Reading? = when (heard.commandId) {
        "control.cancel" -> OtherWords.Reading.stop()
        "app.open" -> (heard.parameters["app"] as? Parameter.Text)?.let { OtherWords.Reading.order("abre o ${it.value}") }
        else -> ORDERS[heard.commandId]?.let(OtherWords.Reading::order)
    }

    private companion object {
        val SURE = InstantConfig().highConfidence
        val ORDERS = mapOf(
            "media.next" to "próxima música", "media.previous" to "música anterior",
            "media.pause" to "pausa a música", "media.play" to "toca uma música",
            "volume.up" to "aumenta o volume", "volume.down" to "diminui o volume", "volume.mute" to "silencia o som",
            "light.on" to "liga a lanterna", "light.off" to "desliga a lanterna",
            "panel.settings" to "abre as configurações do celular", "panel.wifi" to "abre as configurações de wifi",
            "panel.bluetooth" to "abre as configurações de bluetooth",
        )
    }
}
