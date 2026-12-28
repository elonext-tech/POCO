package tech.elonext.ai.app

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import tech.elonext.ai.core.Intelligence
import tech.elonext.ai.core.Request
import java.text.Normalizer
import java.time.ZoneId

/** As frases do teste automático no celular recebem as respostas que ele espera: um erro do roteiro não pode virar defeito do app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class AutomaticScriptTest {
    private fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}"), "").lowercase()

    @Test fun `as frases do roteiro automatico casam com as respostas`() {
        val app = RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.os.BatteryManager::class.java))
            .setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY, 80)
        var now = 1_800_000_000_000L
        val ai = Intelligence(AndroidDb(java.io.File(app.cacheDir, "roteiro.db")), { now }, { ZoneId.of("America/Sao_Paulo") }).apply {
            setOtherWords(InstantWords()); setDeviceExecutor(AndroidDevice(app))
        }
        // como no aplicativo: um tema do acervo não pode responder no lugar do celular
        tech.elonext.ai.knowledge.packs.EssentialPack.install(java.io.File(app.cacheDir, "essencial"), { AndroidDb(it) }, ai.packs)
        val script = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.map { java.io.File(it, "tools/homologation/automatico/auto.ps1") }.first { it.isFile }.readText()
        val steps = Regex("""Test-Reply "([^"]+)" "[^"]*" "([^"]+)" (?:"([^"]*)"|(\${'$'}\w+))|(?<!function )\bAsk "([^"]+)"(?! \d+ -SemLer)""").findAll(script)
        val wrong = mutableListOf<String>()
        var seen = 0
        var said = ""
        for (m in steps) {
            val id = m.groupValues[1]
            val text = m.groupValues[2].ifEmpty { m.groupValues[5] }.replace("\$num", "1")
            if (text == "confirmo" && !plain(said).contains("confirm")) continue   // o roteiro só confirma quando o app pergunta
            now += 20_000
            said = ai.handle(Request.text(text), null).text
            println("$id | $text | $said")
            val wanted = m.groupValues[3]
            if (id.isEmpty() || wanted.isEmpty() || wanted.contains("$")) continue
            seen++
            if (!Regex(wanted).containsMatchIn(plain(said))) wrong += "$id: $text -> $said"
        }
        assertTrue("poucas frases lidas: $seen", seen >= 50)
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }
}
