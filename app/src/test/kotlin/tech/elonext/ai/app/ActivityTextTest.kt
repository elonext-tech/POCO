package tech.elonext.ai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ActivityTextTest {
    @Test fun `o que interessa a quem usa fica em palavras simples`() {
        assertEquals("Alarme às 7h (concluído)", ActivityText.say("device", "alarme às 7h (COMPLETED)"))
        assertEquals("Abrir mapa (não concluído)", ActivityText.say("device", "abrir mapa (FAILED)"))
        assertEquals("Memória apagada", ActivityText.say("memory", "memória #12 apagada pela interface"))
        assertEquals("Versão 1.2 conferida e entregue ao Android", ActivityText.say("update", "versão 1.2 conferida (SHA-256 0123456789ab) e entregue ao Android"))
        assertEquals("Aplicativo autorizado", ActivityText.say("bridge.approve", "tech.exemplo memory.read"))
    }

    @Test fun `o registro interno nao aparece`() {
        for (kind in listOf("governor", "guardian", "index", "voice", "models", "central", "answer", "bridge.migrate")) assertNull(kind, ActivityText.say(kind, "onTrimMemory 15"))
        assertNull(ActivityText.say("memory", ""))
    }
}
