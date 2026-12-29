package tech.elonext.ai.app

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.elonext.ai.diagnostics.PhoneTrial
import tech.elonext.ai.diagnostics.PhoneTrial.Item
import tech.elonext.ai.diagnostics.PhoneTrial.Verdict

/** "Testar neste celular" sem microfone nem voz: chega ao fim, não aprova nada e o que sobra é um texto sem dado pessoal. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w393dp-h851dp-xhdpi")
class PhoneTestTest {
    private fun settle(ms: Long = 900) = repeat(4) { Thread.sleep(40); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms / 4)) }

    @Test fun `sem escuta termina sem aprovar nada e o resultado fica guardado`() {
        val app = RuntimeEnvironment.getApplication()
        app.applicationInfo.nativeLibraryDir = app.cacheDir.path
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        val core = Core.get(app)
        core.prefs.edit().putBoolean("setup_done", true).remove("teste_celular").commit()
        core.ai.setPersonality(tech.elonext.ai.context.Personality().apply { ownerTreatment = "Fulana de Teste" })
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.show(PhoneTest.SCREEN); settle()
        assertFalse("nada aberto antes do toque", core.voice().listening())
        tap(a, "Começar"); settle()
        settle(27_000)
        a.show(PhoneTest.SCREEN); settle()   // sem as partes de voz, "ativar" leva à configuração; a pessoa volta
        assertTrue("${texts(a.window.decorView)}", texts(a.window.decorView).contains("A escuta não ligou."))
        tap(a, "Terminar"); repeat(3) { settle() }
        val kept = PhoneTrial.of(core.prefs.getString("teste_celular", null))!!
        assertEquals(0, kept.count(Verdict.PASSED) - kept.lines().count { it.item == Item.MEMORY && it.verdict == Verdict.PASSED })
        assertEquals(Verdict.FAILED, kept.lines()[Item.LISTENING.ordinal].verdict)
        assertEquals(Verdict.NOT_TESTED, kept.lines()[Item.SCREEN_OFF.ordinal].verdict)
        tap(a, "Copiar"); settle()
        val text = app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(text, text.contains("Ligar a escuta: não passou") && text.contains("Com a tela apagada: não testado"))
        assertFalse(text, text.contains("Fulana") || Regex("\\d{7,}").containsMatchIn(text))
        core.ai.setPersonality(tech.elonext.ai.context.Personality())
        core.prefs.edit().remove("teste_celular").commit()
    }

    private fun tap(a: MainActivity, name: String) { val v = find(a.window.decorView, name); assertTrue("falta $name em ${texts(a.window.decorView)}", v != null); v!!.performClick() }

    private fun find(v: View, name: String): View? = when {
        v.visibility != View.VISIBLE -> null
        v is TextView && v.isClickable && v.text.toString() == name -> v
        v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it), name) }
        else -> null
    }

    private fun texts(v: View): List<String> = when {
        v.visibility != View.VISIBLE -> emptyList()
        v is TextView -> listOf(v.text.toString()).filter { it.isNotBlank() }
        v is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }
}
