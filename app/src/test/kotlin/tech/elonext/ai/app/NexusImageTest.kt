package tech.elonext.ai.app

import android.app.AlertDialog
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import tech.elonext.ai.design.Navigation
import tech.elonext.nexus.NexusException

/** Images and the central, on the computer: nothing leaves without the owner's yes, and what leaves is small. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h851dp-xhdpi")
class NexusImageTest {
    private fun core(): Core {
        val app = RuntimeEnvironment.getApplication()
        app.applicationInfo.nativeLibraryDir = app.cacheDir.path
        return Core.get(app)
    }
    private fun photo(w: Int, h: Int): ByteArray = ByteArrayOutputStream().also { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(-0xff7f01) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    private fun texts(v: View): List<String> = (if (v is TextView) listOf(v.text.toString()) else emptyList()) + (if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList())

    @Test fun theCopyThatLeavesIsSmall() {
        val out = Nexus.small(photo(3000, 1500))
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(out, 0, out.size, o)
        assertEquals("image/jpeg", o.outMimeType)
        assertTrue("${o.outWidth}x${o.outHeight}", maxOf(o.outWidth, o.outHeight) <= Nexus.SIDE && o.outWidth > o.outHeight)
        assertTrue(out.size <= Nexus.MAX_JPEG)
    }

    @Test fun noPictureLeavesWithoutPermission() {
        val nexus = core().nexus
        fun refused(): String { try { nexus.look(photo(40, 40), "o que é isto na foto?") } catch (e: Nexus.Unseen) { return e.message!! }; fail("a imagem saiu"); return "" }
        assertFalse(nexus.undecided())
        assertTrue(refused().contains("Conecte à NEXUS"))
        nexus.allowImages(true)
        assertFalse("permissão sem conta não envia", nexus.images())
        assertTrue(refused().contains("Conecte à NEXUS"))
        nexus.allowImages(false)
        assertFalse(nexus.images())
    }

    @Test fun theQuestionIsAskedOnceAndTheChoiceIsKept() {
        val core = core()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        core.prefs.edit().remove(Nexus.IMAGES).commit()
        var went = 0
        core.nexus.consent(a) { went++ }
        val d = ShadowAlertDialog.getLatestDialog() as AlertDialog
        assertFalse(core.prefs.contains(Nexus.IMAGES))
        d.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1, went); assertFalse(core.prefs.getBoolean(Nexus.IMAGES, true))
        core.nexus.consent(a) { went++ }
        (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick(); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(2, went); assertTrue(core.prefs.getBoolean(Nexus.IMAGES, false))
    }

    @Test fun aSuspendedAccountIsNotAWrongPassword() {
        val c = NexusException::class.java.getDeclaredConstructor(Int::class.java, String::class.java, String::class.java, Int::class.java).apply { isAccessible = true }
        val said = Nexus.words(c.newInstance(403, "forbidden", "O acesso desta conta está suspenso. Fale com o suporte.", 0))
        assertEquals("O acesso desta conta à NEXUS está suspenso. Fale com o suporte.", said)
        assertEquals("Convite inválido.", Nexus.words(c.newInstance(403, "forbidden", "Convite inválido.", 0)))
    }
}
