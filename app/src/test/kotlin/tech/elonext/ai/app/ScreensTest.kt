package tech.elonext.ai.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.elonext.ai.design.Navigation

/**
 * Every screen of the app is really built and drawn, on the computer: it proves that no screen was lost and that none
 * breaks. It is not a phone. With ELONEXT_TELAS=folder the drawings are kept as pictures.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h851dp-xhdpi")
class ScreensTest {
    private val out = System.getenv("ELONEXT_TELAS")?.let { File(it).apply { mkdirs() } }

    @Test fun everyScreenOpens() {
        val app = RuntimeEnvironment.getApplication()
        app.applicationInfo.nativeLibraryDir = app.cacheDir.path   // no engine here: the screens say so
        app.getSharedPreferences("elonext", 0).edit().putBoolean("setup_done", true).commit()
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = c.get()
        for ((n, s) in (Navigation.screens() + Navigation.SETUP).distinct().withIndex()) {
            a.show(s)
            repeat(6) { Thread.sleep(40); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)) }
            val root = a.window.decorView
            assertTrue(s, texts(root).isNotEmpty())
            picture(root, "%02d-%s".format(n, s))
        }
    }

    private fun texts(v: View): List<String> = when {
        v.visibility != View.VISIBLE -> emptyList()
        v is android.widget.TextView -> listOf(v.text.toString()).filter { it.isNotBlank() }
        v is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun picture(v: View, name: String) {
        val dir = out ?: return
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(dir, java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replace(Regex("[^A-Za-z0-9-]+"), "-").trim('-') + ".png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
