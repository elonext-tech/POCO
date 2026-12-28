package tech.elonext.ai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tech.elonext.ai.agent.DeviceCommands
import tech.elonext.ai.core.Intelligence
import tech.elonext.ai.core.Request
import tech.elonext.ai.core.Response
import java.time.ZoneId

/** Os comandos mínimos do proprietário, do texto reconhecido até o pedido ao Android, com o banco de verdade do aplicativo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class MinimumCommandsTest {
    private val ran = mutableListOf<String>()
    private var now = 1_800_000_000_000L
    private val file = java.io.File(RuntimeEnvironment.getApplication().cacheDir, "minimos.db")

    private fun open() = Intelligence(AndroidDb(file), { now }, { ZoneId.of("America/Sao_Paulo") }).apply {
        setOtherWords(InstantWords())
        setDeviceExecutor(object : DeviceCommands.Executor {
            override fun launchableApps() = mapOf("Free Fire" to "com.dts.freefireth", "WhatsApp" to "com.whatsapp", "Instagram" to "com.instagram.android")
            override fun execute(c: DeviceCommands.Command, pkg: String?): DeviceCommands.Result {
                ran += c.kind.name + (pkg?.let { ":$it" } ?: "")
                return DeviceCommands.Result(true, "Feito.")
            }
        })
    }

    private fun Intelligence.say(text: String): Response { now += 5_000; return handle(Request.text(text), null) }

    @Test fun `abre os aplicativos pelo apelido`() {
        val ai = open()
        for (s in listOf("IT, abre FF", "Abre Free Fire", "Abre o Zap", "Abre WhatsApp", "abre o IG")) ai.say(s)
        assertEquals(listOf("OPEN_APP:com.dts.freefireth", "OPEN_APP:com.dts.freefireth", "OPEN_APP:com.whatsapp", "OPEN_APP:com.whatsapp", "OPEN_APP:com.instagram.android"), ran)
    }

    @Test fun `ligar para um contato pergunta antes`() {
        val ai = open()
        assertEquals(Response.Route.CLARIFY, ai.say("Liga para o João").route)
        assertTrue(ran.isEmpty())
        ai.say("Cancela")
        ai.say("confirmo")
        assertTrue("$ran", ran.isEmpty())
    }

    @Test fun `lembra disso amanha guarda o que foi dito`() {
        val ai = open()
        ai.say("preciso pagar a conta de luz")
        val r = ai.say("Me lembra disso amanhã")
        assertTrue(r.text, r.text.contains("luz"))
        assertEquals(1, ai.reminders.pending().size)
    }

    @Test fun `repete cancela para e fala mais baixo`() {
        val ai = open()
        assertTrue(ai.say("Repete").text.contains("Ainda não falei"))
        val sum = ai.say("quanto é 12 vezes 12").text
        assertTrue(sum, sum.contains("144"))
        assertEquals(sum, ai.say("Repete").text)
        assertEquals("cancel", ai.say("Para").intent)
        assertEquals("cancel", ai.say("Cancela").intent)
        ai.say("Fala mais baixo")
        assertEquals(listOf("VOLUME"), ran)
    }

    @Test fun `continua de onde paramos lembra o ultimo pedido depois de reabrir`() {
        open().say("quanto é 12 vezes 12")
        now += 86_400_000
        val r = open().say("Continua de onde paramos")
        assertTrue(r.text, r.text.contains("12 vezes 12"))
    }

    @Test fun `negado nao executa`() {
        val r = open().say("Não abre o zap")
        assertEquals("Tudo bem, não vou fazer isso.", r.text)
        assertTrue(ran.isEmpty())
    }
}
