package tech.elonext.ai.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.elonext.ai.design.GhostClip
import tech.elonext.ai.design.GhostState
import java.io.File
import java.time.Duration

/** O desenho real da cápsula, quadro a quadro: cada estado se move, a voz levanta as barras e, sem movimento, nada muda. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GhostPillTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val looper get() = shadowOf(Looper.getMainLooper())
    private var calm = false
    private val pill by lazy { GhostPill(app) { calm } }

    private fun load() { for (c in GhostClip.values()) { var ok = false; for (i in 0 until 200) { if (GhostFrames.ready(app, c) { }) { ok = true; break }; Thread.sleep(10); looper.idle() }; assertTrue(c.name, ok) } }
    private fun show(s: GhostState) { val c = GhostClip.of(s.face()); for (i in 0 until 200) { if (GhostFrames.ready(app, c) { }) break; Thread.sleep(10); looper.idle() }; pill.show(s) }
    private fun picture(): Bitmap {
        pill.measure(0, 0); pill.layout(0, 0, pill.measuredWidth, pill.measuredHeight)
        return Bitmap.createBitmap(pill.width, pill.height, Bitmap.Config.ARGB_8888).also { pill.draw(Canvas(it)) }
    }
    private fun pass(ms: Long) = looper.idleFor(Duration.ofMillis(ms))
    /** Quantos quadros diferentes em um segundo e pouco, depois que a troca de estado assentou. */
    private fun moves(level: Float = 0f): Int { val seen = mutableListOf<Bitmap>(); repeat(12) { pass(110); pill.level(level); val b = picture(); if (seen.none { it.sameAs(b) }) seen += b }; return seen.size }

    @Test fun everySheetCanBeRead() = load()

    @Test fun eachStateReallyMoves() {
        for (s in listOf(GhostState.IDLE, GhostState.LISTENING, GhostState.THINKING, GhostState.EXECUTING, GhostState.RESPONDING)) {
            show(s); pass(700); picture()
            assertTrue(s.name, moves(if (s.face().audible()) .8f else 0f) >= 8)
        }
    }

    @Test fun activationIsAShortPulseAndTheVoiceLiftsTheBars() {
        show(GhostState.IDLE); pass(40); picture()
        show(GhostState.LISTENING); pass(16); val start = picture(); pass(200); assertFalse(start.sameAs(picture()))
        pass(900)
        fun bars(b: Bitmap): Int { var n = 0; val x = b.width * 3 / 4; for (dx in -40..40) for (y in b.height / 6 until b.height * 5 / 6) { val p = b.getPixel(x + dx, y); if (android.graphics.Color.blue(p) > 170) n++ }; return n }
        repeat(6) { pass(60); pill.level(0f); picture() }; val quiet = bars(picture())
        repeat(6) { pass(60); pill.level(1f); picture() }; val loud = bars(picture())
        assertTrue("$quiet -> $loud", loud > quiet * 3)
    }

    @Test fun stillMeansOnePictureForEachState() {
        calm = true
        for (s in listOf(GhostState.IDLE, GhostState.THINKING, GhostState.EXECUTING, GhostState.DONE)) { show(s); assertEquals(s.name, 1, moves()) }
    }

    /** Com GHOST_VIDEO=<pasta>, grava os quadros do próprio código do aplicativo, a 30 por segundo. Não é gravação de aparelho. */
    @Test fun film() {
        val out = System.getenv("GHOST_VIDEO")?.let(::File) ?: return
        out.mkdirs(); var n = 0
        for ((s, ms) in listOf(GhostState.IDLE to 6400, GhostState.LISTENING to 5000, GhostState.THINKING to 4000, GhostState.EXECUTING to 4000, GhostState.RESPONDING to 5000, GhostState.DONE to 2500, GhostState.CONFIRM to 3000, GhostState.ERROR to 3000, GhostState.IDLE to 3200)) {
            show(s)
            for (i in 0 until ms * 30 / 1000) {
                val t = i / 30.0
                if (s.face().audible()) pill.level((Math.abs(Math.sin(t * 5.1) * Math.sin(t * 1.9 + .6)) * .8 + .15 * Math.abs(Math.sin(t * 13))).toFloat())
                File(out, "%05d-%s.png".format(n++, s.name)).outputStream().use { picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
                pass(33); if (i % 3 != 0) looper.idleFor(Duration.ofNanos(500_000))
            }
        }
    }
}
