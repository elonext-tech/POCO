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
import org.robolectric.util.ReflectionHelpers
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
        PhoneTest.live = null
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

    private fun open(): Pair<Core, MainActivity> {
        val app = RuntimeEnvironment.getApplication()
        app.applicationInfo.nativeLibraryDir = app.cacheDir.path
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        PhoneTest.live = null
        val core = Core.get(app)
        core.prefs.edit().clear().putBoolean("setup_done", true).commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.show(PhoneTest.SCREEN); settle()
        return core to a
    }

    private fun ask(live: PhoneTest, sound: () -> Unit) {
        live.ears.onUser("que horas são"); settle(100); sound()
        live.ears.onAnswer(tech.elonext.ai.core.Response("1", tech.elonext.ai.core.Response.Route.TOOL, "São dez horas.", "time", 1.0, emptyList(), emptyList(), null, null, 5, null)); repeat(12) { settle(1000) }
    }

    @Test fun `ouvir a resposta so passa com pedido atendido e som tocado`() {
        for ((som, veredito) in listOf(false to Verdict.NOT_TESTED, true to Verdict.PASSED)) {
            val (core, a) = open()
            tap(a, "Começar"); a.show(PhoneTest.SCREEN); val live = PhoneTest.live!!
            live.go(PhoneTest.Step.HOUR); ElxApp.visible = true
            ask(live) { if (som) live.ears.onState("falando") }
            live.go(PhoneTest.Step.HEARD); settle(); a.show(PhoneTest.SCREEN); settle(200); tap(a, "Sim"); settle(200)
            ElxApp.visible = false
            val kept = PhoneTrial.of(core.prefs.getString("teste_celular", null))!!
            assertEquals("${kept.lines().map { it.item.name + " " + it.why }}", Verdict.PASSED, kept.lines()[Item.CALL.ordinal].verdict)
            assertEquals("som $som", veredito, kept.lines()[Item.HEARD.ordinal].verdict)
        }
    }

    @Test fun `sair do teste devolve a escuta como estava`() {
        for (dono in listOf(false, true)) {
            val (core, a) = open()
            core.prefs.edit().putBoolean(VoiceService.WANTED, dono).commit()
            tap(a, "Começar"); a.show(PhoneTest.SCREEN); settle(200)
            PhoneTest.live!!.go(PhoneTest.Step.HOUR); core.prefs.edit().putBoolean(VoiceService.WANTED, true).commit()   // como o serviço faz
            settle(1500); assertTrue(core.prefs.getBoolean(VoiceService.WANTED, false))
            a.show("Ajustes"); settle(2000)
            assertEquals(dono, core.prefs.getBoolean(VoiceService.WANTED, false)); assertFalse(core.prefs.contains(PhoneTest.BORROWED))
            a.show(PhoneTest.SCREEN); settle(); assertTrue(texts(a.window.decorView).any { it.startsWith("Você saiu do teste") })
        }
    }

    @Test fun `processo encerrado no meio devolve a escuta e terminar depois nao desliga a do dono`() {
        for (dono in listOf(false, true)) {
            val (core, a) = open()
            core.prefs.edit().putBoolean(VoiceService.WANTED, dono).commit()
            tap(a, "Começar"); a.show(PhoneTest.SCREEN); settle(200)
            PhoneTest.live!!.go(PhoneTest.Step.HOUR); core.prefs.edit().putBoolean(VoiceService.WANTED, true).commit()
            // O Core sobrevive entre os testes com as preferências do aplicativo anterior; o processo novo tem de ler as mesmas.
            val base = object : android.content.ContextWrapper(RuntimeEnvironment.getApplication()) { override fun getSharedPreferences(n: String, m: Int) = core.prefs }
            PhoneTest.live = null; ElxApp().apply { ReflectionHelpers.callInstanceMethod<Void>(this, "attachBaseContext", ReflectionHelpers.ClassParameter.from(android.content.Context::class.java, base)) }.onCreate()
            assertEquals(dono, core.prefs.getBoolean(VoiceService.WANTED, false))
            a.show(PhoneTest.SCREEN); settle(); tap(a, "Terminar"); repeat(3) { settle() }
            assertEquals("depois de terminar", dono, core.prefs.getBoolean(VoiceService.WANTED, false))
        }
    }

    private fun voice(core: Core, name: String, v: Any) = VoiceStack::class.java.getDeclaredField(name).apply { isAccessible = true }.set(core.voice(), v)
    private val PAUSED = tech.elonext.ai.governor.BackgroundEngine.PauseReason.OWNER

    /** A escuta aberta e pausada pelo dono, como o serviço deixa. */
    private fun paused(core: Core) {
        voice(core, "handsFree", true); core.prefs.edit().putBoolean(VoiceService.WANTED, true).commit()
        val s = core.background; s.to(tech.elonext.ai.governor.BackgroundEngine.State.STARTING, "t"); s.to(tech.elonext.ai.governor.BackgroundEngine.State.IDLE, "t"); s.pause(PAUSED)
        assertTrue(core.voice().pausedByOwner())
    }
    private fun off(core: Core) { voice(core, "handsFree", false); core.background.resume(PAUSED); core.voice().stop() }

    @Test fun `escuta pausada pelo dono volta pausada ao sair, ao terminar e depois de o processo morrer`() {
        for (saida in listOf("sair", "terminar", "morrer")) {
            val (core, a) = open()
            try {
                paused(core)
                tap(a, "Começar"); a.show(PhoneTest.SCREEN); settle(200)
                core.background.resume(PAUSED); PhoneTest.live!!.go(PhoneTest.Step.HOUR); settle(200)
                assertFalse(core.voice().pausedByOwner())
                when (saida) {
                    "sair" -> { a.show("Ajustes"); settle(2000) }
                    "terminar" -> { val m = PhoneTest::class.java.getDeclaredMethod("finish"); m.isAccessible = true; m.invoke(PhoneTest.live); settle(1000) }
                    else -> { PhoneTest.live = null; PhoneTest.opened(core, true); settle(1000) }   // a escuta voltou sozinha no processo novo
                }
                assertTrue(saida, core.voice().pausedByOwner()); assertTrue(saida, core.prefs.getBoolean(VoiceService.WANTED, false)); assertFalse(saida, core.prefs.contains(PhoneTest.BORROWED))
            } finally { PhoneTest.live = null; off(core) }
        }
    }

    @Test fun `sair e terminar minutos depois nao aprova continuar ligado`() {
        val (core, a) = open()
        tap(a, "Começar"); a.show(PhoneTest.SCREEN); settle(200)
        PhoneTest.live!!.go(PhoneTest.Step.HOUR); a.show("Ajustes"); settle(2000)
        val f = PhoneTest::class.java.getDeclaredField("trial").apply { isAccessible = true }
        val t = f.get(PhoneTest.live) as PhoneTrial
        t.listening(true)
        PhoneTrial::class.java.getDeclaredField("began").apply { isAccessible = true }.set(t, System.currentTimeMillis() - 600_000)
        a.show(PhoneTest.SCREEN); settle(200); tap(a, "Terminar"); repeat(3) { settle() }
        assertEquals(Verdict.NOT_TESTED, PhoneTrial.of(core.prefs.getString("teste_celular", null))!!.lines()[Item.ALIVE.ordinal].verdict)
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
