package com.elonext.poco.voice.command

import com.elonext.poco.instant.contracts.Action
import com.elonext.poco.instant.contracts.ActionReason
import com.elonext.poco.instant.contracts.ActionResult
import com.elonext.poco.instant.contracts.ActionState
import com.elonext.poco.instant.contracts.VolumeChange
import com.elonext.poco.voice.FREE_FIRE
import com.elonext.poco.voice.FREE_FIRE_MAX
import com.elonext.poco.voice.Phone
import com.elonext.poco.voice.WHATSAPP
import com.elonext.poco.voice.contracts.Transcript
import com.elonext.poco.voice.language.SpokenLanguage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandRouterTest {
    private var turn = 0
    private fun Phone.router() = VoiceCommandRouter(instant, SpokenLanguage())
    private suspend fun VoiceCommandRouter.hear(text: String, confidence: Float? = 0.95f, vararg others: String) = route(Transcript(text, confidence, others.toList()), "t${turn++}")

    @Test fun `os nove comandos obrigatorios chegam a acao certa`() = runTest {
        val phone = Phone()
        val router = phone.router()
        val expected = listOf<Pair<String, (Action) -> Boolean>>(
            "Abre o Zap." to { it is Action.OpenApp && it.app == WHATSAPP }, "Abre o FF." to { it is Action.OpenApp && it.app == FREE_FIRE },
            "Abre o WhatsApp." to { it is Action.OpenApp && it.app == WHATSAPP }, "Abre o Free Fire." to { it is Action.OpenApp && it.app == FREE_FIRE },
            "Abaixa o volume." to { it is Action.Volume && (it.change as VolumeChange.Step).levels < 0 }, "Aumenta o volume." to { it is Action.Volume && (it.change as VolumeChange.Step).levels > 0 },
            "Liga a lanterna." to { it == Action.Flashlight(true) }, "Desliga a lanterna." to { it == Action.Flashlight(false) },
        )
        for ((text, right) in expected) {
            phone.executor.done.clear()
            val outcome = router.hear(text)
            assertTrue("$text: $outcome", outcome is VoiceOutcome.Understood && outcome.done)
            assertTrue("$text: ${phone.executor.done}", right(phone.executor.done.single()))
            phone.clock.advance(5_000)
        }
        val time = router.hear("Que horas são?") as VoiceOutcome.Understood
        assertEquals("util.time", time.commandId)
        assertTrue(time.response, time.response.isNotBlank())
    }

    /** JARVIS: FF era descartado porque o modelo desconhecia a palavra. */
    @Test fun `grafias reais de FF abrem o Free Fire`() = runTest {
        val phone = Phone()
        val router = phone.router()
        for (heard in listOf("Abra o F", "Abre o EF", "Abra o IFF", "Abreofef", "Abra o efe efe", "Tabora abriu o FF")) {
            phone.executor.done.clear()
            val outcome = router.hear(heard)
            assertEquals("$heard: $outcome", listOf(Action.OpenApp(FREE_FIRE)), phone.executor.done.toList())
            phone.clock.advance(5_000)
        }
    }

    @Test fun `negacao nao executa nada e e entendida`() = runTest {
        val phone = Phone()
        val router = phone.router()
        for (text in listOf("Não abre o zap", "Não abra o WhatsApp", "não liga a lanterna")) assertEquals(text, VoiceReason.NEGATED, (router.hear(text) as VoiceOutcome.Understood).reason)
        val doubt = router.hear("Abre o zap", 0.95f, "Não abre o zap")
        assertTrue("hipótese negada freia: $doubt", doubt !is VoiceOutcome.Understood || !doubt.done)
        assertTrue(phone.executor.done.isEmpty())
    }

    @Test fun `hipoteses tardias e excesso de alternativas nao autorizam acao`() = runTest {
        for (n in listOf(8, 20)) {
            val phone = Phone()
            val others = List(n) { "abre o zap" } + "não abre o zap"
            phone.router().hear("abre o zap", 0.95f, *others.toTypedArray())
            assertTrue(phone.executor.done.isEmpty())
        }
    }

    @Test fun `iluminacao domestica nao e a lanterna`() = runTest {
        for (text in listOf("Ligar luzes.", "Apague as luzes.", "Acenda as luzes")) {
            val phone = Phone()
            assertTrue(phone.router().hear(text) is VoiceOutcome.NotRecognized)
            assertTrue(phone.executor.done.isEmpty())
        }
    }

    @Test fun `nomes separados pelo reconhecedor chegam ao app certo`() = runTest {
        for ((text, app) in listOf("abre z ap" to WHATSAPP, "abre what s app" to WHATSAPP, "abre f f" to FREE_FIRE, "abre free fi re" to FREE_FIRE)) {
            val phone = Phone()
            phone.router().hear(text)
            assertEquals(text, listOf(Action.OpenApp(app)), phone.executor.done.toList())
        }
    }

    @Test fun `os quatro resultados sao distintos e tem motivo`() = runTest {
        val phone = Phone(WHATSAPP, FREE_FIRE, FREE_FIRE_MAX)
        val router = phone.router()
        assertTrue(router.hear("abre o zap") is VoiceOutcome.Understood)
        val several = router.hear("abre o FF") as VoiceOutcome.Ambiguous
        assertEquals(VoiceReason.SEVERAL_MEANINGS, several.reason)
        assertTrue(several.options.size == 2)
        assertEquals(VoiceReason.NOT_A_COMMAND, (router.hear("a grama do vizinho cresceu") as VoiceOutcome.NotRecognized).reason)
        router.cancel()
        assertEquals(VoiceReason.NO_WORDS, (router.hear("...") as VoiceOutcome.NotRecognized).reason)
        assertEquals(VoiceReason.RESOURCE, (router.hear("abre o Spotify") as VoiceOutcome.Unavailable).reason)
        phone.executor.answer = { ActionResult(ActionState.UNAVAILABLE, ActionReason.NO_HARDWARE) }
        assertEquals(VoiceReason.RESOURCE, (router.hear("liga a lanterna") as VoiceOutcome.Unavailable).reason)
        assertTrue("toda resposta sem ação explica", listOf(several.response).all { it.isNotBlank() })
    }

    @Test fun `mesma duvida nao e perguntada duas vezes seguidas`() = runTest {
        val phone = Phone(FREE_FIRE, FREE_FIRE_MAX)
        val router = phone.router()
        assertTrue(router.hear("abre o FF") is VoiceOutcome.Ambiguous)
        phone.clock.advance(5_000)
        assertEquals(VoiceReason.STILL_UNCLEAR, (router.hear("abre o FF") as VoiceOutcome.NotRecognized).reason)
        phone.clock.advance(5_000)
        assertTrue("depois da orientação pode perguntar de novo", router.hear("abre o FF") is VoiceOutcome.Ambiguous)
    }

    @Test fun `recusa local invalida confirmacao pendente`() = runTest {
        val phone = Phone()
        val router = phone.router()
        val ask = router.hear("abre o zap", 0.55f) as VoiceOutcome.Ambiguous
        router.hear("ligar luzes")
        router.confirm(ask.confirmation!!, true)
        assertTrue(phone.executor.done.isEmpty())
    }

    @Test fun `certeza baixa nao age e media pergunta`() = runTest {
        val phone = Phone()
        val router = phone.router()
        assertEquals(VoiceReason.LOW_CONFIDENCE, (router.hear("abre o zap", 0.2f) as VoiceOutcome.NotRecognized).reason)
        phone.clock.advance(5_000)
        val ask = router.hear("abre o zap", 0.55f) as VoiceOutcome.Ambiguous
        assertTrue(phone.executor.done.isEmpty())
        assertNotNull(ask.confirmation)
        assertTrue((router.confirm(ask.confirmation!!, true) as VoiceOutcome.Understood).done)
        assertEquals(1, phone.executor.done.size)
    }

    @Test fun `mesmo turno nunca executa duas vezes`() = runTest {
        val phone = Phone()
        val router = phone.router()
        router.route(Transcript("liga a lanterna", 0.95f), "x")
        assertEquals(VoiceReason.REPEATED, (router.route(Transcript("liga a lanterna", 0.95f), "x") as VoiceOutcome.Understood).reason)
        assertEquals(1, phone.executor.done.size)
    }

    @Test fun `acao sensivel sempre pede confirmacao`() = runTest {
        val phone = Phone()
        val outcome = phone.router().hear("manda mensagem para a Maria dizendo oi")
        assertTrue("$outcome", outcome !is VoiceOutcome.Understood || !outcome.done)
        assertTrue(phone.executor.done.isEmpty())
    }
}
