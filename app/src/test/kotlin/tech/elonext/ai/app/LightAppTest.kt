package tech.elonext.ai.app

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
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
import tech.elonext.ai.design.Navigation
import tech.elonext.ai.models.Edition
import tech.elonext.ai.nexus.NexusLink

/** The light app as a whole, on the computer: what leaves on the first start, and the state of the central as it is shown. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w393dp-h851dp-xhdpi")
class LightAppTest {
    private fun core(): Core {
        val app = RuntimeEnvironment.getApplication()
        app.applicationInfo.nativeLibraryDir = app.cacheDir.path
        return Core.get(app)
    }

    private fun texts(v: View): List<String> = (if (v is TextView) listOf(v.text.toString()) else emptyList()) + (if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList())
    private fun settle() = repeat(6) { Thread.sleep(40); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)) }

    @Test fun theFirstStartFreesOnlyTheHeavyFiles() {
        val core = core()
        val answer = core.ai.handle(tech.elonext.ai.core.Request.text("lembra que minha vó se chama Rosa"), object : tech.elonext.ai.core.Intelligence.Sink {})
        assertTrue(answer.text, core.ai.memory.size() > 0)
        val memories = core.ai.memory.size()
        val models = core.installer.dir().apply { mkdirs() }
        val packs = File(core.context.filesDir, "packs").apply { mkdirs() }
        val go = listOf(File(models, "qwen3.5-4b-q4km.gguf"), File(models, "qwen3.5-9b-q4km.gguf.part"), File(packs, "wikipedia-pt-2026-05-1.db"))
        val stay = listOf(File(models, "silero-vad-v5.bin"), File(packs, "minha-apostila-1.db"), File(core.context.filesDir, "copias/teste.bin").apply { parentFile!!.mkdirs() })
        (go + stay).forEach { it.writeBytes(ByteArray(2048)) }
        core.prefs.edit().remove(Core.ROOM).putString("voice_wake", "assistente").commit()
        core.makeRoom()
        go.forEach { assertFalse(it.name, it.exists()) }
        stay.forEach { assertTrue(it.name, it.exists()); it.delete() }
        assertEquals(memories, core.ai.memory.size())
        assertEquals("assistente", core.prefs.getString("voice_wake", null))
        assertTrue(core.prefs.getBoolean(Core.ROOM, false))
        go[0].writeBytes(ByteArray(1)); core.makeRoom()
        assertTrue("uma vez só", go[0].delete())
    }

    @Test fun nothingHeavyIsOffered() {
        val core = core()
        assertTrue(core.catalog.isNotEmpty())
        core.catalog.forEach { assertFalse(it.id, Edition.heavy(it)) }
        assertTrue(core.packCatalog.isEmpty())
        assertFalse(core.engines.visionAvailable())
    }

    @Test fun theCentralIsActiveOnlyWhenItSaysSo() {
        val core = core()
        core.prefs.edit().putBoolean("setup_done", true).commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.show(Navigation.NEXUS); settle()
        var seen = texts(a.window.decorView)
        assertEquals(NexusLink.OFF, core.nexus.link())
        assertTrue("$seen", "Desconectado" in seen && seen.any { it.equals("Conectar à NEXUS", true) })
        assertFalse("$seen", "Ativo" in seen)
        core.prefs.edit().putInt("setup_step", 5).commit()
        a.show(Navigation.SETUP); settle()
        seen = texts(a.window.decorView)
        assertTrue("$seen", "Desconectado" in seen && seen.any { it.equals("Conectar à NEXUS", true) } && seen.any { it.equals("Concluir", true) })
        core.prefs.edit().remove("setup_step").commit()
    }

    @Test fun storageShowsWhatIsThere() {
        val core = core()
        core.prefs.edit().putBoolean("setup_done", true).commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.show("Modelos"); settle()   // a shortcut made by an older version
        val seen = texts(a.window.decorView)
        for (t in listOf("Aplicativo", "Seus dados", "Temporários", "Livre no celular")) assertTrue("$t em $seen", t in seen)
        assertTrue("$seen", seen.none { it.contains("Qwen", true) || it.contains("Conversa ") || it.contains("Wikip", true) })
    }
}
