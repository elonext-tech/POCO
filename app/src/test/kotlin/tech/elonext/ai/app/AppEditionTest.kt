package tech.elonext.ai.app

import android.app.Application
import android.view.View
import android.view.ViewGroup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.elonext.ai.design.Navigation

/** What is only for testing stays out of the official edition, and what the person uses stays in both. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h851dp-xhdpi")
class AppEditionTest {
    private val running = AppEdition.id

    @After fun restore() { AppEdition.id = running }

    @Test fun `o identificador do aplicativo decide a edicao`() {
        assertTrue(AppEdition.isTest("tech.elonext.ai.homologacao"))
        for (id in listOf("tech.elonext.ai", "tech.elonext.ai.homologacao.outro", "", null)) assertFalse("$id", AppEdition.isTest(id))
        assertTrue(AppEdition.isOfficial("tech.elonext.ai"))
        assertFalse(AppEdition.isOfficial("tech.elonext.ai.homologacao"))
        assertEquals("o build de teste e o de homologação", BuildConfig.APPLICATION_ID.endsWith(".homologacao"), AppEdition.isTest(running))
    }

    @Test fun `a edicao oficial nao mostra ferramentas de teste`() {
        val official = screens("tech.elonext.ai")
        val test = screens("tech.elonext.ai.homologacao")
        val technical = mapOf("Voz" to "Teste de voz", "Diagnóstico" to "Dados técnicos", "Desempenho" to "Aceleração", "Integrações" to "Certificado deste app",
            Navigation.ABOUT to "Código da versão", Navigation.HELP to "Divisão do trabalho", "Execuções" to "Tempo de resposta (últimos 30 dias)")
        for ((screen, name) in technical) {
            assertTrue("$screen de teste sem $name", test.getValue(screen).any { it.contains(name) })
            assertFalse("$screen oficial com $name", official.getValue(screen).any { it.contains(name) })
        }
        for (all in listOf(official, test)) {   // useful to the person: both
            assertTrue(all.getValue("Diagnóstico").contains("Enviar diagnóstico"))
            assertTrue(all.getValue("Voz").any { it.contains("O que ouvi por último") })
        }
        val jargon = Regex("Parakeet|Whisper|Qwen|ONNX|\\bLLM\\b|SHA-256|\\bOCR\\b|dBFS|Keystore|AES-|embedding|vetores|prefill|\\bRAM\\b|\\bAPK\\b|homologa|Claude|ChatGPT|[Aa]gentes?\\b|\\bplugin", RegexOption.IGNORE_CASE)
        for ((screen, words) in official) for (w in words) assertNull("$screen: $w", jargon.find(w.replace(BuildConfig.VERSION_NAME, "")))
    }

    @Test fun `o numero da versao so aparece em Sobre`() {
        for ((screen, words) in screens("tech.elonext.ai"))
            assertEquals("$screen: $words", screen == Navigation.ABOUT, words.any { it.contains(BuildConfig.VERSION_NAME) })
    }

    @Test fun `a tela interna nao abre pelo nome na edicao oficial`() {
        val words = screens("tech.elonext.ai", listOf("Agentes")).values.single()
        assertTrue("$words", words.contains("Sobre o ELONEXT"))
    }

    private fun screens(edition: String, names: List<String> = Navigation.screens() + Navigation.SETUP): Map<String, List<String>> {
        AppEdition.id = edition
        val app = RuntimeEnvironment.getApplication()
        app.applicationInfo.nativeLibraryDir = app.cacheDir.path
        Core.get(app).prefs.edit().putBoolean("setup_done", true).commit()
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = c.get()
        val out = LinkedHashMap<String, List<String>>()
        for (s in names.distinct()) {
            a.show(s)
            repeat(4) { Thread.sleep(30); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)) }
            out[s] = texts(a.window.decorView)
        }
        c.pause().stop().destroy()
        return out
    }

    private fun texts(v: View): List<String> = when {
        v.visibility != View.VISIBLE -> emptyList()
        v is android.widget.TextView -> listOfNotNull(v.text?.toString(), v.hint?.toString()).filter { it.isNotBlank() }
        v is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }
}
