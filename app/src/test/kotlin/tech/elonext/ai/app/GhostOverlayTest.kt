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

    @After fun clean() { GhostOverlay.stopDemonstration(); over.hide() }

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

    @Test fun theDemonstrationEndsByItselfAndLeavesNothing() {
        ShadowSettings.setCanDrawOverlays(true)
        GhostOverlay.demonstrate(app, null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)); assertEquals(1, windows().size)
        over.show(GhostState.LISTENING); assertEquals("a cápsula real espera a demonstração", 1, windows().size)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(60))
        assertFalse(GhostOverlay.demonstrating()); assertEquals(0, windows().size)
    }
}
