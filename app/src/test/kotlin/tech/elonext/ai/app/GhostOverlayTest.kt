package tech.elonext.ai.app

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import org.junit.Assert.*
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import tech.elonext.ai.core.Response
import tech.elonext.ai.design.GhostClip
import tech.elonext.ai.design.GhostState
import java.time.Duration

/** A cápsula sobre outros aplicativos: só com permissão, pequena, com um único lugar na tela e sem abrir painel sozinha. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 36], application = Application::class)
class GhostOverlayTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val touched = mutableListOf<String>()
    private val over by lazy { GhostOverlay(app, object : GhostOverlay.Touch {
        override fun tap(s: GhostState) { touched += s.name }
        override fun answer(word: String) { touched += word }
    }) }
    private fun windows(): List<View> = (Shadow.extract(app.getSystemService(WindowManager::class.java)) as ShadowWindowManagerImpl).views
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    /** As folhas ainda sendo lidas terminam aqui: o próximo teste começa com outra fila e nunca saberia delas. */
    @After fun clean() {
        for (c in GhostClip.values()) for (i in 0 until 500) { if (GhostFrames.ready(app, c) { }) break; Thread.sleep(5); shadowOf(Looper.getMainLooper()).idle() }
        GhostOverlay.stopDemonstration(); over.hide()
    }

    @Test fun offWithoutThePermissionAndWithTheOwnersSwitch() {
        ShadowSettings.setCanDrawOverlays(false); assertFalse(GhostOverlay.on(app))
        ShadowSettings.setCanDrawOverlays(true); assertTrue(GhostOverlay.on(app))
        Core.get(app).prefs.edit().putBoolean(GhostOverlay.PREF, false).commit(); assertFalse(GhostOverlay.on(app))
        Core.get(app).prefs.edit().remove(GhostOverlay.PREF).commit()
    }

    @Test fun oneSmallWindowBelowTheStatusBarForEveryState() {
        ShadowSettings.setCanDrawOverlays(true)
        val wide = mutableSetOf<Int>()
        for (s in GhostState.values()) {
            over.show(s); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            assertEquals(s.name, 1, windows().size)
            val lp = windows()[0].layoutParams as WindowManager.LayoutParams
            assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, lp.type)
            assertEquals("não pode ocupar a barra de status", 0, lp.flags and (WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS))
            assertTrue("não rouba o teclado", lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            val pill = all(windows()[0]).filterIsInstance<GhostPill>().single()
            pill.measure(0, 0); wide += pill.measuredWidth
            assertTrue(s.name, pill.measuredWidth / app.resources.displayMetrics.density <= 90)
            assertTrue(s.name, pill.contentDescription.startsWith("GHOST ONE"))
            assertTrue("nenhum painel sozinho em " + s, all(windows()[0]).none { it is Button })
        }
        assertEquals("janela que muda de largura desliza na tela", 1, wide.size)
        over.show(null); assertEquals(0, windows().size)
    }

    @Test fun growsOnlyForAQuestionAndAnswersOnce() {
        ShadowSettings.setCanDrawOverlays(true)
        over.show(GhostState.CONFIRM); over.ask("Apagar o alarme das 7h?")
        assertEquals(2, windows().size)
        assertTrue("a pergunta fica abaixo da cápsula", (windows()[1].layoutParams as WindowManager.LayoutParams).y > (windows()[0].layoutParams as WindowManager.LayoutParams).y)
        all(windows()[1]).filterIsInstance<Button>().first { it.text == "Confirmar" }.performClick()
        assertEquals(listOf("confirmo"), touched)
        over.show(GhostState.THINKING)
        assertEquals(1, windows().size); assertTrue(all(windows()[0]).none { it is Button })
        all(windows()[0]).filterIsInstance<GhostPill>().single().performClick()
        assertEquals("THINKING", touched.last())
    }

    private fun answer(text: String, intent: String = "day", route: Response.Route = Response.Route.TOOL) = Response("1", route, text, intent, 1.0, null, null, null, null, 0, null)
    private val news = "• Governo anuncia plano para a Amazônia e o Cerrado (Agência Brasil, hoje às 06:10)\n• Conferência do clima termina com acordo global (Agência Brasil e ONU News, ontem às 20:00)"

    @Test fun onlyAnswersWorthReadingBecomeACard() {
        assertEquals("Notícias", GhostOverlay.heading(answer(news)))
        assertEquals("Notícias", GhostOverlay.heading(answer("2 de 5. Conferência termina (ONU News, hoje às 08:00)")))
        assertEquals("Tempo", GhostOverlay.heading(answer("Hoje em Campinas (SP): sol. Fonte: MET Norway, atualizado hoje às 06:00.")))
        assertEquals("Seu dia", GhostOverlay.heading(answer("Bom dia. Seu dia, terça.")))
        assertNull(GhostOverlay.heading(answer("Essa é a primeira.")))
        assertNull(GhostOverlay.heading(answer("Abrindo o WhatsApp.", "device")))
        val long = "Uma resposta comprida o bastante para valer a pena ler, e não só ouvir de passagem."
        assertEquals("Resposta", GhostOverlay.heading(answer(long, "general", Response.Route.KNOWLEDGE)))
        for (r in listOf(Response.Route.MEMORY, Response.Route.CLARIFY, Response.Route.REFUSE, Response.Route.ERROR)) assertNull("$r", GhostOverlay.heading(answer(long, "general", r)))
    }

    @Test fun theCardStaysWhileSpokenAndLeavesByItself() {
        ShadowSettings.setCanDrawOverlays(true)
        val main = shadowOf(Looper.getMainLooper())
        over.show(GhostState.THINKING); over.result("Notícias", news)
        assertEquals(2, windows().size)
        over.show(GhostState.RESPONDING); main.idleFor(Duration.ofSeconds(40))
        assertEquals("enquanto fala, fica", 2, windows().size)
        all(windows()[1]).filterIsInstance<Button>().first { it.text == "Próxima" }.performClick()
        assertEquals(listOf("próxima notícia"), touched)
        over.show(GhostState.DONE); over.show(GhostState.IDLE); main.idleFor(Duration.ofSeconds(11))
        assertTrue(over.reading())
        main.idleFor(Duration.ofSeconds(2))
        assertFalse(over.reading()); assertEquals(1, windows().size)
        over.result("Tempo", "Hoje em Campinas: sol. Fonte: MET Norway."); over.show(GhostState.THINKING)
        assertEquals("um pedido novo tira o cartão anterior", 1, windows().size)
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE) @Config(sdk = [36], qualifiers = "w393dp-h851dp-xhdpi") fun theCardFitsANarrowScreen() {
        ShadowSettings.setCanDrawOverlays(true)
        over.show(GhostState.RESPONDING); over.result("Notícias", news)
        val card = windows()[1]; val dp = app.resources.displayMetrics.density
        card.measure(View.MeasureSpec.makeMeasureSpec((300 * dp).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        card.layout(0, 0, card.measuredWidth, card.measuredHeight)
        assertTrue("altura ${card.measuredHeight / dp}", card.measuredHeight / dp < 300)
        for (b in all(card).filterIsInstance<Button>()) assertTrue("${b.text}", b.height / dp >= 44 && b.right <= card.width)
        System.getenv("ELX_FOTOS")?.let { dir ->
            val pic = android.graphics.Bitmap.createBitmap(card.width, card.height, android.graphics.Bitmap.Config.ARGB_8888)
            card.draw(android.graphics.Canvas(pic))
            java.io.File(dir, "cartao.png").outputStream().use { pic.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun theDemonstrationEndsByItselfAndLeavesNothing() {
        ShadowSettings.setCanDrawOverlays(true)
        GhostOverlay.demonstrate(app, null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)); assertEquals(1, windows().size)
        over.show(GhostState.LISTENING); assertEquals("a cápsula real espera a demonstração", 1, windows().size)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(60))
        assertFalse(GhostOverlay.demonstrating()); assertEquals(0, windows().size)
    }
}
