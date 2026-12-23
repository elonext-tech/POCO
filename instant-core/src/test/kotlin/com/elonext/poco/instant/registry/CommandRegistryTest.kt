package com.elonext.poco.instant.registry

import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.CommandPack
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.ParameterSpec
import com.elonext.poco.instant.contracts.ParameterType
import com.elonext.poco.instant.contracts.RiskLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandRegistryTest {
    private val registry = CommandRegistry.bundled()
    private fun command(id: String = "novo.teste", phrase: String = "frase nova", executor: ExecutorKind = ExecutorKind.CONTROL, risk: RiskLevel = RiskLevel.SIMPLE) =
        CommandDefinition(id = id, phrases = listOf(phrase), executor = executor, risk = risk)
    private fun refused(pack: CommandPack) = assertThrows(IllegalArgumentException::class.java) { registry.with(pack) }

    @Test fun `todos os identificadores do contrato existem`() {
        val ids = ("app.open panel.settings panel.camera panel.wifi panel.bluetooth panel.alarms panel.sound panel.display panel.battery light.on light.off volume.up volume.down volume.set volume.mute volume.unmute " +
            "media.play media.pause media.next media.previous timer.set alarm.set phone.dial link.youtube_search link.maps_search link.store_search message.send util.time util.date util.calc util.convert util.days_until " +
            "util.days_between control.cancel context.repeat context.more context.less context.other pay.transfer data.delete app.uninstall app.buy system.unlock system.password system.shell system.disable_protection").split(' ')
        assertEquals(ids.toSet(), registry.commands.map { it.id }.toSet())
    }

    @Test fun `risco e permissões seguem o contrato`() {
        assertEquals(setOf("timer.set", "alarm.set"), registry.commands.filter { it.permissions.isNotEmpty() }.map { it.id }.toSet())
        registry.commands.filter { it.executor == ExecutorKind.NONE || it.executor == ExecutorKind.MESSAGE }.forEach {
            assertTrue(it.id, it.risk != RiskLevel.SIMPLE)
            assertNotNull(it.id, it.responses["confirm"])
        }
    }

    @Test fun `pacote externo acrescenta comando`() {
        val more = registry.with(CommandPack(1, mapOf("novos" to listOf("novidade")), listOf(command(phrase = "<novos> agora"))))
        assertNotNull(more["novo.teste"])
        assertEquals(null, registry["novo.teste"])
    }

    @Test fun `pacote simples não captura frase nem palavra protegida`() {
        val text = listOf(ParameterSpec("x", ParameterType.TEXT))
        fun pack(phrase: String, words: Map<String, List<String>> = emptyMap(), risk: RiskLevel = RiskLevel.SIMPLE) = CommandPack(1, words, listOf(
            CommandDefinition("novo.teste", listOf(phrase), text, risk = risk, executor = ExecutorKind.CONTROL),
        ))
        listOf("faz pix para {x}", "faz um pix para {x}", "apaga tudo", "limpa todos os {x}", "manda {x} para {x}", "mostra senha {x}", "<abrir> senha").forEach { refused(pack(it)) }
        refused(pack("<fazer> {x}", mapOf("fazer" to listOf("cozinha", "faz pix"))))
        refused(pack("<limpar> tudo", mapOf("limpar" to listOf("arruma", "apaga"))))
        listOf("passa cafe {x}", "procura {x} no trem", "abre janela {x}").forEach { assertNotNull(registry.with(pack(it))["novo.teste"]) }
        assertNotNull(registry.with(pack("faz pix para {x}", risk = RiskLevel.SENSITIVE))["novo.teste"])
    }

    @Test fun `link de mensagem nunca é simples`() {
        fun pack(risk: RiskLevel) = CommandPack(1, commands = listOf(command(phrase = "recadinho novo", executor = ExecutorKind.LINK, risk = risk).copy(arguments = mapOf("target" to "whatsapp_message"))))
        refused(pack(RiskLevel.SIMPLE))
        assertNotNull(registry.with(pack(RiskLevel.SENSITIVE))["novo.teste"])
    }

    @Test fun `resposta de pedido entregue não afirma efeito`() {
        fun said(id: String) = registry[id]!!.responses["dispatched"]
        assertEquals("Pedi ao relógio um temporizador de {duration}.", said("timer.set"))
        assertEquals("Pedi ao relógio um alarme para {time}.", said("alarm.set"))
        assertEquals("Mandei tocar.", said("media.play"))
        assertEquals("Abri a mensagem para você conferir e enviar.", said("message.send"))
    }

    @Test fun `pacote inválido é recusado com motivo`() {
        val messages = listOf(
            CommandPack(2, commands = listOf(command())), CommandPack(1, commands = listOf(command("app.open"))), CommandPack(1, commands = listOf(command(), command())),
            CommandPack(1, commands = listOf(command(phrase = "<fantasma>"))), CommandPack(1, commands = listOf(command(phrase = "vai {x}"))), CommandPack(1, commands = listOf(command(phrase = "vai *"))),
            CommandPack(1, commands = listOf(command(phrase = "* "))), CommandPack(1, commands = listOf(command(phrase = "É isso"))), CommandPack(1, commands = listOf(command(executor = ExecutorKind.NONE))),
            CommandPack(1, commands = listOf(command(executor = ExecutorKind.MESSAGE))), CommandPack(1, mapOf("abrir" to listOf("fecha")), listOf(command())), CommandPack(1, commands = listOf(command(phrase = "pausa"))),
        ).map { refused(it).message.orEmpty() }
        assertTrue(messages.toString(), messages.all { it.length > 10 })
        listOf("", "{}", "[]", """{"version":1,"commands":[]}""").forEach { assertThrows(IllegalArgumentException::class.java) { CommandRegistry.parse(it) } }
    }
}
